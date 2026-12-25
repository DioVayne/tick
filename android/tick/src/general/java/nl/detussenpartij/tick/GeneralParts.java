package nl.detussenpartij.tick;

import android.Manifest;
import android.content.Context;
import android.content.Intent;

/**
 * Wat alleen in de algemene app zit en niet in de Google Play-app: taken inspreken (VoiceAdd) en de updatecheck
 * (Updates). De build kiest de map: src/general/java (deze klasse, met VoiceAdd en Updates ernaast) of src/play/java
 * (dezelfde klasse, leeg). Zo zit er in de Play-app geen klasse die opneemt of naar GitHub kijkt, ook niet in een
 * build die niet gekrompen is. De rest van de app praat alleen met deze klasse (via LegacyPhone).
 */
final class GeneralParts {
    /** Zitten inspreken en de updatecheck in deze build? */
    static final boolean PRESENT = true;

    /** De toestemming voor de microfoon. De Play-app noemt haar nergens (daar null), ook niet om te kijken hoe het staat. */
    static final String MICROPHONE = Manifest.permission.RECORD_AUDIO;

    private GeneralParts() {}

    /** Zet de haak voor inspreken in de snelle-taak-popup (QuickAddActivity.voice). */
    static void installVoice() {
        if (QuickAddActivity.voice == null) QuickAddActivity.voice = new VoiceAdd.Hook();
    }

    /** Zie Updates.checkIfDue. Blokkeert (netwerk). */
    static void updateCheckIfDue(Context c) {
        Updates.checkIfDue(c);
    }

    /** Zie Updates.checkNow: de nieuwere versie, of null. Blokkeert (netwerk). */
    static String updateCheckNow(Context c) throws Exception {
        return Updates.checkNow(c);
    }

    /** Zie Updates.downloadIntent; null als deze app geen update mag aanbieden (UpdateRule). */
    static Intent updateDownload(Context c) {
        return Updates.available(c) ? Updates.downloadIntent() : null;
    }
}
