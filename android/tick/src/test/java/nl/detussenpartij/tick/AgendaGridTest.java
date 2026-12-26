package nl.detussenpartij.tick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

public class AgendaGridTest {
    private static final ZoneId AMS = ZoneId.of("Europe/Amsterdam");

    /** Wandklok in Amsterdam als moment (ms). */
    private static long at(int y, int m, int d, int h, int mi) {
        return LocalDateTime.of(y, m, d, h, mi).atZone(AMS).toInstant().toEpochMilli();
    }

    private static AgendaGrid.Busy busy(String title, long start, long end) {
        return new AgendaGrid.Busy("f1", title, start, end, false, false);
    }

    // Dinsdag 15 december 2026, 10:10.
    private static final long NOW = at(2026, 12, 15, 10, 10);

    @Test
    public void parseWithoutFeedsMeansNoCalendar() throws Exception {
        AgendaGrid.Data d = AgendaGrid.parse(new JSONObject("{\"feeds\":[],\"events\":[],\"freeTitles\":[]}"));
        assertFalse(d.linked());
        assertNull(d.busy);
    }

    @Test
    public void parseReadsEventsAndMarksFreeTitles() throws Exception {
        JSONObject r = new JSONObject()
                .put("feeds", new JSONArray().put(new JSONObject().put("id", "f1").put("name", "Werk")))
                .put("freeTitles", new JSONArray().put("Lunch"))
                .put("events", new JSONArray()
                        .put(new JSONObject().put("feed", "f1").put("title", "Overleg").put("start", "2026-12-15T13:00:00.000Z")
                                .put("end", "2026-12-15T14:00:00.000Z").put("allDay", false).put("free", false))
                        .put(new JSONObject().put("feed", "f1").put("title", "Lunch").put("start", "2026-12-15T11:00:00.000Z")
                                .put("end", "2026-12-15T11:30:00.000Z").put("allDay", false))
                        .put(new JSONObject().put("feed", "f1").put("title", "kapot").put("start", "gisteren")));
        AgendaGrid.Data d = AgendaGrid.parse(r);
        assertTrue(d.linked());
        assertEquals(2, d.busy.size());
        assertFalse(d.busy.get(0).free);
        assertTrue("in Tick op telt niet als bezet gezet", d.busy.get(1).free);
        // Met één agenda geen kleuren.
        assertTrue(d.sources.isEmpty());
    }

    @Test
    public void sourcesOnlyWithTwoOrMoreCalendars() throws Exception {
        JSONArray feeds = new JSONArray()
                .put(new JSONObject().put("id", "a").put("name", " Werk "))
                .put(new JSONObject().put("id", "b").put("name", ""));
        assertEquals("Werk", AgendaGrid.sources(feeds).get("a").name);
        assertEquals(1, AgendaGrid.sources(feeds).get("b").n);
        assertEquals("", AgendaGrid.sources(feeds).get("b").name);
    }

    @Test
    public void pickedColorWinsOverOrder() throws Exception {
        // Q-72: de gekozen kleur (Q-56: 0..7, Q-70: eigen '#rrggbb') gaat voor de kleur op volgorde; null = automatisch.
        JSONArray feeds = new JSONArray()
                .put(new JSONObject().put("id", "a").put("color", 5))
                .put(new JSONObject().put("id", "b").put("color", JSONObject.NULL))
                .put(new JSONObject().put("id", "c").put("color", "#1A2B3C"))
                .put(new JSONObject().put("id", "d"))
                .put(new JSONObject().put("id", "e").put("color", 9))
                .put(new JSONObject().put("id", "f").put("color", "rood"));
        java.util.Map<String, AgendaGrid.Source> src = AgendaGrid.sources(feeds);
        assertEquals(5, src.get("a").n);
        assertEquals("automatisch: op volgorde", 1, src.get("b").n);
        assertEquals(-1, src.get("c").n);
        assertEquals(0xFF1A2B3C, src.get("c").rgb);
        assertEquals(3, src.get("d").n);
        assertEquals("ongeldig nummer: automatisch", 4, src.get("e").n);
        assertEquals("ongeldige tekst: automatisch", 5, src.get("f").n);
    }

