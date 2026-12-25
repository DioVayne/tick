package nl.detussenpartij.tick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Q-68: het rooster van "Herinner me" op Android tekende de tijden van halve uren óver een afspraak, kapte de titel af
 * na één regel en liet de hele tekst nergens zien. Maten hier zoals in de View met dp = 1; een teken is 1 breed.
 */
public class AgendaLayoutTest {
    private static final ZoneId AMS = ZoneId.of("Europe/Amsterdam");
    private static final AgendaLayout.Measure CHARS = String::length;
    private static final float CW = 106, PAD = 3, LABEL = 5; // telefoonkolom; "18:00" is 5 breed

    private static long at(int d, int h, int mi) {
        return LocalDateTime.of(2026, 12, d, h, mi).atZone(AMS).toInstant().toEpochMilli();
    }

    private static AgendaGrid.Busy busy(String title, long start, long end) {
        return new AgendaGrid.Busy("f1", title, start, end, false, false);
    }

    private static AgendaGrid.Day day() {
        return AgendaGrid.days(at(15, 10, 10), 1, AMS).get(0);
    }

    @Test
    public void noSlotLabelOverAFullWidthAppointment() {
        // Dio's schermafbeelding: 18:00–19:00 over de hele kolom; 18:00 (slot 36) en 18:30 (37) kregen hun tijd erover.
        List<AgendaGrid.Event> evs = AgendaGrid.events(day(), Collections.singletonList(busy("Eten met Sam", at(15, 18, 0), at(15, 19, 0))));
        assertFalse(AgendaLayout.showSlotLabel(evs, 36, CW, PAD, LABEL));
        assertFalse(AgendaLayout.showSlotLabel(evs, 37, CW, PAD, LABEL));
        // Het halfuur erna (19:00) is vrij; daar staat de afspraak niet meer.
        assertTrue(AgendaLayout.showSlotLabel(evs, 38, CW, PAD, LABEL));
    }

    @Test
    public void slotLabelBesideANarrowAppointmentWhenTheRightLaneIsFree() {
        // Twee afspraken naast elkaar 18:00–18:30, de linker loopt door tot 19:00: om 18:30 is de rechterhelft vrij.
        List<AgendaGrid.Event> evs = AgendaGrid.events(day(), Arrays.asList(
                busy("Lang", at(15, 18, 0), at(15, 19, 0)),
                busy("Kort", at(15, 18, 0), at(15, 18, 30))));
        assertEquals(2, evs.get(0).lanes);
        assertFalse("beide banen bezet", AgendaLayout.showSlotLabel(evs, 36, CW, PAD, LABEL));
        assertTrue("rechterhelft vrij", AgendaLayout.showSlotLabel(evs, 37, CW, PAD, LABEL));
        assertEquals(53f, AgendaLayout.freeRight(evs, 37, CW, PAD), 0.01f); // baan 0 van 2: 3 + 50
        // Een label dat breder is dan het vrije stuk komt er niet.
        assertFalse(AgendaLayout.showSlotLabel(evs, 37, CW, PAD, 60));
    }

    @Test
    public void titleWrapsOnWordsAndEllipsizesTheLastLine() {
        assertEquals(Arrays.asList("eten en", "praten met", "Sam en Alex"),
                AgendaLayout.wrap("eten en praten met Sam en Alex", CHARS, 11, 3));
        assertEquals(Arrays.asList("eten en", "praten met…"),
                AgendaLayout.wrap("eten en praten met Sam en Alex", CHARS, 11, 2));
        assertEquals(Collections.singletonList("kort"), AgendaLayout.wrap("kort", CHARS, 11, 3));
        // Een woord dat te lang is wordt gebroken.
        assertEquals(Arrays.asList("abcdef", "ghij"), AgendaLayout.wrap("abcdefghij", CHARS, 6, 2));
        assertEquals(Collections.singletonList("abcde…"), AgendaLayout.wrap("abcdefghij", CHARS, 6, 1));
    }

