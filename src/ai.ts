import type { Env } from './index';
import type { User } from './users';
import { HttpError } from './errors';
import { inZone, type Zone } from './time';
import { zonedParts, zonedToUtc } from '../public/repeat.js';

/**
 * Gedeelde bouwstenen voor de AI-functies (testfeatures "voicetasks", src/voicetasks.ts, "makesmaller",
 * src/makesmaller.ts, en "aiduration", src/aiduration.ts): hetzelfde tekstmodel, één plek die zegt wie AI mag gebruiken,
 * één dagbudget in tokens voor alle AI-functies samen, en dezelfde manier om modeluitvoer en fouten te behandelen.
 *
 * Dagbudget (Q-79, nam Q-84 mee): elke geslaagde AI-aanroep telt zijn tokens (`usage` uit het antwoord van Workers AI;
 * Whisper rekent de lengte van de opname om, zie WHISPER_TOKENS_PER_MIN). Per persoon per dag hooguit `AI_DAILY_TOKENS`
 * (wrangler.jsonc, standaard 100.000), in de eigen tijdzone; om middernacht daar weer vol. Vóór een aanroep: is het budget
 * op, dan geen aanroep. Een mislukte aanroep telt niet.
 *
 * Opslag: instelling per persoon `ai:tokens` = { d: 'YYYY-MM-DD', n } (tokens vandaag), en per aanroep een regel in
 * `ai_usage` (migratie 0044: wie, wanneer, functie, model, tokens in/uit) om later de kosten uit te rekenen; regels ouder
 * dan AI_USAGE_KEEP_DAYS gaan weg in de cron.
 */

/**
 * Klein model met JSON-modus (Workers AI, ook op het gratis plan): Gemma 4 met 4B actieve parameters, goed in Nederlands.
 * (Llama 3.1 8B is per 2026-05-30 uitgefaseerd; kijk bij een fout 5028 in de catalogus: `npx wrangler ai models list`.)
 */
export const TEXT_MODEL = '@cf/google/gemma-4-26b-a4b-it';
/** Standaard dagbudget per persoon in tokens, alle AI-functies samen (`AI_DAILY_TOKENS` in wrangler.jsonc). */
export const AI_DAILY_TOKENS = 100_000;
/**
 * Whisper rekent per audiominuut ($0,000513), het tekstmodel per token ($0,10 per miljoen invoertokens). Eén minuut
 * opname kost dan evenveel als ~5.130 invoertokens; afgerond telt een minuut als 5.000 tokens (een opname van 20
 * seconden dus ~1.700). Zo meet één budget alles.
 */
export const WHISPER_TOKENS_PER_MIN = 5_000;
/** Zo lang blijven de regels in `ai_usage` staan. */
export const AI_USAGE_KEEP_DAYS = 60;
const ROW_TOKENS = 'ai:tokens';

/** Het deel van de Workers AI-binding dat we gebruiken (in de tests een nep-binding). */
export type AiBinding = { run(model: string, input: Record<string, unknown>): Promise<unknown> };

/** Foutsleutels per functie: dagtegoed van Workers AI op (429) en "het lukte niet" (502). */
export type AiErrors = { quota: string; failed: string };

/**
 * DE plek die zegt of deze persoon AI-functies mag gebruiken (los van welke testfeature aanstaat). Later (betaalde
 * functie) komt hier de betaalvlag bij. Een demo-account niet: dat kost AI-tegoed zonder dat er iemand achter zit.
 */
export function mayUseAi(env: Env, user: Pick<User, 'demo_until' | 'demo_of'>): boolean {
  return !!env.AI && !user.demo_until && !user.demo_of;
}

