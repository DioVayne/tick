package nl.detussenpartij.tick;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

/**
 * De tijd van een herinnering zo kort mogelijk, voor rechts op de titelregel van de widget. Vandaag alleen de tijd
 * ("17:30"), gisteren en morgen als woord, binnen een week de dag ("za"), verder de datum ("12 dec", in een ander jaar
 * met het jaar). Op een andere dag dan vandaag geen tijd: die staat in de taak zelf. Zonder Android, zodat het testbaar
 * is; taal en tijdzone komen bij elke aanroep mee (niet één keer bij het starten), zodat een andere taal of zone meteen
 * telt.
 */
final class ShortTime {
    private ShortTime() {}

    /**
     * @param at        de herinnering
     * @param now       nu, in de tijdzone van de telefoon
     * @param locale    de taal voor dag- en maandnamen
     * @param yesterday het woord voor gisteren
     * @param tomorrow  het woord voor morgen
     */
    static String format(Instant at, ZonedDateTime now, Locale locale, String yesterday, String tomorrow) {
        ZonedDateTime when = at.atZone(now.getZone());
        LocalDate day = when.toLocalDate();
        long days = ChronoUnit.DAYS.between(now.toLocalDate(), day);
        if (days == 0) return DateTimeFormatter.ofPattern("HH:mm", locale).format(when);
        if (days == -1) return yesterday;
        if (days == 1) return tomorrow;
        if (Math.abs(days) < 7) return stripDot(DateTimeFormatter.ofPattern("EEE", locale).format(when));
        String pattern = day.getYear() == now.getYear() ? "d MMM" : "d MMM yyyy";
        return stripDot(DateTimeFormatter.ofPattern(pattern, locale).format(when));
    }

    /** De volledige datum en tijd, voor een schermlezer ("za 5 dec 17:30"). */
    static String full(Instant at, ZonedDateTime now, Locale locale) {
        return stripDot(DateTimeFormatter.ofPattern("EEE d MMM HH:mm", locale).format(at.atZone(now.getZone())));
    }

    /** Sommige talen korten af met een punt ("dec.", "za."); in een kleine ruimte zonder. */
    static String stripDot(String s) {
        return s.replace(".", "");
    }
}
