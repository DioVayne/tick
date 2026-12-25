package nl.detussenpartij.tick;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import org.json.JSONArray;

import java.util.HashMap;
import java.util.Map;

/**
 * De knoppen van een locatiemelding: "Afvinken" en wegvegen. Het locatiedeel van ActionReceiver uit de oude app; de
 * acties, extra's en request-codes zijn dezelfde (zie LegacyInvariants). Afvinken en ongedaan maken gaan nu via de
 * gegevenslaag (LegacyTasks, de wachtrij van :core) in plaats van de eigen wachtrij (Outbox) van de oude app; het
 * afvinken vanuit de widget komt terug met de widget.
 */
public class ActionReceiver extends BroadcastReceiver {
    static final String ACTION_DONE = BuildConfig.APPLICATION_ID + ".DONE";
    /** Ongedaan maken (in de oude app: de knop in een net afgevinkte widgetrij). */
    static final String ACTION_UNDO = BuildConfig.APPLICATION_ID + ".UNDO";
    /** Locatiemelding weggeveegd: de herinnering weer klaarzetten voor de volgende keer. */
    static final String ACTION_DISMISSED = BuildConfig.APPLICATION_ID + ".DISMISSED";
    static final String EXTRA_ID = "id";
    /** Bij Ongedaan maken: het moment van de afvinktik die de rij toonde (ms). */
    static final String EXTRA_TICKED_AT = "tickedAt";
    /** GeoPlan.key van de plek uit de weggeveegde melding. */
    static final String EXTRA_KEY = "key";
    /** "Afvinken" in een locatiemelding. */
    static final String EXTRA_FROM_NOTIFICATION = "fromNotification";

    @Override
    public void onReceive(Context context, Intent intent) {
        final String action = intent.getAction();
        final String id = intent.getStringExtra(EXTRA_ID);
        if (id == null || id.isEmpty()) return;
        final Context app = context.getApplicationContext();
        if (ACTION_DISMISSED.equals(action)) {
            final String key = intent.getStringExtra(EXTRA_KEY);
            if (key == null) return;
            background(() -> dismissed(app, id, key));
        } else if (ACTION_DONE.equals(action)) {
            // Afgevinkt (of het wacht in de wachtrij tot er verbinding is): de locatiemelding mag weg. Wijst de server
            // het later af, dan staat het bij de niet-opgeslagen wijzigingen in de instellingen.
            Notify.cancel(app, id);
            background(() -> LegacyTasks.of(app).done(id));
        } else if (ACTION_UNDO.equals(action)) {
            background(() -> LegacyTasks.of(app).undo(id));
        }
    }

    /** De gegevenslaag leest en schrijft de database: op de achtergrond, terwijl de broadcast open blijft. */
    private void background(Runnable work) {
        final PendingResult result = goAsync();
        new Thread(() -> {
            try {
                work.run();
            } finally {
                result.finish();
            }
        }).start();
    }

    /**
     * Locatiemelding weggeveegd: "nu niet". De herinnering staat weer klaar voor de volgende aankomst (of het volgende
     * vertrek); de geofence gaat niet meteen opnieuw af, want hij wordt gezet zonder initiële trigger. Lukt het
     * terugzetten van location_notified niet, dan probeert LocationSync het na de volgende sync opnieuw via locRearm.
     * Blokkeert (gegevenslaag).
     */
    static void dismissed(Context app, String id, String key) {
        LegacyTasks data = LegacyTasks.of(app);
        JSONArray tasks;
        try {
            tasks = new JSONArray(data.cache());
        } catch (Exception e) {
            tasks = new JSONArray();
        }
        RearmDecision.Result r = RearmDecision.decide(tasks, id, key, data.pending());
        if (r != RearmDecision.Result.REARM) {
            Log.i("Tick", "Weggeveegde locatiemelding niet klaargezet voor " + id + ": " + r);
            return;
        }
        Map<String, String> seen = new HashMap<>();
        seen.put(id, key);
        Prefs.dropLocFired(app, seen);
        Prefs.markLocRearm(app, id, key);
        // Op de telefoon meteen (zodat de geofence weer gezet wordt), naar de server via de wachtrij.
        boolean stored = data.locationNotified(id, false);
        Geo.applyFromCache(app, false);
        if (stored) Prefs.dropLocRearm(app, id, key);
        else Log.w("Tick", "location_notified terugzetten mislukt; later opnieuw");
    }
}
