package nl.detussenpartij.tick;

import android.content.Context;

import nl.detussenpartij.tick.core.feature.PrefsUserSwitches;

/**
 * Staat een functie aan? In de oude app vroeg deze klasse dat aan de server (testfeatures, bestand tick_features); in
 * de nieuwe app beslist het register van functies (FeatureRegistry in :core) met drie lagen. De gekopieerde klassen
 * draaien ook in een proces zonder scherm (een geofence, de job, na een herstart), waar dat register zijn functies niet
 * start. Daarom lezen ze hier zelf de laag die voor plekmeldingen telt: de schakelaar van de gebruiker (Instellingen →
 * Functies), uit hetzelfde bestand als het register. De laag van de build zit in de klassen zelf (Road.available,
 * Battery.canPrompt), die van de server alleen in de functie placecheck (die bestaat alleen met een scherm).
 */
final class Features {
    /** Het id van de functie plekmeldingen (feature/places). */
    static final String PLACES = "places";
    /** De widget (feature/widget): uit tekent hij een rustige regel "staat uit" en ververst er niets. */
    static final String WIDGET = "widget";
    /** Snel toevoegen (feature/quickadd): de popup, de snelkoppelingen van het icoon en delen naar Tick. */
    static final String QUICKADD = "quickadd";
    /** Kies in je agenda (feature/agendapick): het rooster met afspraken bij "Herinner me…" in snel toevoegen. */
    static final String AGENDAPICK = "agendapick";
    /** De instelling van de server die zegt dat deze Tick agenda's kan koppelen (AgendaPickFeature.SERVER_FLAG). */
    static final String CALENDARS = "calendarFeeds";

    /** Agenda's van deze telefoon (feature/phonecal): uit wordt er niets gelezen of verstuurd. */
    static final String PHONECAL = "phonecal";
    /** Zoeken naar een nieuwe versie (feature/updates): uit kijkt de app niet en meldt hij niets. */
    static final String UPDATES = "updates";
    /** Taken inspreken (feature/voice): uit staat de microfoonknop niet in snel toevoegen. */
    static final String VOICE = "voice";
    /** De instelling van de server die zegt dat inspreken op deze Tick aan staat (de testfunctie voicetasks). */
    static final String VOICE_TASKS = "voiceTasks";

    /** Foto's en bestanden bij een taak (feature/attachments); de instelling van de server heet hetzelfde. */
    static final String ATTACHMENTS = "attachments";

    /** Heeft de gebruiker deze functie aan laten staan? Zonder keuze: aan. */
    static boolean on(Context c, String name) {
        return c.getSharedPreferences(PrefsUserSwitches.FILE, Context.MODE_PRIVATE).getBoolean(name, true);
    }

    private Features() {}
}
