package nl.detussenpartij.tick;

import nl.detussenpartij.tick.logic.Appointments;
import nl.detussenpartij.tick.logic.DayPart;
import nl.detussenpartij.tick.logic.TextCut;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Het tekst- en plaatsrekenwerk van het rooster van "Herinner me" (Q-68), los van Android zodat het te testen is:
 * welke tijdlabels er naast een afspraak passen, hoe een titel over regels loopt, de korte tijdregel van een afspraak
 * en welke afspraak of welk dagstrookje onder een vinger ligt. Maten in pixels; de View geeft ze mee.
 */
final class AgendaLayout {
    private AgendaLayout() {}

    /** Hoe breed een tekst is (in de View: TextPaint.measureText). */
    interface Measure {
        float width(String s);
    }

    static final String ELLIPSIS = "…";

    /** Een tekst zo inkorten (met …) dat hij in maxW past, nooit midden in een teken (een halve emoji). */
    static String ellipsize(String s, Measure m, float maxW) {
        if (m.width(s) <= maxW) return s;
        int end = s.length();
        while (end > 0 && m.width(s.substring(0, end).trim() + ELLIPSIS) > maxW) end = TextCut.end(s, end - 1);
        return end == 0 ? "" : s.substring(0, end).trim() + ELLIPSIS;
    }

    /**
     * Een titel over hoogstens maxLines regels van maxW breed: op woordgrenzen, een te lang woord wordt gebroken (nooit
     * midden in een teken), en de laatste regel krijgt … als er nog tekst overblijft.
     */
    static List<String> wrap(String text, Measure m, float maxW, int maxLines) {
        List<String> out = new ArrayList<>();
        String rest = text.trim().replaceAll("\\s+", " ");
        while (!rest.isEmpty() && out.size() < maxLines) {
            if (out.size() == maxLines - 1) {
                out.add(ellipsize(rest, m, maxW));
                break;
            }
            int cut = fit(rest, m, maxW);
            out.add(rest.substring(0, cut).trim());
            rest = rest.substring(cut).trim();
        }
        return out;
    }

    /** Hoeveel tekens van s op één regel passen: tot de laatste spatie die past, anders zoveel tekens als er passen. */
    private static int fit(String s, Measure m, float maxW) {
        if (m.width(s) <= maxW) return s.length();
        int chars = TextCut.next(s, 0);
        while (chars < s.length()) {
            int next = TextCut.next(s, chars);
            if (m.width(s.substring(0, next)) > maxW) break;
            chars = next;
        }
        int space = s.lastIndexOf(' ', chars);
        return space > 0 ? space : chars;
    }

    /** Hoeveel titelregels een afspraakblok krijgt en of de tijdregel eronder past. */
    static final class Block {
        final int titleLines;
        final boolean time;

        Block(int titleLines, boolean time) {
            this.titleLines = titleLines;
            this.time = time;
        }
    }

    /**
     * Een blok van height hoog (min de marge boven, pad): eerst de tijdregel als die met minstens één titelregel ruim past,
     * dan zoveel titelregels als er in de rest passen (altijd minstens één). Een halfuur heeft dus alleen de titel.
     */
    static Block block(float height, float pad, float titleLine, float timeLine) {
        float avail = height - pad;
        if (avail > titleLine + timeLine) return new Block((int) Math.floor((avail - timeLine) / titleLine), true);
        return new Block(Math.max(1, (int) Math.floor(avail / titleLine)), false);
    }

    /** De korte tijdregel van een afspraak: hele uren zonder ":00" en zonder voorloopnul ("18–19", "9:30–10"). */
    static String span(LocalDateTime start, LocalDateTime end) {
        return hm(start) + "–" + hm(end);
    }

    /** De woorden voor een afspraak die langer duurt dan de dag: "vanaf 14:00", "tot 11:00", "Hele dag". */
    interface Words {
        String from(String time);

        String until(String time);

        String allDay();
    }

    /**
     * De korte tijdregel van een afspraak op één dag van het rooster. Een afspraak van meer dagen zegt per dag wat er op
     * die dag klopt: "vanaf 14:00" op de eerste, "Hele dag" ertussen, "tot 11:00" op de laatste.
     */
    static String span(AgendaGrid.Busy b, AgendaGrid.Day day, ZoneId zone, Words words) {
        LocalDateTime start = AgendaGrid.wallClock(b.start, zone), end = AgendaGrid.wallClock(b.end, zone);
        DayPart part = Appointments.part(b.start, b.end, day.start, day.end);
        if (part == DayPart.ALL_DAY) return words.allDay();
        if (part == DayPart.FROM) return words.from(clock(start));
        if (part == DayPart.UNTIL) return words.until(clock(end));
        return span(start, end);
    }

    private static String clock(LocalDateTime t) {
        return String.format(Locale.ROOT, "%02d:%02d", t.getHour(), t.getMinute());
    }

    private static String hm(LocalDateTime t) {
        return t.getMinute() == 0 ? String.valueOf(t.getHour()) : t.getHour() + ":" + (t.getMinute() < 10 ? "0" : "") + t.getMinute();
    }

