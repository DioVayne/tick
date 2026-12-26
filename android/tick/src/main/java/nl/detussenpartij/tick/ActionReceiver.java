package nl.detussenpartij.tick;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import nl.detussenpartij.tick.core.design.Tell;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

/**
 * Afvinken en ongedaan maken vanuit de widget, en de knoppen van een locatiemelding ("Afvinken" en wegvegen).
 * ActionReceiver uit de oude app; de acties, extra's en request-codes zijn dezelfde (zie LegacyInvariants). Afvinken en
 * ongedaan maken gaan nu via de gegevenslaag (LegacyTasks, de wachtrij van :core) in plaats van de eigen wachtrij
 * (Outbox) van de oude app.
 *
 * Tik op het bolletje: de taak wordt direct doorgestreept getoond, met Ongedaan maken, en is in de gegevenslaag meteen
 * afgevinkt (die verstuurt het nu, of zodra er weer verbinding is). De rij blijft UndoPlan.UNDO_WINDOW_MS op zijn plek;
 * daarna verdwijnt hij. Een tweede tik op het bolletje doet niets: terugzetten gaat alleen met de knop.
 */
public class ActionReceiver extends BroadcastReceiver {
    static final String ACTION_DONE = BuildConfig.APPLICATION_ID + ".DONE";
    /** Ongedaan maken (knop in een net afgevinkte widgetrij). */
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
    /** Bij afvinken: de keer (repeat.at) van een herhalende taak die de melding of de widget toonde. */
    static final String EXTRA_OCCURRENCE = "occurrence";

    @Override
    public void onReceive(Context context, Intent intent) {
        final String action = intent.getAction();
        final String id = intent.getStringExtra(EXTRA_ID);
        if (id == null || id.isEmpty()) return;
        final Context app = context.getApplicationContext();
        if (ACTION_DISMISSED.equals(action)) {
            final String key = intent.getStringExtra(EXTRA_KEY);
            if (key == null) return;
            background(app, () -> dismissed(app, id, key));
        } else if (ACTION_DONE.equals(action)) {
            // Afgevinkt (of het wacht in de wachtrij tot er verbinding is): de locatiemelding mag weg. Wijst de server
            // het later af, dan staat het bij de niet-opgeslagen wijzigingen in de instellingen.
            Notify.cancel(app, id);
            final String occurrence = intent.getStringExtra(EXTRA_OCCURRENCE);
            background(app, () -> done(app, id, occurrence));
        } else if (ACTION_UNDO.equals(action)) {
            final long rowAt = intent.getLongExtra(EXTRA_TICKED_AT, 0);
            background(app, () -> undo(app, id, rowAt));
        }
    }

