package nl.detussenpartij.tick;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.util.Log;

/**
 * Na een herstart of een app-update: de geofences opnieuw zetten (die zijn weg), eerst met de taken die de telefoon
 * al had en dan na een sync. (De oude app bouwde hier ook de widgets opnieuw op; dat komt terug met de widget. De
 * periodieke job plant :core zelf, en die blijft staan na een herstart.)
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        final Context app = context.getApplicationContext();
        final AfterRestart plan = AfterRestart.plan(intent.getAction(), 0, !Prefs.token(app).isEmpty(), online(app));
        if (!plan.handled) return;
        // De taken komen uit de database en het verversen wacht op het netwerk: op de achtergrond.
        final PendingResult result = goAsync();
        new Thread(() -> {
            try {
                restart(app, plan.refresh);
            } catch (Throwable t) {
                Log.w("Tick", "Plekken opnieuw zetten na herstart mislukt", t);
            } finally {
                result.finish();
            }
        }).start();
    }

    /** Wat er na een herstart of update gebeurt. Blokkeert (database, en met refresh het netwerk). */
    static void restart(Context app, boolean refresh) {
        // Staat de functie plekmeldingen uit, dan start er niets.
        if (!Features.on(app, Features.PLACES)) return;
        try {
            // Een stand onderweg van voor de herstart geldt niet meer; het nieuwe abonnement levert de huidige stand.
            Prefs.clearRoad(app);
            Geo.applyFromCache(app, true);
            Road.subscribe(app);
        } catch (RuntimeException e) {
            // Plekken mogen het verversen hieronder nooit tegenhouden.
            Log.w("Tick", "Plekken opnieuw zetten mislukt", e);
        }
        // Zonder netwerk nu: de periodieke job ververst zodra er wel netwerk is. Na de sync zet LocationSync de
        // geofences voor wat er veranderd is.
        if (refresh) LegacyTasks.of(app).sync();
    }

    private static boolean online(Context c) {
        try {
            ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
            NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (RuntimeException e) {
            return false;
        }
    }
}
