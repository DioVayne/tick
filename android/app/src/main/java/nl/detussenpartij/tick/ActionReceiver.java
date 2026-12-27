package nl.detussenpartij.tick;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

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
    /** Bij "Afvinken" in een locatiemelding: de keer van een herhalende taak waar de melding over ging. */
    static final String EXTRA_OCCURRENCE = "occurrence";
    /** "Afvinken" in een locatiemelding. */
    static final String EXTRA_FROM_NOTIFICATION = "fromNotification";

    /**
     * Tik op het bolletje: de taak wordt direct doorgestreept getoond, met Ongedaan maken, en gaat in de wachtrij
     * (Outbox), die meteen verstuurd wordt. Zonder verbinding blijft hij daar staan tot er weer netwerk is; de widget
     * houdt de taak zolang verborgen. De rij blijft UndoPlan.UNDO_WINDOW_MS op zijn plek; daarna verdwijnt hij. Een
     * tweede tik op het bolletje doet niets: terugzetten gaat alleen met de knop.
     */
    @Override
    public void onReceive(Context context, Intent intent) {
        if (ACTION_DISMISSED.equals(intent.getAction())) {
            dismissed(context, intent);
            return;
        }
        if (ACTION_UNDO.equals(intent.getAction())) {
            undo(context, intent);
            return;
        }
        if (!ACTION_DONE.equals(intent.getAction())) return;
        final String id = intent.getStringExtra(EXTRA_ID);
        if (id == null || id.isEmpty()) return;
        final Context app = context.getApplicationContext();

        final String occurrence = intent.getStringExtra(EXTRA_OCCURRENCE);
        if (NotifyDecision.turnPassed(cached(app, id), occurrence)) {
            // De melding ging over een keer die al voorbij is (elders afgevinkt): niet de volgende keer afvinken.
            Notify.cancel(app, id);
            return;
        }

        final JSONObject pending = Prefs.pending(app);
        if (!UndoPlan.tick(pending, id)) return; // al afgevinkt en onderweg (of nog in het venster)
        // Het moment van de afvinktik: daaruit volgt het actie-id dat ongedaan maken weer noemt.
        final long now = System.currentTimeMillis();
        try {
            pending.put(id, now);
        } catch (Exception e) {
            return;
        }
        Prefs.setPending(app, pending);
        // remind_at bij de tik onthouden: een herhalende taak blijft open op de server, maar met een nieuwe remind_at.
        JSONObject remind = Prefs.pendingRemind(app);
        String body = "{}";
        String title = "";
        try {
            JSONObject task = NotifyDecision.find(new JSONArray(Prefs.cache(app)), id);
            if (task != null) remind.put(id, Sync.remindAt(task));
            else remind.remove(id);
            if (task != null) title = task.optString("title");
            // De keer die de widget (of de melding) toonde gaat mee: is de taak elders al doorgeschoven, dan doet de server niets.
            body = TickBody.done(task, now, occurrence);
        } catch (Exception e) {
            remind.remove(id);
        }
        Prefs.setPendingRemind(app, remind);
        Sync.enqueue(app, Outbox.op(Outbox.DONE, id, body, now, now, title, null));
        // Bewaard, dus de locatiemelding mag weg (ook bij afvinken in de widget). Wijst de server het later af, dan
        // komt er een melding dat het mislukt is (Notify.doneFailed via Sync).
        Notify.cancel(app, id);
        TaskWidgetProvider.updateAll(app); // direct zichtbaar, zonder netwerk

        final long started = SystemClock.elapsedRealtime();
        final PendingResult result = goAsync();
        new Thread(() -> WidgetDraw.afterHold(app, now)).start(); // ruim binnen het venster hieronder klaar
        new Thread(() -> {
            try {
                Sync.flush(app, true);
                // Na het venster de rij weghalen: TaskListService laat hem pas vallen als de lijst opnieuw gebouwd wordt.
                long wait = now + UndoPlan.UNDO_WINDOW_MS - System.currentTimeMillis();
                if (wait > 0) Thread.sleep(wait + 100);
                TaskWidgetProvider.updateAll(app);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                refreshWithin(app, started);
                result.finish();
            }
        }).start();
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
     * terug (bij een herhalende taak: terug naar de keer van voor het doorschuiven).
     */
    private void undo(Context context, Intent intent) {
        final String id = intent.getStringExtra(EXTRA_ID);
        if (id == null || id.isEmpty()) return;
        final Context app = context.getApplicationContext();
        final long rowAt = intent.getLongExtra(EXTRA_TICKED_AT, 0);
        final long now = System.currentTimeMillis();
        JSONObject pending = Prefs.pending(app);
        final long tickedAt = UndoPlan.undo(pending, id, rowAt, now);
        if (tickedAt == 0) {
            if (rowAt > 0 && now - rowAt > UndoPlan.UNDO_WINDOW_MS + UndoPlan.UNDO_GRACE_MS) {
                toast(app, app.getString(R.string.undo_too_late));
            }
            return;
        }
        pending.remove(id);
        Prefs.setPending(app, pending);
        JSONObject remind = Prefs.pendingRemind(app);
        remind.remove(id);
        Prefs.setPendingRemind(app, remind);
        final boolean cancelled;
        synchronized (Prefs.class) {
            JSONArray ops = Prefs.outbox(app);
            cancelled = Outbox.cancelDone(ops, id, tickedAt);
            if (cancelled) Prefs.setOutbox(app, ops);
        }
        if (!cancelled) {
            JSONObject task = null;
            try {
                task = NotifyDecision.find(new JSONArray(Prefs.cache(app)), id);
            } catch (Exception ignored) {
                // geen titel; alleen voor een eventuele melding
            }
            Sync.enqueue(app, Outbox.op(Outbox.REOPEN, id, TickBody.reopen(tickedAt, now), tickedAt, now,
                    task == null ? "" : task.optString("title"), null));
        }
        TaskWidgetProvider.updateAll(app); // direct weer open, zonder netwerk
        final long started = SystemClock.elapsedRealtime();
        final PendingResult result = goAsync();
        final Thread hold = new Thread(() -> WidgetDraw.afterHold(app, now));
        hold.start();
        new Thread(() -> {
            try {
                if (cancelled) return; // de server wist nog van niets
                // Na een eventueel lopend afvinkverzoek (Sync.NET); was dat nog niet weg, dan doet dit op de server niets.
                Sync.flush(app, true);
                refreshWithin(app, started);
            } finally {
                try {
                    hold.join(); // hooguit een paar seconden (WidgetDraw)
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                result.finish();
            }
        }).start();
    }

    /**
     * Verversen binnen de broadcast als daar nog tijd voor is (Android breekt hem na een minuut af; wachten op een traag
     * afvinkverzoek en de server kosten samen soms veel), anders direct de widget bijwerken en verversen via een job.
     */
    private static void refreshWithin(Context app, long started) {
        if (SystemClock.elapsedRealtime() - started < 30_000) {
            Sync.refresh(app);
        } else {
            TaskWidgetProvider.updateAll(app);
            SyncJob.syncSoon(app, null, null, 0);
        }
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