    /**
     * Afvinken, vanuit de widget of een melding. De gegevenslaag haalt de taak meteen uit de open taken; de widget
     * houdt hem nog UNDO_WINDOW_MS vast zoals hij stond (tick) en tekent hem daarna opnieuw zonder. Blokkeert tot het
     * venster om is (gegevenslaag, en het wachten). occurrence: de keer waar de tik over ging (EXTRA_OCCURRENCE); is
     * die voorbij, dan gebeurt er niets en staat de volgende keer gewoon open.
     */
    static void done(Context app, String id, String occurrence) {
        final long now = System.currentTimeMillis();
        if (!tick(app, id, now, occurrence)) return;
        if (!LegacyWidget.on(app)) return; // geen widget die iets vasthoudt
        TaskWidgetProvider.updateAll(app); // direct zichtbaar, zonder netwerk
        drawAfterHold(app, now);
        try {
            // Na het venster de rij weghalen: TaskListService laat hem pas vallen als de lijst opnieuw gebouwd wordt.
            long wait = now + UndoPlan.UNDO_WINDOW_MS - System.currentTimeMillis();
            if (wait > 0) Thread.sleep(wait + 100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        Prefs.dropPending(app, null, System.currentTimeMillis());
        TaskWidgetProvider.updateAll(app);
        // Zolang de broadcast open is nog een ronde: wat de gegevenslaag nog niet kon versturen gaat mee, en de widget
        // toont daarna wat de server heeft (een herhalende taak op zijn volgende keer).
        LegacyTasks.of(app).sync();
    }

    /**
     * De tik zelf, op moment now (ms): de taak is afgevinkt in de gegevenslaag en de widget weet dat hij de rij nog even
     * vasthoudt (Prefs.pending: wanneer; Prefs.pendingShown: de lijst zoals hij stond, zie TaskListService.shown).
     * Met de functie widget uit alleen afvinken (de knop van een melding). False: er gebeurde niets, omdat deze taak net
     * al is afgevinkt en zijn venster nog loopt, of omdat occurrence voorbij is. Blokkeert (gegevenslaag).
     */
    static boolean tick(Context app, String id, long now, String occurrence) {
        LegacyTasks data = LegacyTasks.of(app);
        if (!LegacyWidget.on(app)) return data.done(id, occurrence);
        synchronized (ActionReceiver.class) {
            Prefs.dropPending(app, null, now); // wat het venster uit is, telt niet meer
            JSONObject pending = Prefs.pending(app);
            if (!UndoPlan.tick(pending, id)) return false;
            String shown = null;
            try {
                // Eerst vastleggen wat er stond en dat deze taak wacht, dan pas afvinken: een widget die tussendoor
                // opnieuw tekent, toont de rij dan doorgestreept en niet even weg.
                shown = TaskListService.shown(app, data.cache(), now).toString();
                pending.put(id, now);
            } catch (Exception e) {
                Log.w("Tick", "Afgevinkte rij vasthouden mislukt", e);
            }
            Prefs.setPending(app, pending, shown);
            if (data.done(id, occurrence)) return true;
            Prefs.dropPending(app, id, now); // niets afgevinkt, dus ook niets om doorgestreept te tonen
            return false;
        }
    }

    /**
     * Ongedaan maken: de rij staat meteen weer open. De gegevenslaag draait precies die afvinktik terug (bij een
     * herhalende taak: terug naar de keer van voor het doorschuiven); stond het afvinken nog in de wachtrij, dan gaan
     * de twee na elkaar naar de server. Te laat (het venster en de marge voorbij): een toast, en er gebeurt niets.
     * Blokkeert.
     */
    static void undo(Context app, String id, long rowAt) {
        final long now = System.currentTimeMillis();
        final long tickedAt;
        synchronized (ActionReceiver.class) {
            tickedAt = UndoPlan.undo(Prefs.pending(app), id, rowAt, now);
            if (tickedAt != 0) Prefs.dropPending(app, id, now);
        }
        if (tickedAt == 0) {
            if (rowAt > 0 && now - rowAt > UndoPlan.UNDO_WINDOW_MS + UndoPlan.UNDO_GRACE_MS) {
                toast(app, app.getString(R.string.nat_undo_too_late));
            }
            return;
        }
        LegacyTasks data = LegacyTasks.of(app);
        data.undo(id);
        TaskWidgetProvider.updateAll(app); // direct weer open, zonder netwerk
        data.sync();
        drawAfterHold(app, now);
    }

    /**
     * Android's eigen beginscherm houdt na een tik in een widget nieuwe tekeningen een seconde vast (het verwacht dat er
     * een scherm opengaat) en toont de vastgehouden tekening soms pas bij de volgende. Dus na die seconde nog een keer,
     * anders stond de doorgestreepte rij met Ongedaan maken er niet. Blokkeert.
     */
    private static void drawAfterHold(Context app, long tapped) {
        try {
            long wait = tapped + HOLD_MS - System.currentTimeMillis();
            if (wait > 0) Thread.sleep(Math.min(wait, HOLD_MS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        TaskWidgetProvider.updateAll(app);
    }

    private static final long HOLD_MS = 1_100;

    private static void toast(Context app, String msg) {
        new Handler(Looper.getMainLooper()).post(() -> Tell.show(app, msg));
    }

    /** De gegevenslaag leest en schrijft de database: op de achtergrond, terwijl de broadcast open blijft. */
    private void background(Context app, Runnable work) {
        final PendingResult result = goAsync();
        new Thread(LegacyTasks.pin(app, () -> {
            try {
                work.run();
            } finally {
                result.finish();
            }
        })).start();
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
