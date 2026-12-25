'use strict';

// Klassiek script voor de service worker (importScripts): is een herinnering intussen achterhaald? Een push kan minuten
// later binnenkomen (telefoon in slaap, even geen netwerk), of pas als de pc weer aangaat: de pushdienst bewaart hem
// tot een uur (DEFAULT_TTL in src/push.ts). Is de taak intussen elders afgevinkt, verwijderd of verzet, dan toont de
// service worker hem niet. Los van sw.js, zodat de test het kan uitvoeren zonder service worker.

// data: de gegevens van de push (Payload in src/push.ts); state: het antwoord van GET /api/tasks/:id/state, of
// null/false (niet na te gaan). Alleen bij zekerheid true: bij twijfel gewoon tonen.
self.tickStale = (data, state) => {
  if (!data || !data.check || !data.taskId || !state) return false;
  // Ingelogd als iemand anders dan voor wie de melding is: dan weten we het niet.
  if (data.to && state.user !== data.to) return false;
  if (!state.open) return true;
  return !!data.remindAt && Date.parse(state.remind_at) !== Date.parse(data.remindAt);
};

// De stand van een taak, met een korte wachttijd. null: nu niet te bereiken (geen netwerk, time-out, serverfout), dus
// later nog eens proberen; false: de server antwoordde zonder stand (uitgelogd, geweigerd), opnieuw vragen helpt niet.
self.tickTaskState = async (taskId, ms = 3000) => {
  const ctl = new AbortController();
  const timer = setTimeout(() => ctl.abort(), ms);
  try {
    const res = await fetch(`/api/tasks/${encodeURIComponent(taskId)}/state`, { signal: ctl.signal, cache: 'no-store', redirect: 'manual' });
    if (res.status >= 500 || res.status === 408 || res.status === 429) return null;
    if (!res.ok) return false; // ook een redirect naar de inlog (opaqueredirect, status 0)
    const s = await res.json();
    return s && typeof s === 'object' && typeof s.user === 'string' ? s : false;
  } catch {
    return null;
  } finally {
    clearTimeout(timer);
  }
};

// Wachttijden tussen de pogingen vóór het tonen. Net na het opstarten of uit de slaap is het netwerk er vaak nog niet
// helemaal, terwijl de push die de pushdienst bewaarde er al wel is: zonder opnieuw proberen kwam zo een herinnering
// van een taak die een uur eerder op de telefoon was afgevinkt (Q-42). Samen met de pogingen (elk hoogstens 3 s)
// ruim binnen de tijd die een browser een push-afhandeling geeft (bij Firefox zo'n 30 s).
self.tickBeforeShow = [1500, 3000, 5000];
// Lukte het toen niet, dan staat de melding er; daarna nog een paar keer kijken en hem weghalen als hij achterhaald is.
self.tickAfterShow = [15000, 30000, 60000];

// Vraagt de stand tot er antwoord is: meteen, en daarna na elke wachttijd. Geeft de stand, false (antwoord zonder stand)
// of null (nooit te bereiken). io.state(taskId) en io.sleep(ms): in sw.js tickTaskState en een timer, in de test nep.
self.tickStateSoon = async (taskId, waits, io) => {
  let state = await io.state(taskId);
  for (const ms of waits) {
    if (state !== null) break;
    await io.sleep(ms);
    state = await io.state(taskId);
  }
  return state;
};

// Een herinnering (data.check) ontvangen: eerst navragen of hij nog klopt. Achterhaald: niet tonen, en een oude melding
// ervan weghalen. Nog open (of van een ander account, of uitgelogd): tonen. Niet te bereiken, ook niet na opnieuw
// proberen: toch tonen (liever een melding te veel dan een gemiste herinnering), en daarna nog even blijven kijken.
// io: { state, sleep, show(), close(), quiet?(stand) } (close haalt de melding met deze tag weg; quiet is er alleen in Safari:
// daar mag een push niet zonder zichtbare melding voorbijgaan). Geeft 'skipped', 'shown' of 'closed'.
self.tickReminder = async (data, io) => {
  const first = await self.tickStateSoon(data.taskId, self.tickBeforeShow, io);
  if (self.tickStale(data, first)) {
    await io.close();
    if (io.quiet) await io.quiet(first);
    return 'skipped';
  }
  await io.show();
  if (first !== null) return 'shown';
  const [wait, ...rest] = self.tickAfterShow;
  await io.sleep(wait);
  if (self.tickStale(data, await self.tickStateSoon(data.taskId, rest, io))) {
    await io.close();
    return 'closed';
  }
  return 'shown';
};

// Andere herinneringen die nog op dit apparaat staan (getoond voordat de taak elders werd afgevinkt, bijvoorbeeld vlak
// voor de pc in slaap ging) bij elke push nalopen en de achterhaalde weghalen. notes: de getoonde meldingen
// (registration.getNotifications()), zonder die van deze push; hoogstens `max`, één poging per melding.
self.tickSweep = async (notes, state, max = 10) => {
  const checks = notes.filter((n) => n && n.data && n.data.check && n.data.taskId).slice(0, max);
  let closed = 0;
  await Promise.all(checks.map(async (n) => {
    if (self.tickStale(n.data, await state(n.data.taskId))) {
      n.close();
      closed++;
    }
  }));
  return closed;
};