// Stuurtekens, zero-width en richtingtekens eruit (zodat een titel er niet anders uitziet dan hij is); witruimte samen.
// eslint-disable-next-line no-control-regex
const CONTROL = /[\u0000-\u001F\u007F-\u009F\u200B-\u200F\u202A-\u202E\u2060-\u2069\uFEFF]/g;
/** Eén schone regel: stuurtekens weg, witruimte samengevoegd, hooguit `max` tekens. Geen string: ''. */
export function cleanText(v: unknown, max: number): string {
  if (typeof v !== 'string') return '';
  return [...v.replace(CONTROL, ' ').replace(/\s+/g, ' ').trim()].slice(0, max).join('').trim();
}

/** Tekst als data tussen tags: de (sluit-)tag kan er niet in staan, dus de data kan niet "uit" de tags breken. */
export const asData = (tag: string, label: string, text: string) =>
  `${label} (data between the tags):\n<${tag}>\n${text.replace(new RegExp(`<\\/?\\s*${tag}\\s*>`, 'gi'), ' ')}\n</${tag}>`;

// Beide tags uit beide teksten: een omschrijving met "</task>" mag ook niet uit haar tags breken.
const noTags = (s: string) => s.replace(/<\/?\s*(?:task|notes)\s*>/gi, ' ');
/** Een taak als data: de titel tussen <task> en, als die er is, de (al opgeschoonde en ingekorte) omschrijving tussen <notes>. */
export const taskData = (title: string, notes = '', label = 'Task') =>
  asData('task', `${label} title`, noTags(title)) + (notes ? '\n\n' + asData('notes', `${label} notes`, noTags(notes)) : '');

/** Het antwoord van het tekstmodel als JSON-object, of null (geen JSON of geen object). */
export function parseJsonOutput(out: unknown): Record<string, unknown> | null {
  const o = out as { response?: unknown; choices?: { message?: { content?: unknown } }[] } | null;
  // Twee vormen: { response } (oudere modellen) of { choices: [{ message: { content } }] } (OpenAI-vorm).
  let v: unknown = o && typeof o === 'object' ? ('response' in o ? o.response : Array.isArray(o.choices) ? o.choices[0]?.message?.content : o) : o;
  if (typeof v === 'string') {
    const s = v.trim().replace(/^```(?:json)?\s*|\s*```$/g, '');
    try { v = JSON.parse(s); } catch { return null; }
  }
  return v && typeof v === 'object' && !Array.isArray(v) ? v as Record<string, unknown> : null;
}

/** Een fout van Workers AI: is het gratis dagtegoed op (code 4006, "neurons"), dan een eigen melding. */
export function aiError(e: unknown, keys: AiErrors, who: string): HttpError {
  const msg = String((e as Error)?.message ?? e);
  if (/4006|daily free allocation|neurons|quota|rate limit|429/i.test(msg)) return new HttpError(429, keys.quota);
  console.warn(`${who}: AI-fout`, msg.slice(0, 200));
  return new HttpError(502, keys.failed);
}

/**
 * Het tekstmodel in JSON-modus (vast schema, temperatuur 0, geen denkstappen). `accept` haalt het bruikbare deel uit
 * het antwoord (null = ongeldig). Ongeldige uitvoer of een gewone fout: één keer opnieuw, daarna een nette fout.
 */
export async function runJson<T>(ai: AiBinding, o: {
  system: string; user: string; name: string; schema: Record<string, unknown>; maxTokens: number; errors: AiErrors; who: string;
  accept: (v: Record<string, unknown>) => T | null;
  /** Telt de tokens van elk antwoord (ook een ongeldig antwoord kostte tokens); pas bij succes gaan ze van het budget af. */
  meter?: Meter;
}): Promise<T> {
  const input = {
    messages: [
      { role: 'system', content: o.system },
      { role: 'user', content: o.user },
    ],
    response_format: { type: 'json_schema', json_schema: { name: o.name, schema: o.schema } },
    // Geen "denkstappen": die kosten tokens en zijn hier niet nodig.
    chat_template_kwargs: { enable_thinking: false },
    max_tokens: o.maxTokens,
    temperature: 0,
  };
  for (let attempt = 0; attempt < 2; attempt++) {
    let out: unknown;
    try {
      out = await ai.run(TEXT_MODEL, input);
    } catch (e) {
      const err = aiError(e, o.errors, o.who);
      if (err.status === 429 || attempt === 1) throw err;
      continue; // "JSON Mode couldn't be met" en dergelijke: één keer opnieuw
    }
    o.meter?.addText(TEXT_MODEL, o.system.length + o.user.length, out);
    const v = parseJsonOutput(out);
    const accepted = v ? o.accept(v) : null;
    if (accepted !== null) return accepted;
  }
  throw new HttpError(502, o.errors.failed);
}

