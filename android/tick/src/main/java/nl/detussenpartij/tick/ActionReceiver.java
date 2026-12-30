package nl.detussenpartij.tick;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import nl.detussenpartij.tick.core.design.Tell;
import nl.detussenpartij.tick.core.sync.Aftermath;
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
 *
 * Een tik wacht nooit op wat er na een vorige tik nog loopt. Android bezorgt een app zijn broadcasts een voor een: zolang
 * die van een afvinktik open bleef (het hele venster), stonden Ongedaan maken en de volgende tik in de rij. Daarom doet
 * de broadcast alleen de tik zelf (opslaan en tekenen) en gaat de rest verder in WidgetAfter. En een tik in de widget
 * (WidgetClickActivity) gaat helemaal niet als broadcast (tapped): die zou ook wachten op een andere ontvanger die nog
 * bezig is, zoals een plekmelding.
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
        final String id = intent.getStringExtra(EXTRA_ID);
        if (id == null || id.isEmpty()) return;
        final Context app = context.getApplicationContext();
        if (ACTION_DISMISSED.equals(intent.getAction())) {
            final String key = intent.getStringExtra(EXTRA_KEY);
            if (key == null) return;
            // Wacht op Android (geofences); een volgende tik wacht daar niet op.
            final PendingResult result = goAsync();
            Aftermath.receive(app, result::finish, LegacyTasks.pin(app, () -> dismissed(app, id, key)));
        } else if (ACTION_DONE.equals(intent.getAction()) || ACTION_UNDO.equals(intent.getAction())) {
            final PendingResult result = goAsync();
            handle(app, intent, result::finish);
        }
    }

    /** Een tik in de lijst van de widget (WidgetClickActivity): meteen, niet als broadcast. Keert direct terug. */
    static void tapped(Context context, Intent intent) {
        handle(context.getApplicationContext(), intent, () -> {});
    }

    /**
     * Afvinken of ongedaan maken, waar de tik ook vandaan komt, voor de login van dit moment. Op een thread
     * (WidgetAfter.TAPS), zodat ze in de volgorde van de tikken gaan. Alleen de tik zelf: opslaan en om een tekening
     * vragen, zonder op het netwerk te wachten. end als dat klaar is.
     */
    private static void handle(Context app, Intent intent, Runnable end) {
        final String id = intent.getStringExtra(EXTRA_ID);
        final Runnable work;
        if (ACTION_DONE.equals(intent.getAction())) {
            // Afgevinkt (of het wacht in de wachtrij tot er verbinding is): de meldingen van de taak mogen weg. Wijst de
            // server het later af, dan staat het bij de niet-opgeslagen wijzigingen in de instellingen.
            final String occurrence = intent.getStringExtra(EXTRA_OCCURRENCE);
            Notify.cancel(app, id, occurrence);
            work = () -> done(app, id, occurrence);
        } else {
            final long rowAt = intent.getLongExtra(EXTRA_TICKED_AT, 0);
            work = () -> undo(app, id, rowAt);
        }
        final Runnable pinned = LegacyTasks.pin(app, work);
        WidgetAfter.TAPS.execute(() -> {
            try {
                pinned.run();
            } catch (RuntimeException e) {
                Log.w("Tick", "Tik verwerken mislukt", e);
            } finally {
                end.run();
            }
        });
    }

    /**
     * Afvinken, vanuit de widget of een melding. De gegevenslaag haalt de taak meteen uit de open taken; de widget
     * houdt hem nog UNDO_WINDOW_MS vast zoals hij stond (tick) en tekent hem daarna opnieuw zonder (WidgetAfter; dit
     * wacht daar niet op). occurrence: de keer waar de tik over ging (EXTRA_OCCURRENCE); is die voorbij, dan gebeurt er
     * niets en staat de volgende keer gewoon open. Blokkeert (gegevenslaag).
     */
    static void done(Context app, String id, String occurrence) {
        final long now = System.currentTimeMillis();
        if (!tick(app, id, now, occurrence)) return;
        if (!LegacyWidget.on(app)) return; // geen widget die iets vasthoudt
        WidgetDraw.ask(app); // direct zichtbaar, zonder netwerk
        WidgetAfter.tick(app, now);
    }

    /**
     * De tik zelf, op moment now (ms): de taak is afgevinkt in de gegevenslaag en de widget weet dat hij de rij nog even
     * vasthoudt (Prefs.pending: wanneer; Prefs.pendingShown: de lijst zoals hij stond, zie TaskListService.shown;
     * Prefs.pendingLine: de melding erboven).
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
            final JSONObject line = Prefs.pendingLine(app);
            Prefs.setPending(app, pending, shown, now);
            if (data.done(id, occurrence)) return true;
            Prefs.dropPending(app, id, now); // niets afgevinkt, dus ook niets om doorgestreept te tonen
            Prefs.untapLine(app, line);
            return false;
        }
    }

    /**
     * Taak -> moment van de tik die al is teruggedraaid. Een rij die het startscherm nog niet opnieuw getekend heeft, doet
     * dat geen tweede keer: een herhalende taak ging anders nog een keer terug, en een tik van daarna ging verloren.
     */
    private static final Map<String, Long> UNDONE = new HashMap<>();

    /**
     * Ongedaan maken: de rij staat meteen weer open. De gegevenslaag draait precies die afvinktik terug (bij een
     * herhalende taak: terug naar de keer van voor het doorschuiven); stond het afvinken nog in de wachtrij, dan gaan
     * de twee na elkaar naar de server. Te laat (het venster en de marge voorbij): een toast, en er gebeurt niets.
     * Blokkeert (gegevenslaag).
     */
    static void undo(Context app, String id, long rowAt) {
        final long now = System.currentTimeMillis();
        synchronized (ActionReceiver.class) {
            final long tickedAt = UndoPlan.undo(Prefs.pending(app), id, rowAt, now);
            if (tickedAt == 0) {
                if (rowAt > 0 && now - rowAt > UndoPlan.UNDO_WINDOW_MS + UndoPlan.UNDO_GRACE_MS) {
                    toast(app, app.getString(R.string.nat_undo_too_late));
                }
                return;
            }
            UNDONE.values().removeIf(at -> now - at > UndoPlan.UNDO_WINDOW_MS + UndoPlan.UNDO_GRACE_MS);
            final Long before = UNDONE.get(id);
            if (before != null && before == tickedAt) return;
            // Eerst terugzetten, dan pas loslaten: stopt het proces ertussen, dan is er niets kwijt.
            LegacyTasks.of(app).undo(id);
            UNDONE.put(id, tickedAt);
            Prefs.dropPending(app, id, now);
        }
        WidgetDraw.ask(app); // direct weer open, zonder netwerk
        WidgetAfter.undo(app, now);
    }

    private static void toast(Context app, String msg) {
        new Handler(Looper.getMainLooper()).post(() -> Tell.show(app, msg));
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
