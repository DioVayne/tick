package nl.detussenpartij.tick;

import android.app.AlarmManager;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import nl.detussenpartij.tick.core.design.Tell;
import nl.detussenpartij.tick.core.notify.Ringing;

/**
 * Testfeature "placecheck" (zie ARCHITECTURE.md, Testfeatures): een proefmelding: 15 seconden na de knop een melding
 * in het kanaal "locatie", via een wekker van Android, zodat je met een vergrendeld scherm ziet of een Tick-melding
 * doorkomt. (De uitleg per merk staat voor iedereen in Battery.)
 * Het blok in de instellingen tekent feature/placecheck (Compose); het staat er alleen als de Tick waarop je bent
 * ingelogd "placecheck" in TEST_FEATURES heeft. Hier staat wat de proef zelf doet en bewaart.
 */
final class PlaceCheck {
    static final String FEATURE = "placecheck";
    private static final String FILE = "tick_placecheck";
    private static final String REQUESTED = "requested";
    private static final String FIRED = "fired";
    private static final String SHOWN = "shown";
    private static final String LOCKED = "locked";
    /** Vaste id voor de proefmelding (botst niet met id.hashCode() van een taak in de praktijk; dezelfde proef vervangt zichzelf). */
    private static final int NOTIFICATION_ID = 0x71C4;

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** De uitslag van de laatste proef, voor het blok in de instellingen. */
    static PlaceCheckPlan.Result result(Context c) {
        SharedPreferences p = prefs(c);
        return PlaceCheckPlan.result(p.getLong(REQUESTED, 0), p.getLong(FIRED, 0), p.getBoolean(SHOWN, false), System.currentTimeMillis());
    }

    /** Hoeveel seconden de laatste proefmelding te laat kwam (alleen bij ARRIVED). */
    static long lateSeconds(Context c) {
        SharedPreferences p = prefs(c);
        return PlaceCheckPlan.lateSeconds(p.getLong(REQUESTED, 0), p.getLong(FIRED, 0));
    }

    /** Was het scherm op slot toen de laatste proefmelding kwam? */
    static boolean locked(Context c) {
        return prefs(c).getBoolean(LOCKED, false);
    }

    /** Zet de wekker voor de proefmelding (onnauwkeurig mag: geen extra toestemming nodig, en 15 s is geen afspraak). */
    static void schedule(Context c) {
        Context a = c.getApplicationContext();
        Notify.ensureChannel(a);
        prefs(a).edit().putLong(REQUESTED, System.currentTimeMillis()).putLong(FIRED, 0).apply();
        a.getSystemService(AlarmManager.class).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + PlaceCheckPlan.DELAY_MS, pending(a));
        Tell.show(a, R.string.nat_placecheck_scheduled, true);
    }

    /** De functie gaat uit: een proef die nog loopt gaat niet meer af. */
    static void cancel(Context c) {
        Context a = c.getApplicationContext();
        a.getSystemService(AlarmManager.class).cancel(pending(a));
    }

    private static PendingIntent pending(Context c) {
        return PendingIntent.getBroadcast(c, NOTIFICATION_ID, new Intent(c, Receiver.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** De wekker gaat af: de proefmelding tonen en vastleggen hoe het ging (getoond, scherm op slot). */
    public static final class Receiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent intent) {
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            boolean shown = !Notify.channelBlocked(c) && nm.areNotificationsEnabled();
            if (shown) {
                PendingIntent open = PendingIntent.getActivity(c, NOTIFICATION_ID, Notify.openApp(c),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                Notification.Builder n = new Notification.Builder(c, Notify.CHANNEL)
                        .setSmallIcon(R.drawable.ic_notify)
                        .setContentTitle(c.getString(R.string.nat_placecheck_notification_title))
                        .setContentText(c.getString(R.string.nat_placecheck_notification_text))
                        .setStyle(new Notification.BigTextStyle().bigText(c.getString(R.string.nat_placecheck_notification_text)))
                        .setCategory(Notification.CATEGORY_REMINDER)
                        .setContentIntent(open)
                        .setAutoCancel(true);
                try {
                    Ringing.post(c, null, NOTIFICATION_ID, n);
                } catch (SecurityException e) {
                    shown = false; // geen toestemming voor meldingen
                }
            }
            KeyguardManager km = c.getSystemService(KeyguardManager.class);
            prefs(c).edit().putLong(FIRED, System.currentTimeMillis()).putBoolean(SHOWN, shown)
                    .putBoolean(LOCKED, km != null && km.isKeyguardLocked()).apply();
        }
    }
}