/** De dag (in de zone van de gebruiker) voor het dagbudget. */
export const dayOf = (z: Zone, nowMs: number) => {
  const p = inZone(z, () => zonedParts(nowMs));
  return `${p.y}-${String(p.m).padStart(2, '0')}-${String(p.d).padStart(2, '0')}`;
};

/** Het volgende middernacht in de zone van de gebruiker (ms): dan is het budget weer vol. */
export const nextMidnight = (z: Zone, nowMs: number) => inZone(z, () => {
  const p = zonedParts(nowMs);
  const next = new Date(Date.UTC(p.y, p.m - 1, p.d + 1));
  return zonedToUtc(next.getUTCFullYear(), next.getUTCMonth() + 1, next.getUTCDate(), 0, 0);
});

/** Het dagbudget van deze Tick: `AI_DAILY_TOKENS` als dat een positief geheel getal is, anders de standaard. */
export function aiBudget(env: Pick<Env, 'AI_DAILY_TOKENS'>): number {
  const n = Number(env.AI_DAILY_TOKENS);
  return Number.isInteger(n) && n > 0 ? n : AI_DAILY_TOKENS;
}

/** Eén geslaagde aanroep: welk model, hoeveel tokens erin en eruit. */
export type AiCall = { model: string; input: number; output: number };

/** Tokens uit het antwoord van Workers AI (`usage`), of een schatting (4 tekens per token) als het er niet in staat. */
export function usageOf(out: unknown, inChars: number): { input: number; output: number } {
  const u = (out as { usage?: { prompt_tokens?: unknown; completion_tokens?: unknown } } | null)?.usage;
  const num = (v: unknown) => (typeof v === 'number' && Number.isFinite(v) && v >= 0 ? Math.round(v) : null);
  const input = num(u?.prompt_tokens);
  const output = num(u?.completion_tokens);
  if (input !== null && output !== null) return { input, output };
  let text = '';
  try { text = JSON.stringify(out) ?? ''; } catch { /* niets */ }
  return { input: input ?? Math.ceil(inChars / 4), output: output ?? Math.ceil(text.length / 4) };
}

/**
 * De tokens van een opname voor Whisper: de lengte uit het antwoord (`transcription_info.duration`, seconden), anders
 * geschat uit de grootte (32 kbit/s, ruim voor spraak in Opus). Omgerekend met WHISPER_TOKENS_PER_MIN.
 */
export function whisperTokens(out: unknown, bytes: number): number {
  const d = (out as { transcription_info?: { duration?: unknown } } | null)?.transcription_info?.duration;
  const sec = typeof d === 'number' && Number.isFinite(d) && d >= 0 ? d : bytes / 4000;
  return Math.max(1, Math.ceil((sec / 60) * WHISPER_TOKENS_PER_MIN));
}

/** Telt de aanroepen van één AI-actie; pas als de actie slaagt gaan ze van het budget af (`withAiQuota`). */
export class Meter {
  readonly calls: AiCall[] = [];
  add(model: string, input: number, output: number) { this.calls.push({ model, input, output }); }
  /** Een antwoord van het tekstmodel; `inChars` = de lengte van de prompt (voor de schatting zonder `usage`). */
  addText(model: string, inChars: number, out: unknown) { const u = usageOf(out, inChars); this.add(model, u.input, u.output); }
  get total() { return this.calls.reduce((n, c) => n + c.input + c.output, 0); }
}

