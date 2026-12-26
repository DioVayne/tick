package nl.detussenpartij.tick;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.util.Log;

/**
 * Na een herstart of een app-update: de widgets opnieuw opbouwen (hun tikacties en het verversalarm zijn weg) en de
 * geofences opnieuw zetten (die zijn ook weg), eerst met de taken die de telefoon al had en dan na een sync. (De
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
        new Thread(LegacyTasks.pin(app, () -> {
            try {
                restart(app, plan.refresh);
            } catch (Throwable t) {
                Log.w("Tick", "Plekken opnieuw zetten na herstart mislukt", t);
            } finally {
                result.finish();
            }
        })).start();
    }

    /** Wat er na een herstart of update gebeurt. Blokkeert (database, en met refresh het netwerk). */
    static void restart(Context app, boolean refresh) {
        // Widgets: verse tikacties en lijstkoppeling, en het verversalarm (dat is na een herstart weg). Met de functie
        // widget uit tekent repair alleen de regel "staat uit".
        TaskWidgetProvider.repair(app);
        LegacyWidget.watch(app);
        // Staat de functie plekmeldingen uit, dan start daarvan niets.
        boolean places = Features.on(app, Features.PLACES);
        if (places) {
            try {
                // Een stand onderweg van voor de herstart geldt niet meer; het nieuwe abonnement levert de huidige stand.
                Prefs.clearRoad(app);
                Geo.applyFromCache(app, true);
                Road.subscribe(app);
            } catch (RuntimeException e) {
                // Plekken mogen het verversen hieronder nooit tegenhouden.
                Log.w("Tick", "Plekken opnieuw zetten mislukt", e);
            }
        }
        // Zonder netwerk nu: de periodieke job ververst zodra er wel netwerk is. Na de sync zet LocationSync de
        // geofences voor wat er veranderd is en tekent LegacyWidget de widgets opnieuw.
        if (refresh && (places || LegacyWidget.on(app))) LegacyTasks.of(app).sync();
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
