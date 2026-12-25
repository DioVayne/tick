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

    /** Heeft de gebruiker deze functie aan laten staan? Zonder keuze: aan. */
    static boolean on(Context c, String name) {
        return c.getSharedPreferences(PrefsUserSwitches.FILE, Context.MODE_PRIVATE).getBoolean(name, true);
    }

    private Features() {}
}
