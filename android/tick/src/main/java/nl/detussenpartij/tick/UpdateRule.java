package nl.detussenpartij.tick;

/**
 * De veiligheidsregel van de updatecheck: de app mag alleen een bestand aanbieden dat DEZE app bijwerkt. De bestanden
 * op GitHub Releases (Tick.apk) zijn gebouwd voor het pakket hieronder. Een app met een ander applicationId (een eigen
 * build, de Google Play-app, en Tick Next zolang zijn id op ".next" eindigt) zou er een andere app mee installeren in
 * plaats van zichzelf bij te werken: die kijkt dus niet, meldt niets en biedt niets aan. Pure Java, zonder Android,
 * voor een gewone JUnit-test.
 *
 * Bij de overstap krijgt de nieuwe app het applicationId van de oude; vanaf dat moment werkt de check vanzelf. Wat de
 * overstap daarvoor moet regelen staat in ARCHITECTURE.md ("Phone calendars, voice add, the update check and Tick on this phone").
 */
final class UpdateRule {
    /** Het applicationId waarvoor de bestanden op GitHub Releases gebouwd zijn. */
    static final String RELEASE_APP = "nl.detussenpartij.tick";

    private UpdateRule() {}

    /** Mag deze app (playStore: de Google Play-build; applicationId: zijn pakket) een update van GitHub aanbieden? */
    static boolean offers(boolean playStore, String applicationId) {
        return !playStore && RELEASE_APP.equals(applicationId);
    }
}
