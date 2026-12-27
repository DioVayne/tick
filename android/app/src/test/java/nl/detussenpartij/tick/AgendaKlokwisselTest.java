package nl.detussenpartij.tick;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Q-109: op de dag dat de klok verzet wordt staan afspraken, de nu-lijn en de halve uren op dezelfde wandklok.
 * Dezelfde gevallen als test/agenda-klokwissel.test.ts (de web-app, Q-106).
 */
public class AgendaKlokwisselTest {
    private static final ZoneId AMS = ZoneId.of("Europe/Amsterdam");
    /** 02:00 wordt 03:00. */
    private static final AgendaGrid.Day SPRING = new AgendaGrid.Day(LocalDate.of(2027, 3, 28), AMS);
    /** 03:00 wordt 02:00. */
    private static final AgendaGrid.Day AUTUMN = new AgendaGrid.Day(LocalDate.of(2027, 10, 31), AMS);

    private static long ms(String iso) {
        return Instant.parse(iso).toEpochMilli();
    }

    private static AgendaGrid.Busy ev(String title, String start, String end) {
        return new AgendaGrid.Busy("f1", title, ms(start), ms(end), false, false);
    }

    private static void assertPlace(AgendaGrid.Day day, String start, String end, double top, double len) {
        AgendaGrid.Event e = AgendaGrid.events(day, Collections.singletonList(ev("Tandarts", start, end))).get(0);
        assertEquals("top van " + start, top, e.top, 0);
        assertEquals("lengte van " + start, len, e.len, 0);
    }

    private static List<AgendaGrid.Slot> slots(AgendaGrid.Day day, AgendaGrid.Busy... busy) {
        return AgendaGrid.slots(day, Arrays.asList(busy), Collections.emptyList(), 0, Collections.emptySet(), AMS);
    }

    private static void assertBusySlots(AgendaGrid.Day day, AgendaGrid.Busy b, Integer... want) {
        List<Integer> got = new ArrayList<>();
        List<AgendaGrid.Slot> all = slots(day, b);
        for (int i = 0; i < all.size(); i++) if (all.get(i).busy != null) got.add(i);
        assertEquals(Arrays.asList(want), got);
    }

    @Test
    public void appointmentAfterTheChangeStandsAtItsClockTime() {
        assertPlace(SPRING, "2027-03-28T12:00:00Z", "2027-03-28T13:00:00Z", 28, 2); // 14:00-15:00
        assertBusySlots(SPRING, ev("Tandarts", "2027-03-28T12:00:00Z", "2027-03-28T13:00:00Z"), 28, 29);
        assertPlace(AUTUMN, "2027-10-31T13:00:00Z", "2027-10-31T14:00:00Z", 28, 2);
        assertBusySlots(AUTUMN, ev("Tandarts", "2027-10-31T13:00:00Z", "2027-10-31T14:00:00Z"), 28, 29);
    }

    @Test
    public void beforeTheChangeAndUntilMidnight() {
        assertPlace(SPRING, "2027-03-28T00:00:00Z", "2027-03-28T00:30:00Z", 2, 1);
        assertPlace(SPRING, "2027-03-28T21:00:00Z", "2027-03-28T23:00:00Z", 46, 2);
        assertPlace(AUTUMN, "2027-10-31T22:00:00Z", "2027-11-01T00:00:00Z", 46, 2);
    }

    @Test
    public void appointmentAcrossTheChangeRunsFromClockTimeToClockTime() {
        assertPlace(SPRING, "2027-03-28T00:30:00Z", "2027-03-28T01:30:00Z", 3, 4); // 01:30-03:30, één uur
        assertPlace(AUTUMN, "2027-10-30T23:30:00Z", "2027-10-31T02:30:00Z", 3, 4); // 01:30-03:30, drie uur
        assertPlace(AUTUMN, "2027-10-30T20:00:00Z", "2027-10-31T05:00:00Z", 0, 12); // nachtdienst tot 06:00
    }

    @Test
    public void nowLineStandsAtTheClockTime() {
        assertEquals(28.5, AgendaGrid.rowOf(ms("2027-03-28T12:15:00Z"), SPRING), 0); // 14:15
        assertEquals(28.5, AgendaGrid.rowOf(ms("2027-10-31T13:15:00Z"), AUTUMN), 0);
    }

    @Test
    public void appointmentsInTheHourThatComesTwiceStandSideBySide() {
        List<AgendaGrid.Event> evs = AgendaGrid.events(AUTUMN, Arrays.asList(
                ev("Tweede", "2027-10-31T01:00:00Z", "2027-10-31T01:30:00Z"),
                ev("Eerste", "2027-10-31T00:00:00Z", "2027-10-31T00:30:00Z")));
        assertEquals(2, evs.size());
        for (AgendaGrid.Event e : evs) {
            assertEquals(e.busy.title, 4, e.top, 0); // allebei 02:00
            assertEquals(e.busy.title, 1, e.len, 0);
            assertEquals(e.busy.title, 2, e.lanes);
        }
        assertEquals(1, evs.get(0).lane + evs.get(1).lane);
    }

    @Test
    public void endBeforeStartOnTheClockGetsTheSmallestBlock() {
        assertPlace(AUTUMN, "2027-10-31T00:45:00Z", "2027-10-31T01:15:00Z", 5.5, 0.5); // 02:45 tot de tweede 02:15
    }

    @Test
    public void tappedTimeIsTheTimeOfThatRow() {
        for (AgendaGrid.Day day : Arrays.asList(SPRING, AUTUMN)) {
            List<AgendaGrid.Slot> all = slots(day);
            for (int i = 0; i < all.size(); i++) {
                long at = all.get(i).at;
                // 02:00 en 02:30 bestaan in maart niet: dan een uur later.
                int row = day == SPRING && (i == 4 || i == 5) ? i + 2 : i;
                LocalDateTime wall = AgendaGrid.wallClock(at, AMS);
                assertEquals(day.date.atTime(row / 2, row % 2 * 30), wall);
                // Zo gaat de keuze terug naar een moment (AgendaPicker, QuickAddActivity).
                assertEquals(at, wall.atZone(AMS).toInstant().toEpochMilli());
                assertEquals("rij van " + wall, row, AgendaGrid.rowOf(at, day), 0);
            }
        }
        assertEquals(ms("2027-10-31T00:30:00Z"), slots(AUTUMN).get(5).at); // de eerste 02:30
    }
}