    /** Zo breed is een afspraak ter info (Q-61) hooguit, als deel van de kolom: de tijd in de vrije vakjes blijft leesbaar. */
    static final float INFO_W = 0.34f;

    /**
     * De linkerrand en breedte van een afspraak in zijn kolom (kolombreedte cw, marge pad links en rechts). Ter info
     * (Q-61) smal aan de linkerkant van zijn baan, zoals .apick-ev.info in style.css.
     */
    static float laneW(AgendaGrid.Event ev, float cw, float pad) {
        float w = (cw - 2 * pad) / ev.lanes;
        return ev.busy.info ? Math.min(w, cw * INFO_W) : w;
    }

    /** Of er in dit halfuur een afspraak ter info staat (dan komt de tijd van het vrije vakje rechts). */
    static boolean infoIn(List<AgendaGrid.Event> evs, int slot) {
        for (AgendaGrid.Event ev : evs) if (ev.busy.info && covers(ev, slot)) return true;
        return false;
    }

    static float laneX(AgendaGrid.Event ev, float cw, float pad) {
        return pad + ev.lane * (cw - 2 * pad) / ev.lanes;
    }

    /** Of een afspraak (een deel van) halfuur slot bedekt. */
    static boolean covers(AgendaGrid.Event ev, int slot) {
        return ev.top < slot + 1 && ev.top + ev.len > slot;
    }

    /**
     * Hoeveel ruimte er rechts in de kolom vrij is in dit halfuur: van de rechterrand van de afspraak die het meest naar
     * rechts staat tot de rand van de kolom. Zonder afspraak de hele kolom.
     */
    static float freeRight(List<AgendaGrid.Event> evs, int slot, float cw, float pad) {
        float right = 0;
        for (AgendaGrid.Event ev : evs) {
            if (covers(ev, slot)) right = Math.max(right, laneX(ev, cw, pad) + laneW(ev, cw, pad));
        }
        return cw - right;
    }

    /**
     * Of de tijd van een halfuur getekend mag worden: nooit óver een afspraak (Q-68), alleen in een vrij stuk rechts
     * ernaast dat breed genoeg is voor het label (labelW plus de marges).
     */
    static boolean showSlotLabel(List<AgendaGrid.Event> evs, int slot, float cw, float pad, float labelW) {
        return freeRight(evs, slot, cw, pad) >= labelW + 2 * pad;
    }

    /** De afspraak onder een vinger op (x, y) in de kolom (x vanaf de linkerrand, y in halve uren), of null. */
    static AgendaGrid.Event eventAt(List<AgendaGrid.Event> evs, float x, double y, float cw, float pad) {
        AgendaGrid.Event hit = null;
        for (AgendaGrid.Event ev : evs) {
            float l = laneX(ev, cw, pad);
            if (x >= l && x < l + laneW(ev, cw, pad) && y >= ev.top && y < ev.top + ev.len) hit = ev;
        }
        return hit;
    }

    /** Welk dagstrookje (hele-dag-afspraak) op hoogte y in de kop ligt, of -1. */
    static int stripAt(float y, float headBase, float stripH, int strips) {
        if (y < headBase) return -1;
        int k = (int) Math.floor((y - headBase) / stripH);
        return k < Math.min(strips, 2) ? k : -1;
    }

    /**
     * Wanneer een afspraak is, voor de popup: "di 15 dec · 18:00–19:00", over middernacht "15 dec 22:00 – 16 dec 01:00",
     * een hele dag "di 15 dec · Hele dag" (meer dagen: "15 dec – 17 dec · Hele dag"; het einde telt niet mee).
     */
    static String when(AgendaGrid.Busy b, ZoneId zone, Locale loc, String allDayWord) {
        DateTimeFormatter day = DateTimeFormatter.ofPattern("EEE d MMM", loc);
        DateTimeFormatter date = DateTimeFormatter.ofPattern("d MMM", loc);
        DateTimeFormatter hm = DateTimeFormatter.ofPattern("HH:mm", loc);
        LocalDateTime s = AgendaGrid.wallClock(b.start, zone);
        if (b.allDay) {
            LocalDateTime e = AgendaGrid.wallClock(Math.max(b.end - 1, b.start), zone);
            String d = s.toLocalDate().equals(e.toLocalDate()) ? day.format(s) : date.format(s) + " – " + date.format(e);
            return d + " · " + allDayWord;
        }
        LocalDateTime e = AgendaGrid.wallClock(b.end, zone);
        boolean sameDay = s.toLocalDate().equals(e.toLocalDate()) || (e.toLocalTime().equals(java.time.LocalTime.MIDNIGHT) && e.toLocalDate().equals(s.toLocalDate().plusDays(1)));
        if (sameDay) return day.format(s) + " · " + hm.format(s) + "–" + hm.format(e);
        return date.format(s) + " " + hm.format(s) + " – " + date.format(e) + " " + hm.format(e);
    }
}
