package nl.detussenpartij.tick;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Het rekenwerk van "Herinner me…" (het rooster) bij snel toevoegen (Q-55, Q-59), zonder Android: welke dagen, welke halve uren per dag,
 * welke afspraken waar staan en welke halve uren de planner voorstelt. Een kopie van public/agendagrid.js en
 * calendarSlots/busyAt uit public/planner.js, zodat de telefoon hetzelfde rooster toont als de web-app. De afspraken
 * komen van GET /api/calendar/events. Alles in de zone van de telefoon (net als de rest van snel toevoegen).
 */
final class AgendaGrid {
    private AgendaGrid() {}

    static final long BLOCK_MS = 30 * 60_000L;
    static final int SLOTS_PER_DAY = 48;
    /** Zoveel dagen tegelijk, en zoveel erbij met "Meer dagen". */
    static final int PAGE_DAYS = 14;
    /** Zover kijkt de kiezer hooguit vooruit: zo ver bewaart de server de afspraken. */
    static final int MAX_DAYS = 42;
    /** Zonder keuze opent de kiezer hier (of een uur voor nu, als dat later is). */
    static final int OPEN_HOUR = 6;
    /** Zoveel kleuren voor agenda's; daarna beginnen ze opnieuw. */
    static final int SOURCE_COLORS = 8;
    /**
     * De vaste kleuren per agenda, zoals .src-0 … .src-7 in style.css (licht en donker dezelfde). Nummer 0 is het accent
     * van de app (staat hier als 0; zie {@link #color}).
     */
    static final int[] PALETTE = {0, 0xFF2F9E44, 0xFFAE3EC9, 0xFFE8590C, 0xFF0C8599, 0xFFE64980, 0xFFC08A00, 0xFF5C7CFA};

    private static final long HORIZON_MS = 14 * 86_400_000L;
    private static final int DAY_START = 8 * 60;
    private static final int DAY_END = 22 * 60;
    private static final long LEAD_MS = 15 * 60_000L;

    /**
     * Een afspraak. free: de agenda zegt zelf "vrij", of je zette de titel in Tick op "telt niet als bezet". info: uit een
     * informatieve agenda (Q-61): wel op zijn tijd te zien (gestreept), maar telt niet als bezet (dan is free ook waar).
     */
    static final class Busy {
        final String feed, title;
        final long start, end;
        final boolean allDay, free, info;

        Busy(String feed, String title, long start, long end, boolean allDay, boolean free) {
            this(feed, title, start, end, allDay, free, false);
        }

        Busy(String feed, String title, long start, long end, boolean allDay, boolean free, boolean info) {
            this.feed = feed;
            this.title = title;
            this.start = start;
            this.end = end;
            this.allDay = allDay;
            this.free = free || info;
            this.info = info;
        }
    }

    /**
     * Uit welke agenda: naam (kan leeg zijn) en kleur. n: vast kleurnummer (0..7), zelf gekozen (Q-56) of anders op de
     * volgorde van koppelen; -1 bij een eigen kleur (Q-70), die dan in rgb staat (0xFFrrggbb).
     */
    static final class Source {
        final String id, name;
        final int n, index, rgb;

        Source(String id, String name, int n, int index) {
            this(id, name, n, index, 0);
        }

        Source(String id, String name, int n, int index, int rgb) {
            this.id = id;
            this.name = name;
            this.n = n;
            this.index = index;
            this.rgb = rgb;
        }
    }

    /** Een zelf gekozen vaste kleur (0..7) als die geldig is, anders -1 (automatisch). Zoals pickedColor in agendagrid.js. */
    static int pickedColor(Object c) {
        if (!(c instanceof Integer || c instanceof Long)) return -1;
        long n = ((Number) c).longValue();
        return n >= 0 && n < SOURCE_COLORS ? (int) n : -1;
    }

    /** Een eigen kleur (Q-70, '#rrggbb') als 0xFFrrggbb, of 0 als het geen geldige is. Zoals pickedHex in agendagrid.js. */
    static int pickedHex(Object c) {
        if (!(c instanceof String)) return 0;
        String s = (String) c;
        if (!s.matches("#[0-9a-fA-F]{6}")) return 0;
        return 0xFF000000 | Integer.parseInt(s.substring(1), 16);
    }

    /** De kleur van een agenda: een eigen kleur, of een vaste (0 = het accent van de app). */
    static int color(Source s, int accent) {
        if (s.n < 0) return s.rgb;
        return s.n == 0 ? accent : PALETTE[s.n];
    }

