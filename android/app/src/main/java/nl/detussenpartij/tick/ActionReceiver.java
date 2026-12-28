package nl.detussenpartij.tick;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

/** Afvinken en ongedaan maken (uit de widget rechtstreeks, zie tick en undo), en de knoppen van een locatiemelding (broadcasts). */
public class ActionReceiver extends BroadcastReceiver {
    static final String ACTION_DONE = BuildConfig.APPLICATION_ID + ".DONE";
    /** Locatiemelding weggeveegd: de herinnering weer klaarzetten voor de volgende keer. */
    static final String ACTION_DISMISSED = BuildConfig.APPLICATION_ID + ".DISMISSED";
    static final String EXTRA_ID = "id";
    /** Bij Ongedaan maken: het moment van de afvinktik die de rij toonde (ms). */
    static final String EXTRA_TICKED_AT = "tickedAt";
    /** GeoPlan.key van de plek uit de weggeveegde melding. */
    static final String EXTRA_KEY = "key";
    /** Bij "Afvinken" in een locatiemelding: de keer van een herhalende taak waar de melding over ging. */
    static final String EXTRA_OCCURRENCE = "occurrence";
    /** "Afvinken" in een locatiemelding. */
    static final String EXTRA_FROM_NOTIFICATION = "fromNotification";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (ACTION_DISMISSED.equals(intent.getAction())) {
            dismissed(context, intent);
            return;
        }
        if (!ACTION_DONE.equals(intent.getAction())) return;
        // "Afvinken" in een locatiemelding. De broadcast blijft open tot de job van AfterTap de app wakker houdt.
        final Context app = context.getApplicationContext();
        final long now = System.currentTimeMillis();
        if (!save(app, intent.getStringExtra(EXTRA_ID), intent.getStringExtra(EXTRA_OCCURRENCE), now)) return;
        final PendingResult result = goAsync();
        AfterTap.tick(app, now, result == null ? null : result::finish);
    }

    /**
     * Tik op het bolletje in de widget: de taak wordt direct doorgestreept getoond, met Ongedaan maken, en gaat in de
     * wachtrij (Outbox), die meteen verstuurd wordt. Zonder verbinding blijft hij daar staan tot er weer netwerk is; de
     * widget houdt de taak zolang verborgen. De rij blijft UndoPlan.UNDO_WINDOW_MS op zijn plek; daarna verdwijnt hij.
     * Een tweede tik op het bolletje doet niets: terugzetten gaat alleen met de knop.
     *
     * Rechtstreeks vanuit WidgetClickActivity, niet als broadcast: die geeft Android een voor een, dus dan wacht een tik
     * op alles wat de app daarvoor nog aan het doen is. Op de hoofdthread, zodat de tikken op volgorde gaan en bewaard
     * zijn voordat de tik voorbij is.
     */
    static void tick(Context context, String id) {
        final Context app = context.getApplicationContext();
        final long now = System.currentTimeMillis();
        if (save(app, id, null, now)) AfterTap.tick(app, now, null);
    }

    /** Bewaart het afvinken en toont het, zonder netwerk. false: er valt niets af te vinken. */
    static boolean save(Context app, String id, String occurrence, long now) {
        if (id == null || id.isEmpty()) return false;
        if (NotifyDecision.turnPassed(cached(app, id), occurrence)) {
            // De melding ging over een keer die al voorbij is (elders afgevinkt): niet de volgende keer afvinken.
            Notify.cancel(app, id);
            return false;
        }
        synchronized (Prefs.class) { // een verversing van een eerdere tik kan nog lopen, en uitloggen
            if (Prefs.token(app).isEmpty()) return false;
            final JSONObject pending = Prefs.pending(app);
            if (!UndoPlan.tick(pending, id)) return false; // al afgevinkt en onderweg (of nog in het venster)
            // Het moment van de afvinktik: daaruit volgt het actie-id dat ongedaan maken weer noemt.
            try {
                pending.put(id, now);
            } catch (Exception e) {
                return false;
            }
            // remind_at bij de tik onthouden: een herhalende taak blijft open op de server, maar met een nieuwe remind_at.
            JSONObject remind = Prefs.pendingRemind(app);
            String body = "{}";
            String title = "";
            try {
                JSONObject task = cached(app, id);
                if (task != null) remind.put(id, Sync.remindAt(task));
                else remind.remove(id);
                if (task != null) title = task.optString("title");
                // De keer die de widget (of de melding) toonde gaat mee: is de taak elders al doorgeschoven, dan doet de server niets.
                body = TickBody.done(task, now, occurrence);
            } catch (Exception e) {
                remind.remove(id);
            }
            JSONArray ops = Prefs.outbox(app);
            Outbox.add(ops, Outbox.op(Outbox.DONE, id, body, now, now, title, null));
            JSONObject ticked = Prefs.ticked(app);
            try {
                UndoPlan.remember(ticked, new JSONArray(Prefs.cache(app)), id, now);
            } catch (Exception e) {
                ticked.remove(id); // dan zet pas de server hem na Ongedaan maken terug
            }
            JSONObject line = Prefs.pendingLine(app);
            try {
                WidgetStatus.tapped(line, now); // de melding boven de rijen blijft staan zolang Ongedaan maken er staat
            } catch (Exception e) {
                line = null;
            }
            Prefs.setTap(app, pending, remind, ops, ticked, null, line);
            Sync.queued(app);
            Sync.tapped();
        }
        // Bewaard, dus de locatiemelding mag weg (ook bij afvinken in de widget). Wijst de server het later af, dan
        // komt er een melding dat het mislukt is (Notify.doneFailed via Sync).
        Notify.cancel(app, id);
        TaskWidgetProvider.updateAll(app); // direct zichtbaar, zonder netwerk
        return true;
    }

    /** De taak uit de laatst opgehaalde lijst, of null. */
    private static JSONObject cached(Context app, String id) {
        try {
            return NotifyDecision.find(new JSONArray(Prefs.cache(app)), id);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Ongedaan maken: de rij staat meteen weer open. Stond het afvinken nog in de wachtrij, dan gaan beide eruit en
     * hoort de server niets. Anders gaat er een terugzetverzoek achteraan, en draait de server precies die afvinkactie
     * terug (bij een herhalende taak: terug naar de keer van voor het doorschuiven). rowAt: het moment van de afvinktik
     * die de rij toonde. Net als tick rechtstreeks vanuit WidgetClickActivity.
     */
    static void undo(Context context, String id, long rowAt) {
        if (id == null || id.isEmpty()) return;
        final Context app = context.getApplicationContext();
        final long now = System.currentTimeMillis();
        if (!saveUndo(app, id, rowAt, now)) return;
        TaskWidgetProvider.updateAll(app); // direct weer open, zonder netwerk
        AfterTap.undo(app, now);
    }

    /** Bewaart het ongedaan maken. false: er valt niets (meer) ongedaan te maken. */
    static boolean saveUndo(Context app, String id, long rowAt, long now) {
        synchronized (Prefs.class) {
            if (Prefs.token(app).isEmpty()) return false;
            JSONObject pending = Prefs.pending(app);
            final long tickedAt = UndoPlan.undo(pending, id, rowAt, now);
            if (tickedAt == 0) {
                if (rowAt > 0 && now - rowAt > UndoPlan.UNDO_WINDOW_MS + UndoPlan.UNDO_GRACE_MS) {
                    toast(app, app.getString(R.string.undo_too_late));
                }
                return false;
            }
            pending.remove(id);
            JSONObject remind = Prefs.pendingRemind(app);
            remind.remove(id);
            JSONArray ops = Prefs.outbox(app);
            // Na het venster heeft de telefoon de taak niet meer, of al op de volgende keer: terug zoals hij was.
            final JSONObject ticked = Prefs.ticked(app);
            JSONArray back = null;
            try {
                back = UndoPlan.back(new JSONArray(Prefs.cache(app)), ticked, id, tickedAt);
            } catch (Exception e) {
                // kapotte cache: de volgende verversing zet hem goed
            }
            final boolean sent = !Outbox.cancelDone(ops, id, tickedAt); // anders wist de server nog van niets
            if (sent) {
                // Na een eventueel lopend afvinkverzoek (Sync.NET); was dat nog niet weg, dan doet dit op de server niets.
                // Alleen voor de titel in een eventuele melding.
                JSONObject task = back == null ? cached(app, id) : NotifyDecision.find(back, id);
                Outbox.add(ops, Outbox.op(Outbox.REOPEN, id, TickBody.reopen(tickedAt, now), tickedAt, now,
                        task == null ? "" : task.optString("title"), null));
            }
            Prefs.setTap(app, pending, remind, ops, ticked, back, null);
            if (sent) Sync.queued(app);
            Sync.tapped();
        }
        return true;
    }

    private static void toast(Context app, String msg) {
        new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(app, msg, Toast.LENGTH_LONG).show());
    }

    /**
     * Locatiemelding weggeveegd: "nu niet". De herinnering staat weer klaar voor de volgende aankomst (of het volgende
     * vertrek); de geofence gaat niet meteen opnieuw af, want hij wordt gezet zonder initiële trigger. Lukt de PATCH
     * niet (offline), dan probeert Sync.refresh het later opnieuw via locRearm.
     */
    private void dismissed(Context context, Intent intent) {
        final String id = intent.getStringExtra(EXTRA_ID);
        final String key = intent.getStringExtra(EXTRA_KEY);
        if (id == null || id.isEmpty() || key == null) return;
        final Context app = context.getApplicationContext();
        final PendingResult result = goAsync();
        new Thread(() -> {
            try {
                JSONArray tasks;
                try {
                    tasks = new JSONArray(Prefs.cache(app));
                } catch (Exception e) {
                    tasks = new JSONArray();
                }
                RearmDecision.Result r = RearmDecision.decide(tasks, id, key, Prefs.pending(app));
                if (r != RearmDecision.Result.REARM) {
                    Log.i("Tick", "Weggeveegde locatiemelding niet klaargezet voor " + id + ": " + r);
                    return;
                }
                Map<String, String> seen = new HashMap<>();
                seen.put(id, key);
                Prefs.dropLocFired(app, seen);
                Prefs.markLocRearm(app, id, key);
                Prefs.setCache(app, RearmDecision.withNotifiedFalse(Prefs.cache(app), id));
                Geo.applyFromCache(app, false);
                try {
                    Api.call(app, "PATCH", "/api/tasks/" + Uri.encode(id), "{\"location_notified\":false}",
                            Api.SHORT_TIMEOUT_MS, Api.SHORT_TIMEOUT_MS);
                    Prefs.dropLocRearm(app, id, key);
                } catch (Exception e) {
                    Log.w("Tick", "location_notified terugzetten mislukt; later opnieuw", e);
                }
            } finally {
                result.finish();
            }
        }).start();
    }
}
