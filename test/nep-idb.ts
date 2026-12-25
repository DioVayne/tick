// Een kleine nep-IndexedDB voor de tests van db.js en store.js: alleen wat db.js gebruikt. Alle tabbladen (module-kopieën)
// op dezelfde `NepIdb` delen de opslag, zoals in een browser. `full = true`: elke put en add mislukt (opslag vol).
type Row = [key: any, value: any];

export class NepIdb {
  full = false;
  private data: Record<string, Row[]> = { kv: [], outbox: [] };
  private seq = 0;

  /** Voor vi.stubGlobal('indexedDB', …). */
  get factory() {
    return {
      open: () => {
        const req: any = {};
        queueMicrotask(() => { req.result = { transaction: (store: string) => this.transaction(store) }; req.onsuccess?.(); });
        return req;
      },
    };
  }

  private transaction(name: string) {
    const t: any = { error: null };
    let open = 0;
    const settle = () => setTimeout(() => { if (!open) (t.error ? t.onabort : t.oncomplete)?.(); }, 0);
    const run = (fn: () => unknown, write = false) => {
      const req: any = {};
      open++;
      queueMicrotask(() => {
        if (write && this.full) t.error = Object.assign(new Error('opslag vol'), { name: 'QuotaExceededError' });
        else { req.result = structuredClone(fn()); req.onsuccess?.(); }
        open--;
        settle();
      });
      return req;
    };
    const rows = this.data[name];
    const at = (key: any) => rows.findIndex(([k]) => k === key);
    const put = (key: any, value: any) => { const i = at(key); if (i < 0) rows.push([key, value]); else rows[i] = [key, value]; };
    t.objectStore = () => ({
      get: (key: any) => run(() => rows[at(key)]?.[1]),
      getAll: () => run(() => rows.map(([, v]) => v)),
      put: (value: any, key?: any) => { const v = structuredClone(value); return run(() => put(key ?? v.seq, v), true); },
      add: (value: any) => { const v = structuredClone(value); return run(() => { v.seq = ++this.seq; put(v.seq, v); return v.seq; }, true); },
      delete: (key: any) => run(() => { const i = at(key); if (i >= 0) rows.splice(i, 1); }),
      clear: () => run(() => { rows.length = 0; }),
    });
    return t;
  }
}
