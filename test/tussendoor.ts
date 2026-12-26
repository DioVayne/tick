import { env } from 'cloudflare:workers';
import type { Env } from '../src/index';

type Hook = (sql: string) => Promise<void>;
type Wrapped = D1PreparedStatement & { sql: string; real: D1PreparedStatement };
/** Opgetelde rijen (zoals D1 ze telt) van alle queries via deze env. */
export type Rows = { read: number; written: number };

/**
 * Een env waarvan de database vlak vóór elke query (en elke batch, met alle SQL ervan) `hook` afwacht: zo komt een
 * ander verzoek precies tussen het lezen en het schrijven van dit verzoek. `rows` telt de gelezen en geschreven rijen.
 */
export function betweenEnv(hook: Hook = async () => {}): { env: Env; rows: Rows } {
  const rows: Rows = { read: 0, written: 0 };
  const count = <T>(r: D1Result<T>) => { rows.read += r.meta.rows_read; rows.written += r.meta.rows_written; return r; };
  const wrap = (sql: string, real: D1PreparedStatement): Wrapped => ({
    sql, real,
    bind: (...v: unknown[]) => wrap(sql, real.bind(...v)),
    run: async () => { await hook(sql); return count(await real.run()); },
    all: async () => { await hook(sql); return count(await real.all()); },
    first: async (col?: string) => {
      await hook(sql);
      const row = count(await real.all<Record<string, unknown>>()).results[0] ?? null;
      return row && col ? row[col] : row;
    },
    raw: (o: never) => real.raw(o),
  } as unknown as Wrapped);
  const DB = {
    prepare: (sql: string) => wrap(sql, env.DB.prepare(sql)),
    batch: async (stmts: Wrapped[]) => {
      await hook(stmts.map((s) => s.sql).join(';\n'));
      return (await env.DB.batch(stmts.map((s) => s.real))).map(count);
    },
  } as unknown as D1Database;
  return { env: { ...env, DB }, rows };
}
