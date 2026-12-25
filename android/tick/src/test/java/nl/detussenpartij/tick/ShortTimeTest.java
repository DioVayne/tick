package nl.detussenpartij.tick;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Locale;

public class ShortTimeTest {
    private static final ZoneId AMS = ZoneId.of("Europe/Amsterdam");
    private static final Locale NL = Locale.forLanguageTag("nl-NL");
    /** Donderdag 3 december 2026, 10:00. */
    private static final ZonedDateTime NU = ZonedDateTime.of(2026, 12, 3, 10, 0, 0, 0, AMS);

    private static String kort(ZonedDateTime at, Locale locale) {
        return ShortTime.format(at.toInstant(), NU, locale, "gisteren", "morgen");
    }

    @Test
    public void vandaagAlleenDeTijd() {
        assertEquals("17:30", kort(NU.withHour(17).withMinute(30), NL));
        assertEquals("09:05", kort(NU.withHour(9).withMinute(5), NL));
        // Net na middernacht is nog vandaag.
        assertEquals("00:00", kort(NU.withHour(0), NL));
    }

    @Test
    public void gisterenEnMorgenAlsWoord() {
        assertEquals("gisteren", kort(NU.minusDays(1).withHour(16), NL));
        assertEquals("gisteren", kort(NU.minusDays(1).withHour(23).withMinute(59), NL));
        assertEquals("morgen", kort(NU.plusDays(1).withHour(0), NL));
    }

    @Test
    public void binnenEenWeekDeDag() {
        assertEquals("za", kort(NU.plusDays(2), NL));
        assertEquals("wo", kort(NU.plusDays(6), NL));
        assertEquals("ma", kort(NU.minusDays(3), NL));
        assertEquals("Sat", kort(NU.plusDays(2), Locale.UK));
    }

    @Test
    public void verderDeDatumZonderPunt() {
        assertEquals("10 dec", kort(NU.plusDays(7), NL));
        assertEquals("20 nov", kort(NU.minusDays(13), NL));
        assertEquals("10 Dec", kort(NU.plusDays(7), Locale.UK));
    }

    @Test
    public void anderJaarMetJaartal() {
        assertEquals("15 jan 2027", kort(NU.withYear(2027).withMonth(1).withDayOfMonth(15), NL));
        assertEquals("1 dec 2025", kort(NU.withYear(2025).withDayOfMonth(1), NL));
    }

    @Test
    public void inDeTijdzoneVanDeTelefoon() {
        // 23:30 UTC op 3 december is 00:30 op 4 december in Amsterdam: morgen.
        ZonedDateTime utc = ZonedDateTime.of(2026, 12, 3, 23, 30, 0, 0, ZoneId.of("UTC"));
        assertEquals("morgen", kort(utc, NL));
    }

    @Test
    public void voluitVoorEenSchermlezer() {
        assertEquals("za 5 dec 17:30", ShortTime.full(NU.plusDays(2).withHour(17).withMinute(30).toInstant(), NU, NL));
    }
}