    @Test
    public void colorUsesPaletteAccentOrOwnHex() {
        int accent = 0xFF123456;
        assertEquals(accent, AgendaGrid.color(new AgendaGrid.Source("a", "", 0, 0), accent));
        assertEquals(0xFF2F9E44, AgendaGrid.color(new AgendaGrid.Source("a", "", 1, 0), accent));
        assertEquals(0xFF5C7CFA, AgendaGrid.color(new AgendaGrid.Source("a", "", 7, 0), accent));
        assertEquals(0xFFABCDEF, AgendaGrid.color(new AgendaGrid.Source("a", "", -1, 0, 0xFFABCDEF), accent));
        assertEquals("zwart is ook een eigen kleur", 0xFF000000, AgendaGrid.pickedHex("#000000"));
        assertEquals(0, AgendaGrid.pickedHex("#12345"));
        assertEquals(0, AgendaGrid.pickedHex(3));
        assertEquals(-1, AgendaGrid.pickedColor(8));
        assertEquals(-1, AgendaGrid.pickedColor(-1));
        assertEquals(-1, AgendaGrid.pickedColor("2"));
        assertEquals(2, AgendaGrid.pickedColor(2));
    }

    @Test
    public void infoEventsShowOnTheirTimeButAreNotBusy() throws Exception {
        // Q-61: uit een informatieve agenda (free + info): in de dag op zijn tijd, geen strookje, niet bezet, geen gat in de voorstellen.
        JSONObject r = new JSONObject()
                .put("feeds", new JSONArray().put(new JSONObject().put("id", "f1").put("info", true)))
                .put("events", new JSONArray()
                        .put(new JSONObject().put("feed", "f1").put("title", "Training kind").put("start", "2026-12-16T17:00:00.000Z")
                                .put("end", "2026-12-16T18:00:00.000Z").put("allDay", false).put("free", true).put("info", true))
                        .put(new JSONObject().put("feed", "f1").put("title", "Feestdag").put("start", "2026-12-16T00:00:00.000Z")
                                .put("end", "2026-12-17T00:00:00.000Z").put("allDay", true).put("free", true).put("info", true)));
        AgendaGrid.Data d = AgendaGrid.parse(r);
        AgendaGrid.Busy ev = d.busy.get(0);
        assertTrue(ev.info);
        assertTrue(ev.free);
        AgendaGrid.Day day = new AgendaGrid.Day(LocalDate.of(2026, 12, 16), AMS);
        List<AgendaGrid.Event> evs = AgendaGrid.events(day, d.busy);
        assertEquals(1, evs.size());
        assertEquals("Training kind", evs.get(0).busy.title);
        assertEquals(Collections.singletonList("Feestdag"), AgendaGrid.allDayTitles(day, d.busy));
        assertNull("telt niet als bezet", AgendaGrid.busyAt(at(2026, 12, 16, 18, 30), d.busy, AgendaGrid.BLOCK_MS));
        // Een gewone vrije afspraak blijft een strookje.
        List<AgendaGrid.Busy> free = Collections.singletonList(new AgendaGrid.Busy("f1", "Vrij", at(2026, 12, 16, 9, 0), at(2026, 12, 16, 10, 0), false, true));
        assertTrue(AgendaGrid.events(day, free).isEmpty());
        assertEquals(Collections.singletonList("Vrij"), AgendaGrid.allDayTitles(day, free));
    }

