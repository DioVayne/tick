// Kies in je agenda: een rooster met dagkolommen naast elkaar (smal 3 in beeld en vegen, breed 7 met pijlen per week),
// per kolom de hele dag in halve uren. Afspraken uit gekoppelde agenda's staan er gedempt in, met de titel; de voorstellen
// van de planner zijn gele halve uren met een ster; een taak met een herinnering staat als grijze tekst in zijn halfuur.
// Elk halfuur dat nog komt is te kiezen, ook tijdens een afspraak (eigen verantwoordelijkheid). Eén tik kiest en sluit.
// Q-69: kleuren zoals het rooster in de Android-app. Een tik op een afspraak kiest géén tijd maar toont een kaartje met de
// hele titel, de tijd en de agenda, met een knop om toch dat halfuur te kiezen; met de muis erboven alleen het kaartje.
// Q-54: "Herinner me…" opent dit rooster meteen (ook zonder gekoppelde agenda: dan zonder afspraken). Bovenaan staat wat er
// nu staat; onderaan op een vaste plek Wissen en "Andere datum…" (de gewone datumkiezer, die niet terugleidt naar hier).
// Smal is het (bijna) volledig scherm, met dezelfde pijlen per week als breed.
// Het rekenwerk staat in agendagrid.js; de afspraken komen uit agenda.js.
import { allDayTitles, dayEvents, daySlots, gridDays, MAX_DAYS, openHour, PAGE_DAYS, tipSet } from './agendagrid.js';
import { busyNow, sourceName, sourceOf, sourcesNow } from './agenda.js';
import { dateLocale, t } from './i18n.js';
import { whenText } from './planner.js';
import { backCloses, narrow } from './popover.js';
import { getTimeZone } from './repeat.js';
import { el, fromLocalInput, toLocalInput } from './render.js';
import { icon } from './icons.js';
import { state } from './store.js';
import { onMinute } from './clock.js';

/**
 * @param {HTMLElement} anchor de knop die de kiezer opent (focus gaat daar weer heen)
 * @param {string} current 'YYYY-MM-DDTHH:MM' (de huidige keuze) of leeg
 * @param {(value: string) => void} onPick met de gekozen wandklok 'YYYY-MM-DDTHH:MM'
 * @param {{ onOther?: () => void, onDismiss?: () => void, onClear?: () => void, title?: string, note?: string }} [opts]
 *   onOther: "Andere datum…" (de gewone datumkiezer); onClear: Wissen (alleen getoond als er een keuze is);
 *   title: de kop (standaard "Kies een tijd"); note: een korte opmerking onder de kop (bij een herhalende taak: alleen deze keer)
 */
