package nl.detussenpartij.tick;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import nl.detussenpartij.tick.core.notify.Notices;

/**
 * Opent Tick op een bepaalde plek. In de oude app was dat de PWA in de app (TWA) op een adres (StartUrl); hier het
 * startscherm van dit pakket, bij naam, met dezelfde extra's als een tik op een melding (Notices in :core): de taak
 * in tick.open.task en het scherm in tick.open.list. De schil leest ze (ui/OpenRequests).
 */
final class Launch {
    private Launch() {}

    /** Opent een taak, op het scherm van de widget waar hij stond (view: "" alles, WidgetFilter.TODAY of een lijstnaam). */
    static void task(Context c, String taskId, String view) {
        c.startActivity(open(c, view).putExtra(Notices.EXTRA_TASK, taskId)
                .setData(Uri.parse("tick://taak/" + Uri.encode(taskId))));
    }

    /** De intent die Tick op een scherm opent (voor de kop van een widget). */
    static Intent list(Context c, String view) {
        return open(c, view);
    }

    /** De intent die Tick gewoon opent, waar hij was (de kop van de widget "Alle taken", en "log in" in de melding). */
    static Intent app(Context c) {
        return Notify.openApp(c);
    }

    /**
     * De data-URI maakt de intents (en hun PendingIntents) per scherm verschillend; er hoort geen intent-filter bij,
     * dus een andere app kan hem niet opvangen. SINGLE_TOP en CLEAR_TOP: een open app krijgt de vraag in onNewIntent.
     */
    private static Intent open(Context c, String view) {
        String v = view == null ? "" : view;
        return Notify.openApp(c)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .setData(Uri.parse("tick://lijst/" + Uri.encode(v)))
                .putExtra(Notices.EXTRA_LIST, v);
    }
}
