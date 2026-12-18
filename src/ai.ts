import type { Env } from './index';
import type { User } from './users';
import { HttpError } from './errors';
import { inZone, type Zone } from './time';
import { zonedParts } from '../public/repeat.js';

/**
 * Gedeelde bouwstenen voor de AI-functies (testfeatures "voicetasks", src/voicetasks.ts, en "makesmaller",
 * src/makesmaller.ts): hetzelfde tekstmodel, één plek die zegt wie AI mag gebruiken, één daggrens voor alle AI-acties
 * samen, en dezelfde manier om modeluitvoer en fouten te behandelen.
 *
 * Instelling per persoon (geen migratie): `ai:day` = { d: 'YYYY-MM-DD', n } hoeveel AI-acties vandaag (alle functies samen).
 */

/**
 * Klein model met JSON-modus (Workers AI, ook op het gratis plan): Gemma 4 met 4B actieve parameters, goed in Nederlands.
 * (Llama 3.1 8B is per 2026-05-30 uitgefaseerd; kijk bij een fout 5028 in de catalogus: `npx wrangler ai models list`.)
 */
export const TEXT_MODEL = '@cf/google/gemma-4-26b-a4b-it';
/** Hooguit zoveel AI-acties per persoon per dag, alle AI-functies samen. Een mislukte telt niet. */
export const AI_DAILY_LIMIT = 30;
const ROW_DAY = 'ai:day';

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
    const v = parseJsonOutput(out);
    const accepted = v ? o.accept(v) : null;
    if (accepted !== null) return accepted;
  }
  throw new HttpError(502, o.errors.failed);
}

/** De dag (in de zone van de gebruiker) voor de daggrens. */
export const dayOf = (z: Zone, nowMs: number) => {
  const p = inZone(z, () => zonedParts(nowMs));
  return `${p.y}-${String(p.m).padStart(2, '0')}-${String(p.d).padStart(2, '0')}`;
};

/**
 * Telt een AI-actie mee voor vandaag, in één SQL-stap; geeft het nieuwe aantal. Boven de grens telt hij niet en komt
 * `limitKey` (429, met `{ max }`).
 */
export async function reserveAi(env: Env, userId: string, day: string, limitKey: string): Promise<number> {
  const row = await env.DB.prepare(
    `INSERT INTO user_settings (user_id, key, value) VALUES (?1, ?2, json_object('d', ?3, 'n', 1))
     ON CONFLICT(user_id, key) DO UPDATE SET value = CASE
       WHEN json_valid(value) AND json_extract(value, '$.d') = ?3 THEN json_set(value, '$.n', json_extract(value, '$.n') + 1)
       ELSE json_object('d', ?3, 'n', 1) END
     WHERE NOT (json_valid(value) AND json_extract(value, '$.d') = ?3 AND json_extract(value, '$.n') >= ?4)
     RETURNING json_extract(value, '$.n') AS n`,
  ).bind(userId, ROW_DAY, day, AI_DAILY_LIMIT).first<{ n: number }>();
  if (!row) throw new HttpError(429, limitKey, { max: AI_DAILY_LIMIT });
  return row.n;
}

/** Mislukte het (AI-fout, niets gehoord), dan telt de actie niet mee. */
export async function releaseAi(env: Env, userId: string, day: string): Promise<void> {
  await env.DB.prepare(
    `UPDATE user_settings SET value = json_set(value, '$.n', MAX(0, json_extract(value, '$.n') - 1))
     WHERE user_id = ? AND key = ? AND json_valid(value) AND json_extract(value, '$.d') = ?`,
  ).bind(userId, ROW_DAY, day).run();
}

/**
 * Doet `work` als één AI-actie van vandaag: eerst tellen (boven de grens: `limitKey`), bij een fout niet meetellen.
 * Geeft het resultaat en hoeveel acties er vandaag nog over zijn.
 */
export async function withAiQuota<T>(env: Env, userId: string, z: Zone, limitKey: string, work: (nowMs: number) => Promise<T>): Promise<{ result: T; left: number }> {
  const nowMs = Date.now();
  const day = dayOf(z, nowMs);
  const used = await reserveAi(env, userId, day, limitKey);
  try {
    return { result: await work(nowMs), left: Math.max(0, AI_DAILY_LIMIT - used) };
  } catch (e) {
    await releaseAi(env, userId, day).catch(() => {});
    throw e;
  }
}
