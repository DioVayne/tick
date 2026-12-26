/**
 * Tick with an AI that is made up here, for `AiSmokeTest`: a real local server, and nothing goes to an AI service.
 * What the "AI" answers depends on words in the title of the task: "slow", "broken", "quota", "costly", "later", "thing".
 * How to start it: "AI features" under "Native app" in ARCHITECTURE.md. Only for a local `wrangler dev`.
 */
import app, { type Env } from '../../../../../src/index';

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));
const titles = (s: string) => [...s.matchAll(/<task>\n([\s\S]*?)\n<\/task>/g)].map((m) => m[1]);
const minutes = (t: string) => (/shed|party/i.test(t) ? 120 : /plants|milk/i.test(t) ? 10 : 30);

const AI = {
  async run(_model: string, input: Record<string, unknown>) {
    const messages = input.messages as { role: string; content: string }[];
    const user = messages.filter((m) => m.role === 'user').map((m) => m.content).join('\n');
    const name = (input.response_format as { json_schema: { name: string } }).json_schema.name;
    console.log('made-up AI:', name, titles(user).join(' | '));
    if (/slow/i.test(user)) await sleep(4000);
    // Creating a task asks for its duration too: only the help that is asked for goes wrong or costs a lot.
    if (name === 'steps' || name === 'titles') {
      if (/broken/i.test(user)) throw new Error('made up failure');
      if (/quota/i.test(user)) throw new Error('4006: you have used up your daily free allocation of neurons');
    }
    const usage = { prompt_tokens: name === 'steps' && /costly/i.test(user) ? 95_000 : 200, completion_tokens: 50 };
    const answers: Record<string, () => unknown> = {
      steps: () => ({ steps: ['Write down who comes', 'Choose a cake', 'Order the cake', 'Send the invitations'] }),
      titles: () => ({ titles: ['Order a cake for Sam', 'Send the invitations for Saturday', 'Buy a present for Sam'] }),
      durations: () => ({ items: titles(user).map((t, n) => ({ i: n + 1, minutes: minutes(t), confidence: 0.9, clear: !/thing/i.test(t) })) }),
      // "later": not sure enough, so it gets no duration yet and Tidy up has something to sort.
      duration: () => ({ minutes: minutes(user), confidence: /later/i.test(user) ? 0.1 : 0.9, clear: true }),
    };
    return { response: JSON.stringify(answers[name]()), usage };
  },
};

export default {
  async fetch(req: Request, env: Env, ctx: ExecutionContext): Promise<Response> {
    const path = new URL(req.url).pathname;
    // For the test: a day with a whole budget and nothing sorted; and every task made long ago.
    if (req.method === 'POST' && path === '/smoke/reset') {
      await env.DB.prepare("DELETE FROM user_settings WHERE key = 'ai:tokens' OR key LIKE 'aimanager:%'").run();
      return new Response('ok');
    }
    if (req.method === 'POST' && path === '/smoke/old') {
      await env.DB.prepare("UPDATE tasks SET created_at = '2020-01-01T09:00:00.000Z' WHERE title LIKE 'Smoke%'").run();
      return new Response('ok');
    }
    // For pictures of the web app next to the app's: how long tasks take, which are old, and which are unclear.
    if (req.method === 'POST' && path === '/smoke/seed') {
      const { rows, unclear } = await req.json<{ rows: { id: string; min: number; src: string; old: boolean }[]; unclear: string[] }>();
      for (const r of rows) {
        await env.DB.prepare('UPDATE tasks SET duration_min = ?, duration_source = ? WHERE id = ?').bind(r.min, r.src, r.id).run();
        if (r.old) await env.DB.prepare('UPDATE tasks SET created_at = ? WHERE id = ?').bind(new Date(Date.now() - 50 * 86_400_000).toISOString(), r.id).run();
      }
      await env.DB.prepare("INSERT OR REPLACE INTO user_settings (user_id, key, value) SELECT user_id, 'aimanager:unclear', ? FROM tasks WHERE id = ?").bind(JSON.stringify(unclear), rows[0].id).run();
      return new Response('ok');
    }
    return app.fetch(req, { ...env, AI } as Env, ctx);
  },
};