    @Test
    public void tasksFromCacheSkipDoneDeletedAndWithoutReminder() throws Exception {
        JSONArray cache = new JSONArray()
                .put(new JSONObject().put("title", "Bellen").put("remind_at", "2026-12-15T14:00:00.000Z"))
                .put(new JSONObject().put("title", "Klaar").put("remind_at", "2026-12-15T14:00:00.000Z").put("done", 1))
                .put(new JSONObject().put("title", "Weg").put("remind_at", "2026-12-15T14:00:00.000Z").put("deleted_at", "2026-12-14T10:00:00Z"))
                .put(new JSONObject().put("title", "Ooit").put("remind_at", JSONObject.NULL));
        List<AgendaGrid.Task> t = AgendaGrid.tasks(cache);
        assertEquals(1, t.size());
        assertEquals("Bellen", t.get(0).title);
    }

    @Test
    public void daysStartToday() {
        List<AgendaGrid.Day> d = AgendaGrid.days(NOW, 14, AMS);
        assertEquals(14, d.size());
        assertEquals(LocalDate.of(2026, 12, 15), d.get(0).date);
        assertEquals(1, d.get(0).wd); // dinsdag
        assertEquals(at(2026, 12, 15, 0, 0), d.get(0).start);
        assertEquals(at(2026, 12, 16, 0, 0), d.get(0).end);
    }

    @Test
    public void slotsMarkPastBusyTipAndTask() {
        AgendaGrid.Day day = AgendaGrid.days(NOW, 1, AMS).get(0);
        List<AgendaGrid.Busy> b = Collections.singletonList(busy("Overleg", at(2026, 12, 15, 13, 0), at(2026, 12, 15, 14, 0)));
        List<AgendaGrid.Task> tasks = Collections.singletonList(new AgendaGrid.Task(at(2026, 12, 15, 16, 10), "Bellen"));
        Set<Long> tips = Collections.singleton(at(2026, 12, 15, 11, 0));
        List<AgendaGrid.Slot> s = AgendaGrid.slots(day, b, tasks, NOW, tips, AMS);
        assertEquals(48, s.size());
        assertTrue(s.get(20).past); // 10:00 is al begonnen
        assertFalse(s.get(21).past); // 10:30
        assertTrue(s.get(22).tip); // 11:00
        assertEquals("Overleg", s.get(26).busy.title); // 13:00
        assertEquals("Overleg", s.get(27).busy.title); // 13:30
        assertNull(s.get(28).busy); // 14:00
        assertEquals("Bellen", s.get(32).task); // 16:00-16:30
        assertNull(s.get(33).task);
    }

    @Test
    public void slotsFollowTheClockOnDstDay() {
        // 29 maart 2026: om 02:00 gaat de klok naar 03:00. Het halfuur 02:00 bestaat niet; Java schuift het naar 03:00.
        long now = at(2026, 3, 28, 12, 0);
        AgendaGrid.Day day = AgendaGrid.days(now, 2, AMS).get(1);
        List<AgendaGrid.Slot> s = AgendaGrid.slots(day, null, Collections.emptyList(), now, Collections.emptySet(), AMS);
        assertEquals(at(2026, 3, 29, 3, 0), s.get(4).at);
        assertEquals(at(2026, 3, 29, 9, 0), s.get(18).at);
        assertEquals(9, s.get(18).h);
    }

    @Test
    public void overlappingEventsGetLanes() {
        AgendaGrid.Day day = AgendaGrid.days(NOW, 1, AMS).get(0);
        List<AgendaGrid.Busy> b = new ArrayList<>();
        b.add(busy("A", at(2026, 12, 15, 9, 0), at(2026, 12, 15, 11, 0)));
        b.add(busy("B", at(2026, 12, 15, 10, 0), at(2026, 12, 15, 10, 30)));
        b.add(busy("C", at(2026, 12, 15, 15, 0), at(2026, 12, 15, 15, 15)));
        b.add(new AgendaGrid.Busy("f1", "Hele dag", at(2026, 12, 15, 0, 0), at(2026, 12, 16, 0, 0), true, false));
        List<AgendaGrid.Event> e = AgendaGrid.events(day, b);
        assertEquals(3, e.size());
        assertEquals("A", e.get(0).busy.title);
        assertEquals(18.0, e.get(0).top, 1e-9);
        assertEquals(4.0, e.get(0).len, 1e-9);
        assertEquals(0, e.get(0).lane);
        assertEquals(2, e.get(0).lanes);
        assertEquals(1, e.get(1).lane);
        assertEquals(2, e.get(1).lanes);
        // Los ervan: één baan, en minstens een half blok hoog.
        assertEquals(1, e.get(2).lanes);
        assertEquals(0.5, e.get(2).len, 1e-9);
        assertEquals(Collections.singletonList("Hele dag"), AgendaGrid.allDayTitles(day, b));
    }

