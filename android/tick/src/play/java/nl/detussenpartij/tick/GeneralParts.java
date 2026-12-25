package nl.detussenpartij.tick;

import android.content.Context;
import android.content.Intent;

/**
 * De Google Play-app: taken inspreken en de updatecheck zitten er niet in. Dit is de lege tegenhanger van
 * src/general/java/…/GeneralParts.java (zie daar); de build kiest één van de twee mappen.
 */
final class GeneralParts {
    /** Zitten inspreken en de updatecheck in deze build? */
    static final boolean PRESENT = false;

    /** De Play-app heeft geen microfoon: de naam van die toestemming komt er nergens in voor. */
    static final String MICROPHONE = null;

    private GeneralParts() {}

    static void installVoice() {}

    static void updateCheckIfDue(Context c) {}

    static String updateCheckNow(Context c) {
        return null;
    }

    static Intent updateDownload(Context c) {
        return null;
    }
}
