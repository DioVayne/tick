package nl.detussenpartij.tick;

/**
 * Wat bij de overstap van de oude app (android/app) naar deze app precies gelijk moet blijven, omdat Android of de
 * telefoon het onthoudt. De klassen in deze map zijn uit de oude app gekopieerd met dezelfde pakket- en klassenaam;
 * bij de overstap krijgt deze app het pakket van de oude en vindt hij alles hieronder terug. Verander hier dus niets
 * aan zonder een overgang te schrijven. LegacyInvariantsTest houdt de belangrijkste vast.
 *
 * <p><b>Klassen die het systeem bij naam kent</b> (AndroidManifest.xml; een PendingIntent wijst naar de klasse):
 * <ul>
 * <li>{@code .GeofenceReceiver}: alle geofences, PendingIntent met request-code 4 (FLAG_UPDATE_CURRENT | FLAG_MUTABLE).
 * <li>{@code .ActivityReceiver}: rijden en fietsen (Activity Transition API), request-code 5 (mutable).
 * <li>{@code .CondAllAlarm}: de wekker van "Pas als alles klopt", request-code 7 (immutable).
 * <li>{@code .ActionReceiver}: de knoppen van een melding; acties {@code <applicationId>.DONE}, {@code .UNDO} en
 *     {@code .DISMISSED}; extra's {@code id}, {@code key}, {@code fromNotification}, {@code tickedAt}.
 * <li>{@code .PlaceCheck$Receiver}: de proefmelding, request-code en meldings-id 0x71C4.
 * <li>{@code .BootReceiver} (exported): BOOT_COMPLETED en MY_PACKAGE_REPLACED. Na de update naar deze app zet hij de
 *     geofences opnieuw, zonder dat de app geopend hoeft te worden.
 * </ul>
 *
 * <p><b>Meldingen</b>: kanaal {@code locatie} (Notify.CHANNEL; de gebruiker kan het kanaal zelf ingesteld hebben);
 * meldings-id {@code taakId.hashCode()}; request-code van "weggeveegd" {@code code ^ 0x5EED}; de data-URI
 * {@code tick://taak/<id>} houdt alleen de PendingIntents per taak uit elkaar (er hoort geen intent-filter bij);
 * extra {@code tick_key} in de melding (GeoPlan.key van de plek).
 *
 * <p><b>Geofences</b>: request-id {@code <taak>#<key>} of, voor een extra plek, {@code <taak>#<key>/<n>}, met de
 * onderweg-straal erachter als {@code @car:750.0} of {@code @bike:300.0} (GeoPlan.requestId, taskId, fenceKey, placeIndex,
 * roadMode, roadRadius). GeoPlan.key is {@code lat|lng|radius|trigger}, of bij meer plekken {@code m} plus een hash.
 * Een geofence van de oude app die na de overstap nog afgaat, moet hiermee te lezen zijn.
 *
 * <p><b>Wat de telefoon bewaart</b>, SharedPreferences-bestand {@code tick} (Prefs):
 * <ul>
 * <li>{@code locFired}, {@code locSynced}, {@code locRearm}, {@code condInitial}: welke meldingen getoond, doorgegeven
 *     en weggeveegd zijn (taak-id naar key of tijdstip).
 * <li>{@code geoSig}, {@code geoIds}, {@code geoFullAt}: wat er bij Android aangemeld staat en wanneer voor het laatst alles.
 * <li>{@code geoLog}: het logboek; {@code netOutside}: de stand van het vangnet.
 * <li>{@code roadMode}, {@code roadModeAt}, {@code roadRadii}: de stand onderweg.
 * <li>{@code deviceStatus}, {@code deviceStatusAt}: wat het laatst aan de server gemeld is.
 * <li>{@code arrivals} (metingen) en {@code roadOn} (de schakelaar van onderweg): horen bij het toestel en blijven
 *     staan als het account vergeten wordt; al het andere hierboven gaat dan weg (Prefs.wipeAccountData).
 * <li>{@code base}, {@code token}, {@code userId}: de login, van :core (PrefsAccountStore); Prefs leest alleen token.
 * </ul>
 * Bestand {@code tick_placecheck}: {@code requested}, {@code fired}, {@code shown}, {@code locked} (de proefmelding).
 *
 * <p><b>Wat anders is dan in de oude app</b> (en dus bij de overstap niet meegaat):
 * <ul>
 * <li>De taken stonden als tekst in {@code tick}/{@code cache}, de wachtrij in {@code outbox} en {@code pending}; hier
 *     staan ze in de database van :core. Na de overstap haalt de eerste sync ze op; tot dan staan de geofences van de
 *     oude app er nog (Android bewaart ze per pakket) en na die sync zet LocationSync ze opnieuw.
 * <li>Het bestand {@code tick_features} (testfeatures van de server) wordt niet meer gelezen: dat doet het register
 *     van functies. De schakelaar van de gebruiker staat in {@code tick_features_user} (sleutel {@code places}).
 * <li>De jobs van de oude app hadden id 1 tot en met 4; :core gebruikt 101 en 102. Bij de overstap de oude opzeggen.
 * </ul>
 */
final class LegacyInvariants {
    /** De naam van het SharedPreferences-bestand van Prefs (en van de login in :core). */
    static final String PREFS = "tick";
    /** Sleutels in dat bestand die bij het toestel horen en blijven als het account vergeten wordt. */
    static final String[] KEPT = {"arrivals", "roadOn"};
    /** Sleutels in dat bestand die bij het account horen en dan weggaan. */
    static final String[] WIPED = {
        "locFired", "locSynced", "locRearm", "geoSig", "geoIds", "condInitial", "roadMode", "roadModeAt", "roadRadii",
        "geoLog", "netOutside", "geoFullAt", "deviceStatus", "deviceStatusAt",
    };
    /** Request-codes van de PendingIntents: geofences, rijden en fietsen, de wekker van condall, de proefmelding. */
    static final int GEOFENCES = 4, ACTIVITY = 5, CONDALL = 7, PLACECHECK = 0x71C4;

    private LegacyInvariants() {}
}