    @Test
    public void eventsAreCutAtMidnight() {
        AgendaGrid.Day day = AgendaGrid.days(NOW, 2, AMS).get(1);
        List<AgendaGrid.Event> e = AgendaGrid.events(day, Collections.singletonList(
                busy("Nachtdienst", at(2026, 12, 15, 22, 0), at(2026, 12, 16, 6, 0))));
        assertEquals(0.0, e.get(0).top, 1e-9);
        assertEquals(12.0, e.get(0).len, 1e-9);
    }

    @Test
    public void freeOrAllDayEventsBlockNothing() {
        List<AgendaGrid.Busy> b = new ArrayList<>();
        b.add(new AgendaGrid.Busy("f1", "Vrij", at(2026, 12, 15, 13, 0), at(2026, 12, 15, 14, 0), false, true));
        b.add(new AgendaGrid.Busy("f1", "Jarig", at(2026, 12, 15, 0, 0), at(2026, 12, 16, 0, 0), true, false));
        assertNull(AgendaGrid.busyAt(at(2026, 12, 15, 13, 0), b, AgendaGrid.BLOCK_MS));
    }

    @Test
    public void tipsAreSoonEveningAndWeekend() {
        // Bezet tot 12:00: het eerste vrije halfuur is 12:00; de eerste doordeweekse avond 18:00; het weekend za 19 dec 08:00.
        List<AgendaGrid.Busy> b = Collections.singletonList(busy("Ochtend", at(2026, 12, 15, 8, 0), at(2026, 12, 15, 12, 0)));
        Set<Long> t = AgendaGrid.tips(b, NOW, AMS);
        assertEquals(3, t.size());
        assertTrue(t.contains(at(2026, 12, 15, 12, 0)));
        assertTrue(t.contains(at(2026, 12, 15, 18, 0)));
        assertTrue(t.contains(at(2026, 12, 19, 8, 0)));
        assertTrue(AgendaGrid.tips(null, NOW, AMS).isEmpty());
    }

    @Test
    public void tipsStartAQuarterAheadAndSkipNight() {
        // 21:50: het eerstvolgende is pas morgen 08:00 (na 21:30 past er geen halfuur meer voor 22:00).
        long late = at(2026, 12, 15, 21, 50);
        Set<Long> t = AgendaGrid.tips(Collections.emptyList(), late, AMS);
        assertTrue(t.contains(at(2026, 12, 16, 8, 0)));
    }

    @Test
    public void openHourAndCount() {
        assertEquals(9, AgendaGrid.openHour(null, NOW, AMS));
        assertEquals(6, AgendaGrid.openHour(null, at(2026, 12, 15, 6, 30), AMS));
        assertEquals(3, AgendaGrid.openHour(null, at(2026, 12, 15, 3, 30), AMS));
        assertEquals(13, AgendaGrid.openHour(at(2026, 12, 20, 14, 0), NOW, AMS));
        assertEquals(14, AgendaGrid.countFor(null, NOW, AMS));
        assertEquals(14, AgendaGrid.countFor(at(2026, 12, 28, 23, 30), NOW, AMS));
        assertEquals(28, AgendaGrid.countFor(at(2026, 12, 29, 9, 0), NOW, AMS));
        assertEquals(42, AgendaGrid.countFor(at(2027, 6, 1, 9, 0), NOW, AMS));
    }