    @Test
    public void blockGetsTwoTitleLinesWhenItIsHighEnough() {
        float title = AgendaPickView.EV_TITLE_LINE, time = AgendaPickView.EV_TIME_LINE, pad = AgendaPickView.EV_PAD;
        // Een halfuur (30 hoog, 28 binnen de randen): één titelregel, geen tijd.
        AgendaLayout.Block half = AgendaLayout.block(28, pad, title, time);
        assertEquals(1, half.titleLines);
        assertFalse(half.time);
        // Drie kwartier: twee titelregels en de tijd.
        AgendaLayout.Block threeQ = AgendaLayout.block(43, pad, title, time);
        assertEquals(2, threeQ.titleLines);
        assertTrue(threeQ.time);
        // Een uur (zoals 18:00–19:00): drie titelregels en de tijd.
        AgendaLayout.Block hour = AgendaLayout.block(58, pad, title, time);
        assertEquals(3, hour.titleLines);
        assertTrue(hour.time);
        // Heel kort: toch één regel.
        assertEquals(1, AgendaLayout.block(10, pad, title, time).titleLines);
    }

    @Test
    public void shortTimeLine() {
        assertEquals("18–19", AgendaLayout.span(LocalDateTime.of(2026, 12, 15, 18, 0), LocalDateTime.of(2026, 12, 15, 19, 0)));
        assertEquals("9:30–10:05", AgendaLayout.span(LocalDateTime.of(2026, 12, 15, 9, 30), LocalDateTime.of(2026, 12, 15, 10, 5)));
    }

    @Test
    public void ellipsizeKeepsWhatFits() {
        assertEquals("Wijk ochtend", AgendaLayout.ellipsize("Wijk ochtend", CHARS, 20));
        assertEquals("14.30 vp…", AgendaLayout.ellipsize("14.30 vp overleg", CHARS, 9));
    }

    @Test
    public void severalDaysSayWhatIsTrueOnEachDay() {
        AgendaLayout.Words words = new AgendaLayout.Words() {
            @Override public String from(String time) {
                return "vanaf " + time;
            }

            @Override public String until(String time) {
                return "tot " + time;
            }

            @Override public String allDay() {
                return "Hele dag";
            }
        };
        List<AgendaGrid.Day> days = AgendaGrid.days(at(15, 10, 10), 3, AMS);
        AgendaGrid.Busy congress = busy("Congres", at(15, 14, 0), at(17, 11, 30));
        assertEquals("vanaf 14:00", AgendaLayout.span(congress, days.get(0), AMS, words));
        assertEquals("Hele dag", AgendaLayout.span(congress, days.get(1), AMS, words));
        assertEquals("tot 11:30", AgendaLayout.span(congress, days.get(2), AMS, words));
        assertEquals("18–19", AgendaLayout.span(busy("Eten", at(15, 18, 0), at(15, 19, 0)), days.get(0), AMS, words));
        assertEquals("22–0", AgendaLayout.span(busy("Laat", at(15, 22, 0), at(16, 0, 0)), days.get(0), AMS, words));
    }

    @Test
    public void neverCutsACharacterInHalf() {
        String house = "\uD83C\uDFE0", family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67";
        assertEquals("ab…", AgendaLayout.ellipsize("ab" + house + "cdef", CHARS, 4));
        assertEquals("ab" + house + "…", AgendaLayout.ellipsize("ab" + house + "cdef", CHARS, 5));
        assertEquals("ab…", AgendaLayout.ellipsize("ab" + family + "cdef", CHARS, 9));
        // Ook een woord dat over de regels wordt gebroken.
        assertEquals(Arrays.asList("abc", house + "d"), AgendaLayout.wrap("abc" + house + "d", CHARS, 4, 2));
        assertEquals("te smal voor een teken: toch heel", Arrays.asList(family, "x"), AgendaLayout.wrap(family + "x", CHARS, 3, 2));
    }

    @Test
    public void eventUnderTheFinger() {
        List<AgendaGrid.Event> evs = AgendaGrid.events(day(), Arrays.asList(
                busy("Links", at(15, 18, 0), at(15, 19, 0)),
                busy("Rechts", at(15, 18, 0), at(15, 18, 30))));
        assertSame(evs.get(0), AgendaLayout.eventAt(evs, 10, 36.5, CW, PAD));
        assertSame(evs.get(1), AgendaLayout.eventAt(evs, 90, 36.5, CW, PAD));
        assertNull("rechts om 18:30 is vrij", AgendaLayout.eventAt(evs, 90, 37.5, CW, PAD));
        assertNull(AgendaLayout.eventAt(evs, 10, 38.2, CW, PAD));
    }