export function openAgendaPicker(anchor, current, onPick, { onOther, onDismiss, onClear, title, note } = {}) {
  let now = Date.now(); // schuift elke minuut mee zolang het rooster open is (Q-65)
  const busy = busyNow();
  const tips = tipSet(busy, now);
  const tasks = state.open.filter((x) => x.remind_at && !x.done && !x.deleted_at).map((x) => ({ at: Date.parse(x.remind_at), title: x.title }));
  const pickedIso = current ? fromLocalInput(current) : null;
  const picked = pickedIso ? Date.parse(pickedIso) : null;
  let count = PAGE_DAYS;
  if (picked != null) while (count < MAX_DAYS && picked >= gridDays(now, count).at(-1).end) count += PAGE_DAYS;

  const wide = !narrow.matches;
  const locale = dateLocale();
  const fmtWd = new Intl.DateTimeFormat(locale, { weekday: 'short', timeZone: 'UTC' });
  const fmtMo = new Intl.DateTimeFormat(locale, { month: 'short', timeZone: 'UTC' });
  const fmtRange = new Intl.DateTimeFormat(locale, { day: 'numeric', month: 'short', timeZone: 'UTC' });
  const hm = (/** @type {number} */ h, /** @type {number} */ mi) => `${String(h).padStart(2, '0')}:${String(mi).padStart(2, '0')}`;

  const grid = el('div', { class: 'apick-grid', role: 'grid', 'aria-label': t('apick.title') });
  const scroll = el('div', { class: 'apick-scroll' }, grid);
  const range = el('span', { class: 'apick-range', 'aria-live': 'polite' });
  const colW = () => {
    const tw = parseFloat(getComputedStyle(grid).getPropertyValue('--apick-timew')) || 48;
    return (scroll.clientWidth - tw) / (wide ? 7 : 3);
  };
  const go = (/** @type {number} */ n) => scroll.scrollBy({ left: n * colW() * 7, behavior: 'smooth' });
  const heading = title ?? t('apick.title');
  // Wat er nu staat (ook als het buiten het rooster valt: voorbij, of verder weg dan de dagen hier).
  const nowText = picked != null ? whenText(picked, now) : null;
  const sub = [nowText ? t('apick.current', { when: nowText }) : null, note].filter(Boolean).join(' · ');
  const dialog = el('dialog', { class: 'apick' + (wide ? '' : ' sheet'), 'aria-label': heading },
    el('div', { class: 'apick-top' },
      el('strong', { class: 'apick-title' }, heading),
      el('span', { class: 'apick-nav' },
        el('button', { type: 'button', class: 'apick-arrow', 'aria-label': t('apick.prev'), onclick: () => go(-1) }, '‹'),
        range,
        el('button', { type: 'button', class: 'apick-arrow', 'aria-label': t('apick.next'), onclick: () => go(1) }, '›')),
      el('button', { type: 'button', class: 'apick-close', 'aria-label': t('apick.close'), onclick: () => finish(null) }, '✕'),
      sub ? el('span', { class: 'apick-sub' + (nowText ? ' set' : '') }, sub) : null),
    scroll,
    // Onderaan: een korte legenda en op een vaste plek de knoppen Wissen (als er iets staat) en "Andere datum…".
    el('div', { class: 'apick-foot' },
      el('div', { class: 'apick-legend' },
        el('span', { class: 'apick-lg' }, el('i', { class: 'apick-sw free' }), t('apick.free')),
        busy ? el('span', { class: 'apick-lg' }, el('i', { class: 'apick-sw busy' }), t('apick.busy')) : null,
        tips.size ? el('span', { class: 'apick-lg' }, el('i', { class: 'apick-sw tip' }), t('apick.tip')) : null,
        busy?.some((b) => /** @type {{ info?: boolean }} */ (b).info) ? el('span', { class: 'apick-lg' }, el('i', { class: 'apick-sw info' }), t('apick.info')) : null,
        // Uit welke agenda (Q-53): met twee of meer agenda's de kleur per agenda.
        ...sourcesNow().map((src) => el('span', { class: `apick-lg src src-${src.n}` }, el('i', { class: 'apick-sw srcsw' }), sourceName(src))),
        el('span', { class: 'apick-lg' }, el('i', { class: 'apick-tk' }, '· ' + t('apick.task_word')), ' ', t('apick.task'))),
      onClear || onOther ? el('div', { class: 'apick-acts' },
        onClear && picked != null ? el('button', { type: 'button', class: 'apick-clear', onclick: () => finish(null, onClear) }, t('dp.clear')) : null,
        onOther ? el('button', { type: 'button', class: 'apick-other', onclick: () => finish(null, onOther) }, icon('calendar'), t('apick.other')) : null) : null));

  function draw() {
    const days = gridDays(now, count);
    grid.style.setProperty('--apick-days', String(days.length));
    const kids = [el('div', { class: 'apick-corner' })];
    days.forEach((day, i) => {
      const date = new Date(Date.UTC(day.y, day.m - 1, day.d));
      const label = i === 0 ? t('apick.today') : i === 1 ? t('apick.tomorrow') : fmtWd.format(date);
      const head = el('div', { class: 'apick-day' + (i === 0 ? ' today' : '') + (day.wd >= 5 ? ' weekend' : ''), role: 'columnheader' },
        el('span', { class: 'apick-wd' }, label),
        el('span', { class: 'apick-dn' }, String(day.d)),
        i === 0 || day.d === 1 ? el('span', { class: 'apick-mo' }, fmtMo.format(date)) : null,
        ...allDayTitles(day, busy).slice(0, 2).map((title) => el('span', { class: 'apick-allday', title: t('apick.allday') }, title || t('cal.busy'))));
      head.style.setProperty('--apick-col', String(i + 2));
      kids.push(head);
    });
    const more = el('div', { class: 'apick-morehead' }, count < MAX_DAYS ? el('button', {
      type: 'button', class: 'apick-more', onclick: () => {
        const left = scroll.scrollLeft;
        count = Math.min(count + PAGE_DAYS, MAX_DAYS);
        draw();
        scroll.scrollLeft = left + colW();
      },
    }, t('apick.more'), el('small', {}, t('apick.more_sub'))) : null);
    more.style.setProperty('--apick-col', String(days.length + 2));
    kids.push(more);
    kids.push(el('div', { class: 'apick-times', 'aria-hidden': 'true' },
      ...Array.from({ length: 48 }, (_, i) => el('div', { class: 'apick-t' }, i % 2 ? '' : hm(i / 2, 0)))));
    days.forEach((day, d) => {
      const col = el('div', { class: 'apick-col' + (day.wd >= 5 ? ' weekend' : ''), role: 'row' });
      col.style.setProperty('--apick-col', String(d + 2));
      const evs = dayEvents(day, busy);
      // Q-61: de gestreepte afspraken uit een informatieve agenda zijn alleen te zien; voor een schermlezer staan ze in het halfuur.
      const infos = evs.filter((ev) => ev.info);
      for (const [i, s] of daySlots(day, { busy, tasks, now, tips }).entries()) {
        const hour = i % 2 ? '' : ' hour';
        const night = s.h < 6 || s.h >= 23 ? ' night' : '';
        if (s.past) { col.append(el('div', { class: 'apick-slot past' + hour, role: 'gridcell' })); continue; }
        const kind = s.at === picked ? 'picked' : s.busy ? 'busy' : s.tip ? 'tip' : 'free';
        const when = whenText(s.at, now);
        const src = s.busy ? sourceOf(/** @type {{ feed?: string }} */ (s.busy).feed) : null;
        const label = s.busy ? t('apick.slot_busy', { when, title: (s.busy.title || t('cal.busy')) + (src ? ` (${sourceName(src)})` : '') }) : when;
        const info = infos.filter((ev) => ev.start < s.at + 30 * 60_000 && ev.end > s.at).map((ev) => ev.title || t('cal.busy'));
        const infoText = info.length ? ` · ${t('apick.slot_info', { title: info.join(', ') })}` : '';
        col.append(el('button', {
          type: 'button', class: `apick-slot ${kind}${hour}${night}`, role: 'gridcell', 'data-d': d, 'data-i': i, 'data-at': s.at,
          'aria-label': label + infoText + (s.task ? ` · ${s.task}` : ''), 'aria-pressed': kind === 'picked' ? 'true' : false,
          onclick: () => finish(s.at),
        }, el('span', { class: 'apick-tm' }, hm(s.h, s.mi)), s.task ? el('span', { class: 'apick-tk' }, '· ' + s.task) : null));
      }
      for (const ev of evs) {
        const src = sourceOf(ev.feed);
        // Q-61: uit een informatieve agenda: lichter en gestreept, en de halve uren eronder blijven vrij en kiesbaar.
        // Voor een schermlezer staat alles al in de halve uren eronder; dit vlak is voor de muis en de vinger.
        const box = el('div', { class: 'apick-ev' + (ev.info ? ' info' : '') + (src ? ` src src-${src.n}` : ''), 'aria-hidden': 'true' },
          el('b', {}, ev.title || t('cal.busy')),
          ev.len >= 2 ? el('span', {}, `${whenTime(ev.start)}–${whenTime(ev.end)}`) : null);
        // Twee regels titel als er plek is voor ook de tijd eronder (een uur of langer), anders één.
        box.style.setProperty('--clamp', String(ev.info ? 1 : ev.len >= 3 ? 3 : ev.len >= 2 ? 2 : 1)); // ter info: smal, één regel
        box.addEventListener('click', (e) => { e.stopPropagation(); showPop(box, ev, e.clientX, e.clientY, true); });
        box.addEventListener('pointerenter', (e) => { if (e.pointerType === 'mouse' && !pinned) showPop(box, ev, e.clientX, e.clientY, false); });
        box.addEventListener('pointerleave', (e) => { if (e.pointerType === 'mouse' && !pinned) hidePop(); });
        box.style.setProperty('--top', String(ev.top));
        box.style.setProperty('--len', String(ev.len));
        box.style.setProperty('--lane', String(ev.lane));
        box.style.setProperty('--lanes', String(ev.lanes));
        col.append(box);
      }
      if (d === 0) {
        const line = el('div', { class: 'apick-now', 'aria-hidden': 'true' });
        line.style.setProperty('--top', String((now - day.start) / (30 * 60_000)));
        col.append(line);
      }
      kids.push(col);
    });
    const tail = el('div', { class: 'apick-tail' });
    tail.style.setProperty('--apick-col', String(days.length + 2));
    kids.push(tail);
    grid.replaceChildren(...kids);
    showRange();
  }
  const fmtTime = new Intl.DateTimeFormat(locale, { hour: '2-digit', minute: '2-digit', timeZone: getTimeZone() });
  function whenTime(/** @type {number} */ ms) { return fmtTime.format(ms); }

  // Het kaartje bij een afspraak (Q-69). Vastgezet (na een tik of klik) met de knop "Kies HH:MM" voor het halfuur waar je
  // tikte, als dat nog komt; dicht met een tik ernaast, scrollen of Esc.
  const pop = el('div', { class: 'apick-pop', hidden: true });
  let pinned = false;
  /**
   * @param {HTMLElement} box @param {import('./agendagrid.js').GridEvent} ev @param {number} x @param {number} y
   * @param {boolean} pin
   */
  function showPop(box, ev, x, y, pin) {
    pinned = pin;
    const src = sourceOf(ev.feed);
    const meta = [`${whenTime(ev.start)}–${whenTime(ev.end)}`, src ? sourceName(src) : null, ev.info ? t('cal.info_label') : null].filter(Boolean).join(' · ');
    // Het halfuur onder de vinger: de knop van dat halfuur ligt onder de afspraak.
    const under = pin ? /** @type {HTMLElement | undefined} */ (document.elementsFromPoint(x, y).find((n) => n instanceof HTMLElement && n.matches('.apick-slot[data-at]'))) : undefined;
    const at = under ? Number(under.dataset.at) : null;
    pop.className = 'apick-pop' + (pin ? '' : ' hover') + (src ? ` src src-${src.n}` : '');
    pop.replaceChildren(...[
      el('b', {}, ev.title || t('cal.busy')),
      el('span', { class: 'apick-pop-meta' }, meta),
      at != null && at > now ? el('button', { type: 'button', class: 'apick-pop-pick', onclick: () => finish(at) }, t('apick.pick_at', { time: whenTime(at) })) : null,
    ].filter((n) => n !== null));
    pop.hidden = false;
    // Onder de afspraak (of erboven als daar geen plek is), binnen het venster.
    const d = dialog.getBoundingClientRect();
    const r = box.getBoundingClientRect();
    const w = pop.offsetWidth, h = pop.offsetHeight;
    const left = Math.max(8, Math.min(r.left - d.left, d.width - w - 8));
    const below = Math.min(r.bottom, y + 40) - d.top + 6;
    const top = below + h > d.height - 8 ? Math.max(8, Math.max(r.top, y - 40) - d.top - h - 6) : below;
    pop.style.left = left + 'px';
    pop.style.top = top + 'px';
    if (pin) /** @type {HTMLElement | null} */ (pop.querySelector('button'))?.focus({ preventScroll: true });
  }
  function hidePop() { pinned = false; pop.hidden = true; }
  scroll.addEventListener('scroll', () => { if (!pop.hidden) hidePop(); }, { passive: true });
  dialog.addEventListener('click', (e) => { if (!pop.hidden && !pop.contains(/** @type {Node} */ (e.target))) hidePop(); });

  function showRange() {
    const days = gridDays(now, count);
    const first = Math.max(0, Math.min(Math.round(scroll.scrollLeft / colW()), days.length - 1));
    const last = Math.min(first + (wide ? 6 : 2), days.length - 1);
    const d = (/** @type {number} */ i) => new Date(Date.UTC(days[i].y, days[i].m - 1, days[i].d));
    range.textContent = `${fmtRange.format(d(first))} – ${fmtRange.format(d(last))}`;
  }
  scroll.addEventListener('scroll', showRange, { passive: true });
  const sizer = new ResizeObserver(() => { grid.style.setProperty('--apick-vw', scroll.clientWidth + 'px'); showRange(); });
  sizer.observe(scroll);

  // Pijltjes: een halfuur op en neer, een dag links en rechts.
  grid.addEventListener('keydown', (e) => {
    const b = /** @type {HTMLElement} */ (e.target);
    if (!b.dataset?.i) return;
    const step = { ArrowUp: [0, -1], ArrowDown: [0, 1], ArrowLeft: [-1, 0], ArrowRight: [1, 0] }[e.key];
    if (!step) return;
    e.preventDefault();
    let d = Number(b.dataset.d), i = Number(b.dataset.i);
    for (let n = 0; n < 96; n++) {
      d += step[0]; i += step[1];
      const next = /** @type {HTMLElement | null} */ (grid.querySelector(`[data-d="${d}"][data-i="${i}"]`));
      if (next) { next.focus(); return; }
      if (i < 0 || i > 47 || d < 0 || d >= count) return;
    }
  });

  // Q-65: elke minuut de nu-lijn verder en begonnen halve uren grijs (niet meer te kiezen), zonder te tekenen of te
  // scrollen; op een nieuwe dag het hele rooster opnieuw (vandaag is dan morgen), op dezelfde plek.
  const stopTick = onMinute(({ now: t, newDay }) => {
    now = t;
    if (newDay) {
      const { scrollLeft, scrollTop } = scroll;
      draw();
      scroll.scrollLeft = scrollLeft;
      scroll.scrollTop = scrollTop;
      return;
    }
    const [today] = gridDays(now, 1);
    const line = /** @type {HTMLElement | null} */ (grid.querySelector('.apick-now'));
    line?.style.setProperty('--top', String((now - today.start) / (30 * 60_000)));
    for (const b of grid.querySelectorAll('.apick-slot[data-d="0"][data-at]')) {
      if (Number(/** @type {HTMLElement} */ (b).dataset.at) > now) continue;
      const hour = b.classList.contains('hour') ? ' hour' : '';
      const refocus = document.activeElement === b;
      const past = el('div', { class: 'apick-slot past' + hour, role: 'gridcell' });
      b.replaceWith(past);
      if (refocus) /** @type {HTMLElement | null} */ (grid.querySelector('.apick-slot.picked, .apick-slot.tip, .apick-slot.free'))?.focus({ preventScroll: true });
    }
  });

  let done = false;
  let release = /** @type {(() => Promise<void>) | null} */ (null);
  /**
   * @param {number | null} at gekozen moment, of null (dicht zonder keuze)
   * @param {() => void} [then] daarna (Andere datum, Wissen), pas als ook het history-item van de sheet weg is
   */
  function finish(at, then) {
    if (done) return;
    done = true;
    stopTick();
    sizer.disconnect();
    const gone = release?.() ?? Promise.resolve();
    if (dialog.open) dialog.close();
    dialog.remove();
    if (at != null) { anchor.focus(); onPick(toLocalInput(new Date(at).toISOString())); }
    else if (then) gone.then(then);
    else { anchor.focus(); onDismiss?.(); }
  }
  dialog.addEventListener('cancel', (e) => { e.preventDefault(); if (!pop.hidden) hidePop(); else finish(null); });
  dialog.addEventListener('click', (e) => { if (e.target === dialog) finish(null); });
  dialog.addEventListener('keydown', (e) => { if (e.key === 'Escape') e.stopPropagation(); });

  draw();
  dialog.append(pop);
  document.body.append(dialog);
  dialog.showModal();
  if (!wide) release = backCloses(() => finish(null));
  grid.style.setProperty('--apick-vw', scroll.clientWidth + 'px');
  // Open op de keuze (of op nu, als die voorbij is of er geen is), een uur ervoor.
  const days = gridDays(now, count);
  const ahead = picked != null && picked > now && picked < days.at(-1).end ? picked : null;
  const col = ahead != null ? Math.max(days.findIndex((d) => ahead >= d.start && ahead < d.end), 0) : 0;
  const rowH = /** @type {HTMLElement | null} */ (grid.querySelector('.apick-slot'))?.offsetHeight || 28;
  scroll.scrollTo({ top: openHour(ahead, now) * 2 * rowH, left: Math.max(col - (wide ? 0 : 1), 0) * colW() });
  /** @type {HTMLElement | null} */ (grid.querySelector('.apick-slot.picked, .apick-slot.tip, .apick-slot.free'))?.focus({ preventScroll: true });
}