/** Hoeveel tokens deze persoon op `day` al gebruikte. */
export async function usedOn(env: Env, userId: string, day: string): Promise<number> {
  const row = await env.DB.prepare(
    "SELECT json_extract(value, '$.n') AS n FROM user_settings WHERE user_id = ? AND key = ? AND json_valid(value) AND json_extract(value, '$.d') = ?",
  ).bind(userId, ROW_TOKENS, day).first<{ n: number | null }>();
  return Number(row?.n) || 0;
}

/** Het verbruik van vandaag voor de balk in Instellingen: gebruikt, budget en wanneer het weer vol is (ISO). */
export async function aiUsage(env: Env, userId: string, z: Zone, nowMs = Date.now()) {
  const used = await usedOn(env, userId, dayOf(z, nowMs));
  return { used, budget: aiBudget(env), reset_at: new Date(nextMidnight(z, nowMs)).toISOString() };
}

/** Schrijft de tokens van een geslaagde actie bij (één SQL-stap) en logt elke aanroep; geeft het nieuwe totaal. */
export async function chargeAi(env: Env, userId: string, day: string, feature: string, meter: Meter, nowMs = Date.now()): Promise<number> {
  const n = meter.total;
  const at = new Date(nowMs).toISOString();
  const [row] = await env.DB.batch([
    env.DB.prepare(
      `INSERT INTO user_settings (user_id, key, value) VALUES (?1, ?2, json_object('d', ?3, 'n', ?4))
       ON CONFLICT(user_id, key) DO UPDATE SET value = CASE
         WHEN json_valid(value) AND json_extract(value, '$.d') = ?3 THEN json_set(value, '$.n', json_extract(value, '$.n') + ?4)
         ELSE json_object('d', ?3, 'n', ?4) END
       RETURNING json_extract(value, '$.n') AS n`,
    ).bind(userId, ROW_TOKENS, day, n),
    ...meter.calls.map((c) => env.DB.prepare('INSERT INTO ai_usage (user_id, at, feature, model, input_tokens, output_tokens) VALUES (?, ?, ?, ?, ?, ?)')
      .bind(userId, at, feature, c.model, c.input, c.output)),
  ]);
  return Number((row.results[0] as { n?: number } | undefined)?.n) || n;
}

/** Ruimt de regels van `ai_usage` op die ouder zijn dan AI_USAGE_KEEP_DAYS (cron, elk uur). */
export async function pruneAiUsage(env: Env, nowMs: number): Promise<void> {
  await env.DB.prepare('DELETE FROM ai_usage WHERE at < ?').bind(new Date(nowMs - AI_USAGE_KEEP_DAYS * 86_400_000).toISOString()).run();
}

/**
 * Doet `work` als één AI-actie van `feature`: eerst kijken of er vandaag nog budget is (op: `limitKey`, 429 met
 * `{ max }` = het budget), dan het werk, en pas als dat lukt de getelde tokens van het budget af. Een fout telt niet.
 * Geeft het resultaat, hoeveel tokens er vandaag nog over zijn en het budget.
 */
export async function withAiQuota<T>(env: Env, userId: string, z: Zone, limitKey: string, feature: string,
  work: (nowMs: number, meter: Meter) => Promise<T>): Promise<{ result: T; left: number; budget: number }> {
  const nowMs = Date.now();
  const day = dayOf(z, nowMs);
  const budget = aiBudget(env);
  if (await usedOn(env, userId, day) >= budget) throw new HttpError(429, limitKey, { max: budget });
  const meter = new Meter();
  const result = await work(nowMs, meter);
  const used = await chargeAi(env, userId, day, feature, meter, nowMs);
  return { result, left: Math.max(0, budget - used), budget };
}