    @Test
    public void wallClockIsLocal() {
        assertEquals(LocalDateTime.of(2026, 12, 15, 13, 30), AgendaGrid.wallClock(at(2026, 12, 15, 13, 30), AMS));
    }

    // Q-59: "Herinner me…" opent meteen het rooster, ook zonder agenda en op een keuze die voorbij of ver weg is.

    @Test
    public void noneIsAGridWithoutAppointmentsOrTips() {
        AgendaGrid.Data d = AgendaGrid.none();
        assertFalse(d.linked());
        assertTrue(d.sources.isEmpty());
        assertTrue(AgendaGrid.tips(d.busy, NOW, AMS).isEmpty());
        AgendaGrid.Day day = AgendaGrid.days(NOW, 1, AMS).get(0);
        List<AgendaGrid.Slot> s = AgendaGrid.slots(day, d.busy, Collections.emptyList(), NOW, AgendaGrid.tips(d.busy, NOW, AMS), AMS);
        assertEquals(AgendaGrid.SLOTS_PER_DAY, s.size());
        for (AgendaGrid.Slot x : s) {
            assertNull(x.busy);
            assertFalse(x.tip);
        }
        assertTrue(AgendaGrid.events(day, d.busy).isEmpty());
        assertTrue(AgendaGrid.allDayTitles(day, d.busy).isEmpty());
    }

    @Test
    public void opensOnAPickStillToCome() {
        List<AgendaGrid.Day> days = AgendaGrid.days(NOW, 14, AMS);
        long tomorrow10 = at(2026, 12, 16, 10, 0);
        assertEquals(Long.valueOf(tomorrow10), AgendaGrid.ahead(tomorrow10, NOW, days));
        assertEquals(9, AgendaGrid.openHour(AgendaGrid.ahead(tomorrow10, NOW, days), NOW, AMS));
    }

    @Test
    public void opensOnNowWithoutAPickOrWithAPastOrFarPick() {
        List<AgendaGrid.Day> days = AgendaGrid.days(NOW, 14, AMS);
        assertNull(AgendaGrid.ahead(null, NOW, days));
        // Voorbij (vanochtend 08:00): op nu, dus een uur voor 10:10.
        Long past = AgendaGrid.ahead(at(2026, 12, 15, 8, 0), NOW, days);
        assertNull(past);
        assertEquals(9, AgendaGrid.openHour(past, NOW, AMS));
        // Verder weg dan het rooster (over twee maanden): ook op nu.
        assertNull(AgendaGrid.ahead(at(2027, 2, 15, 20, 0), NOW, days));
        // De laatste dag telt nog mee, de dag erna niet.
        assertEquals(Long.valueOf(at(2026, 12, 28, 23, 30)), AgendaGrid.ahead(at(2026, 12, 28, 23, 30), NOW, days));
        assertNull(AgendaGrid.ahead(at(2026, 12, 29, 0, 0), NOW, days));
    }

    /** Azoren, 28 maart 2027: de dag begint om 01:00. Een afspraak van 27 maart 23:00 staat alleen op de 27e (Q-100). */
    @Test
    public void aDayWithoutMidnightStartsAtOne() {
        List<AgendaGrid.Day> days = AgendaGrid.days(java.time.Instant.parse("2027-03-27T12:00:00Z").toEpochMilli(), 3, ZoneId.of("Atlantic/Azores"));
        assertEquals("2027-03-28T01:00:00Z", java.time.Instant.ofEpochMilli(days.get(1).start).toString());
        long start = java.time.Instant.parse("2027-03-28T00:00:00Z").toEpochMilli();
        List<AgendaGrid.Busy> late = Collections.singletonList(busy("x", start, start + 30 * 60_000));
        assertEquals(1, AgendaGrid.events(days.get(0), late).size());
        assertEquals(0, AgendaGrid.events(days.get(1), late).size());
        assertEquals(0, AgendaGrid.events(days.get(2), late).size());
    }
}