    @Test
    public void infoEventIsNarrowAndLeftInItsLane() {
        // Q-61/Q-72: ter info hooguit 34 % van de kolom, links in zijn baan; de tijd van het vrije vakje gaat rechts.
        AgendaGrid.Busy info = new AgendaGrid.Busy("f1", "Ter info", at(15, 18, 0), at(15, 19, 0), false, true, true);
        List<AgendaGrid.Event> evs = AgendaGrid.events(day(), Collections.singletonList(info));
        assertEquals(1, evs.size());
        assertEquals(CW * AgendaLayout.INFO_W, AgendaLayout.laneW(evs.get(0), CW, PAD), 0.01f);
        assertEquals(PAD, AgendaLayout.laneX(evs.get(0), CW, PAD), 0.01f);
        assertTrue(AgendaLayout.infoIn(evs, 36));
        assertFalse(AgendaLayout.infoIn(evs, 38));
        assertSame(evs.get(0), AgendaLayout.eventAt(evs, 10, 36.5, CW, PAD));
        assertNull("rechts van de smalle afspraak is niets", AgendaLayout.eventAt(evs, 80, 36.5, CW, PAD));
        // Naast een gewone afspraak: baan 1 begint halverwege, ook al is de info-afspraak smaller.
        List<AgendaGrid.Event> two = AgendaGrid.events(day(), Arrays.asList(busy("Overleg", at(15, 18, 0), at(15, 19, 0)), info));
        AgendaGrid.Event i2 = two.get(0).busy.info ? two.get(0) : two.get(1);
        assertEquals(PAD + (CW - 2 * PAD) / 2, AgendaLayout.laneX(i2, CW, PAD), 0.01f);
        assertFalse("een gewone afspraak is geen info", AgendaLayout.infoIn(AgendaGrid.events(day(), Collections.singletonList(busy("x", at(15, 18, 0), at(15, 19, 0)))), 36));
    }

    @Test
    public void allDayStripUnderTheFinger() {
        assertEquals(-1, AgendaLayout.stripAt(40, 50, 16, 2));
        assertEquals(0, AgendaLayout.stripAt(55, 50, 16, 2));
        assertEquals(1, AgendaLayout.stripAt(70, 50, 16, 3));
        assertEquals(-1, AgendaLayout.stripAt(70, 50, 16, 1));
    }

    @Test
    public void whenForThePopup() {
        Locale nl = new Locale("nl", "NL");
        assertEquals("di 15 dec · 18:00–19:00", AgendaLayout.when(busy("x", at(15, 18, 0), at(15, 19, 0)), AMS, nl, "Hele dag"));
        assertEquals("15 dec 22:00 – 16 dec 01:00", AgendaLayout.when(busy("x", at(15, 22, 0), at(16, 1, 0)), AMS, nl, "Hele dag"));
        AgendaGrid.Busy one = new AgendaGrid.Busy("f1", "Wijk ochtend", at(15, 0, 0), at(16, 0, 0), true, false);
        assertEquals("di 15 dec · Hele dag", AgendaLayout.when(one, AMS, nl, "Hele dag"));
        AgendaGrid.Busy three = new AgendaGrid.Busy("f1", "Weg", at(15, 0, 0), at(18, 0, 0), true, false);
        assertEquals("15 dec – 17 dec · Hele dag", AgendaLayout.when(three, AMS, nl, "Hele dag"));
    }

    @Test
    public void viewUsesTheLayoutRules() throws Exception {
        java.nio.file.Path p = java.nio.file.Paths.get("src/main/java/nl/detussenpartij/tick/AgendaPickView.java");
        if (!java.nio.file.Files.exists(p)) p = java.nio.file.Paths.get("app").resolve(p);
        String src = new String(java.nio.file.Files.readAllBytes(p), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue("tijden onder een afspraak gaan door showSlotLabel", src.contains("AgendaLayout.showSlotLabel("));
        assertTrue("titel loopt over regels", src.contains("AgendaLayout.wrap("));
        assertTrue("lang drukken toont de hele tekst", src.contains("onLongPress"));
    }
}