    /** Het antwoord van de server, gelezen. busy is null zonder gekoppelde agenda. */
    static final class Data {
        final List<Busy> busy;
        final Map<String, Source> sources;

        Data(List<Busy> busy, Map<String, Source> sources) {
            this.busy = busy;
            this.sources = sources;
        }

        boolean linked() {
            return busy != null;
        }
    }

    /** Een dag van het rooster: begin en eind als moment (ms), wd 0 = maandag. */
    static final class Day {
        final LocalDate date;
        final long start, end;
        final int wd;
        final ZoneId zone;

        Day(LocalDate date, ZoneId zone) {
            this.date = date;
            this.zone = zone;
            start = date.atStartOfDay(zone).toInstant().toEpochMilli();
            end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
            wd = date.getDayOfWeek().getValue() - 1;
        }
    }

    /** Een halfuur. past: begonnen of voorbij (niet te kiezen). busy: de afspraak op dat moment. task: een taak met een herinnering erin. */
    static final class Slot {
        final long at;
        final int h, mi;
        final boolean past, tip;
        final Busy busy;
        final String task;

        Slot(long at, int h, int mi, boolean past, Busy busy, boolean tip, String task) {
            this.at = at;
            this.h = h;
            this.mi = mi;
            this.past = past;
            this.busy = busy;
            this.tip = tip;
            this.task = task;
        }
    }

    /** Een afspraak op een dag: top en len in halve uren vanaf middernacht; naast elkaar als ze overlappen (lane van lanes). */
    static final class Event {
        final Busy busy;
        final double top, len;
        final int lane;
        int lanes = 1;

        Event(Busy busy, double top, double len, int lane) {
            this.busy = busy;
            this.top = top;
            this.len = len;
            this.lane = lane;
        }
    }

    /** Een taak met een herinnering (voor de grijze tekst in zijn halfuur). */
    static final class Task {
        final long at;
        final String title;

        Task(long at, String title) {
            this.at = at;
            this.title = title;
        }
    }

    /**
     * Het antwoord van GET /api/calendar/events ({ feeds, events, freeTitles }). Zonder feeds: busy null (geen agenda
     * gekoppeld). Kapotte afspraken slaat hij over.
     */
    static Data parse(JSONObject r) {
        JSONArray feeds = r.optJSONArray("feeds");
        if (feeds == null || feeds.length() == 0) return new Data(null, Collections.emptyMap());
        Set<String> marked = new HashSet<>();
        JSONArray ft = r.optJSONArray("freeTitles");
        for (int i = 0; ft != null && i < ft.length(); i++) marked.add(ft.optString(i));
        List<Busy> out = new ArrayList<>();
        JSONArray evs = r.optJSONArray("events");
        for (int i = 0; evs != null && i < evs.length(); i++) {
            JSONObject e = evs.optJSONObject(i);
            if (e == null) continue;
            try {
                String title = e.optString("title", "");
                boolean mine = !title.isEmpty() && marked.contains(title);
                out.add(new Busy(e.optString("feed", ""), title, Instant.parse(e.getString("start")).toEpochMilli(),
                        Instant.parse(e.getString("end")).toEpochMilli(), e.optBoolean("allDay"), e.optBoolean("free") || mine, e.optBoolean("info")));
            } catch (Exception ignored) {
                // Een afspraak zonder geldige tijden: overslaan.
            }
        }
        return new Data(out, sources(feeds));
    }

    /**
     * Per agenda naam en kleur; met één agenda (of geen) leeg: dan komt alles uit dezelfde. Een zelf gekozen kleur
     * (`color`: 0..7 of '#rrggbb') gaat voor de automatische op volgorde, zoals feedSources in agendagrid.js.
     */
    static Map<String, Source> sources(JSONArray feeds) {
        Map<String, Source> out = new LinkedHashMap<>();
        if (feeds == null || feeds.length() < 2) return out;
        for (int i = 0; i < feeds.length(); i++) {
            JSONObject f = feeds.optJSONObject(i);
            if (f == null) continue;
            String id = f.optString("id");
            Object c = f.isNull("color") ? null : f.opt("color");
            int hex = pickedHex(c), n = pickedColor(c);
            String name = f.optString("name", "").trim();
            out.put(id, hex != 0 ? new Source(id, name, -1, i, hex) : new Source(id, name, n >= 0 ? n : i % SOURCE_COLORS, i));
        }
        return out;
    }

