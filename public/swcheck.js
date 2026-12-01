'use strict';

// Klassiek script voor de service worker (importScripts): is een herinnering intussen achterhaald? Een push kan minuten
// later binnenkomen (telefoon in slaap, even geen netwerk). Is de taak intussen elders afgevinkt, verwijderd of verzet,
// dan toont de service worker hem niet. Los van sw.js, zodat de test het kan uitvoeren zonder service worker.

// data: de gegevens van de push (Payload in src/push.ts); state: het antwoord van GET /api/tasks/:id/state, of null
// (niet na te gaan). Alleen bij zekerheid true: bij twijfel gewoon tonen.
self.tickStale = (data, state) => {
  if (!data || !data.check || !data.taskId || !state) return false;
  // Ingelogd als iemand anders dan voor wie de melding is: dan weten we het niet.
  if (data.to && state.user !== data.to) return false;
  if (!state.open) return true;
  return !!data.remindAt && Date.parse(state.remind_at) !== Date.parse(data.remindAt);
};

// De stand van een taak, met een korte wachttijd; null als dat niet lukt (offline, uitgelogd, serverfout).
self.tickTaskState = async (taskId, ms = 3000) => {
  const ctl = new AbortController();
  const timer = setTimeout(() => ctl.abort(), ms);
  try {
    const res = await fetch(`/api/tasks/${encodeURIComponent(taskId)}/state`, { signal: ctl.signal, cache: 'no-store', redirect: 'manual' });
    if (!res.ok) return null;
    const s = await res.json();
    return s && typeof s === 'object' && typeof s.user === 'string' ? s : null;
  } catch {
    return null;
  } finally {
    clearTimeout(timer);
  }
};