    /** De taken met een herinnering uit de widgetcache (open, niet verwijderd), voor de grijze tekst in het rooster. */
    static List<Task> tasks(JSONArray cache) {
        List<Task> out = new ArrayList<>();
        for (int i = 0; cache != null && i < cache.length(); i++) {
            JSONObject t = cache.optJSONObject(i);
            if (t == null || t.isNull("remind_at") || t.optString("remind_at").isEmpty()) continue;
            if (truthy(t.opt("done")) || (!t.isNull("deleted_at") && !t.optString("deleted_at").isEmpty())) continue;
            try {
                out.add(new Task(Instant.parse(t.getString("remind_at")).toEpochMilli(), t.optString("title")));
            } catch (Exception ignored) {
                // Geen geldige tijd: overslaan.
            }
        }
        return out;
    }

    private static boolean truthy(Object v) {
        if (v == null || v == JSONObject.NULL) return false;
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).doubleValue() != 0;
        return !v.toString().isEmpty();
    }

    /** count dagen vanaf vandaag. */
    static List<Day> days(long now, int count, ZoneId zone) {
        LocalDate first = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        List<Day> out = new ArrayList<>();
        for (int i = 0; i < count; i++) out.add(new Day(first.plusDays(i), zone));
        return out;
    }

    /** De afspraak (geen hele dag, niet vrij) die dit blok raakt, of null. */
    static Busy busyAt(long at, List<Busy> busy, long len) {
        if (busy == null) return null;
        for (Busy b : busy) if (!b.allDay && !b.free && b.start < at + len && b.end > at) return b;
        return null;
    }

    /** De 48 halve uren van een dag, op de wandklok (op een zomertijdwissel volgt de rij de klok zelf; een uur dat twee keer komt is het eerste). */
    static List<Slot> slots(Day day, List<Busy> busy, List<Task> tasks, long now, Set<Long> tips, ZoneId zone) {
        List<Slot> out = new ArrayList<>();
        for (int i = 0; i < SLOTS_PER_DAY; i++) {
            int h = i / 2, mi = (i % 2) * 30;
            long at = day.date.atTime(h, mi).atZone(zone).toInstant().toEpochMilli();
            String task = null;
            for (Task t : tasks) if (t.at >= at && t.at < at + BLOCK_MS) { task = t.title; break; }
            out.add(new Slot(at, h, mi, at <= now, busyAt(at, busy, BLOCK_MS), tips.contains(at), task));
        }
        return out;
    }

    /**
     * Waar een moment op een dag staat, in halve uren vanaf middernacht: op de wandklok, net als de rijen van slots. Dus
     * niet de verstreken tijd: op de dag dat de klok verzet wordt scheelt dat een uur (Q-109). Zoals rowOf in agendagrid.js.
     */
    static double rowOf(long at, Day day) {
        if (at <= day.start) return 0;
        if (at >= day.end) return SLOTS_PER_DAY;
        return wallClock(at, day.zone).toLocalTime().toNanoOfDay() / 1e6 / BLOCK_MS;
    }

    /**
     * De afspraken (geen hele dag; niet vrij, of uit een informatieve agenda, Q-61) op deze dag, afgekapt op de dag;
     * overlappende naast elkaar. Zoals dayEvents in agendagrid.js.
     */
    static List<Event> events(Day day, List<Busy> busy) {
        List<Busy> evs = new ArrayList<>();
        if (busy != null) for (Busy b : busy) if (!b.allDay && (!b.free || b.info) && b.start < day.end && b.end > day.start) evs.add(b);
        evs.sort((a, b) -> {
            int c = Double.compare(rowOf(a.start, day), rowOf(b.start, day));
            return c != 0 ? c : Double.compare(endRow(b, day), endRow(a, day));
        });
        List<Event> out = new ArrayList<>();
        List<Event> group = new ArrayList<>();
        List<Double> laneEnds = new ArrayList<>();
        double groupEnd = Double.NEGATIVE_INFINITY;
        for (Busy b : evs) {
            double s = rowOf(b.start, day), e = endRow(b, day);
            if (s >= groupEnd) {
                for (Event g : group) g.lanes = laneEnds.size();
                group.clear();
                laneEnds.clear();
                groupEnd = Double.NEGATIVE_INFINITY;
            }
            int lane = -1;
            for (int i = 0; i < laneEnds.size(); i++) if (laneEnds.get(i) <= s) { lane = i; break; }
            if (lane < 0) { lane = laneEnds.size(); laneEnds.add(e); } else laneEnds.set(lane, e);
            Event g = new Event(b, s, Math.max(e - s, 0.5), lane);
            group.add(g);
            out.add(g);
            groupEnd = Math.max(groupEnd, e);
        }
        for (Event g : group) g.lanes = laneEnds.size();
        return out;
    }

    /** Waar een afspraak eindigt. In het uur dat twee keer komt kan dat op de klok vóór het begin liggen: dan het begin. */
    private static double endRow(Busy b, Day day) {
        return Math.max(rowOf(b.end, day), rowOf(b.start, day));
    }

    /**
     * Titels van afspraken van een hele dag (en van "vrije" afspraken) op deze dag: als strookje boven de dag. Ter info
     * (Q-61) staat in de dag zelf, dus hier alleen als hij de hele dag duurt.
     */
    static List<String> allDayTitles(Day day, List<Busy> busy) {
        List<String> out = new ArrayList<>();
        for (Busy b : allDay(day, busy)) out.add(b.title);
        return out;
    }

    /** De afspraken achter die strookjes (voor de popup met de hele tekst, Q-68). */
    static List<Busy> allDay(Day day, List<Busy> busy) {
        List<Busy> out = new ArrayList<>();
        if (busy != null) for (Busy b : busy) if ((b.allDay || (b.free && !b.info)) && b.start < day.end && b.end > day.start) out.add(b);
        return out;
    }

    /**
     * De voorstellen van de planner (gele halve uren met een ster): het eerstvolgende vrije halfuur, het eerste op een
     * doordeweekse avond (vanaf 18:00) en het eerste in het weekend, tussen 08:00 en 22:00, binnen twee weken.
     */
    static Set<Long> tips(List<Busy> busy, long now, ZoneId zone) {
        Set<Long> out = new HashSet<>();
        if (busy == null) return out;
        List<Busy> timed = new ArrayList<>();
        for (Busy b : busy) if (!b.allDay && !b.free) timed.add(b);
        timed.sort((a, b) -> Long.compare(a.start, b.start));
        long first = (long) Math.ceil((now + LEAD_MS) / (double) BLOCK_MS) * BLOCK_MS;
        boolean soon = false, evening = false, weekend = false;
        int j = 0;
        for (long at = first; at < now + HORIZON_MS && out.size() < 3; at += BLOCK_MS) {
            ZonedDateTime p = Instant.ofEpochMilli(at).atZone(zone);
            int min = p.getHour() * 60 + p.getMinute();
            int wd = p.getDayOfWeek().getValue() - 1;
            if (min < DAY_START || min + 30 > DAY_END) continue;
            while (j < timed.size() && timed.get(j).end <= at) j++;
            boolean free = true;
            for (int k = j; k < timed.size() && timed.get(k).start < at + BLOCK_MS; k++) if (timed.get(k).end > at) { free = false; break; }
            if (!free) continue;
            if (!soon) { soon = true; out.add(at); }
            else if (!evening && min >= 18 * 60 && wd < 5) { evening = true; out.add(at); }
            else if (!weekend && wd >= 5) { weekend = true; out.add(at); }
        }
        return out;
    }

    /** Op welk uur de kiezer opent: een uur voor de keuze; zonder keuze een uur voor nu, maar niet vóór 06:00 (behalve 's nachts). */
    static int openHour(Long picked, long now, ZoneId zone) {
        if (picked != null) return Math.max(Instant.ofEpochMilli(picked).atZone(zone).getHour() - 1, 0);
        int h = Instant.ofEpochMilli(now).atZone(zone).getHour();
        return h < OPEN_HOUR ? h : Math.max(h - 1, OPEN_HOUR);
    }

    /**
     * Waar de kiezer opent (Q-59, zoals Q-54 op het web): op de keuze als die nog komt en in het rooster valt, anders
     * (voorbij, verder weg dan de dagen hier, of geen keuze) null: dan op nu.
     */
    static Long ahead(Long picked, long now, List<Day> days) {
        if (picked == null || picked <= now || days.isEmpty() || picked >= days.get(days.size() - 1).end) return null;
        return picked;
    }

    /** Het rooster zonder gekoppelde agenda (Q-59): alleen vrije halve uren en je taken, geen afspraken of voorstellen. */
    static Data none() {
        return new Data(null, Collections.emptyMap());
    }

    /** Zoveel dagen dat de keuze erin valt (per 14, hooguit 42). */
    static int countFor(Long picked, long now, ZoneId zone) {
        int count = PAGE_DAYS;
        while (picked != null && count < MAX_DAYS) {
            List<Day> d = days(now, count, zone);
            if (picked < d.get(d.size() - 1).end) break;
            count += PAGE_DAYS;
        }
        return count;
    }

    /** Het gekozen halfuur als wandklok in de zone (de herinnering van snel toevoegen). */
    static LocalDateTime wallClock(long at, ZoneId zone) {
        return Instant.ofEpochMilli(at).atZone(zone).toLocalDateTime();
    }
}
