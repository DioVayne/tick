package nl.detussenpartij.tick;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class Sync {
    /** Zo lang blijft een afgevinkte taak zichtbaar (doorgestreept) en kun je hem nog terugzetten. */
    static final long UNDO_WINDOW_MS = PendingDecision.UNDO_WINDOW_MS;

    /**
     * Verzoeken die de server iets laten wijzigen (de wachtrij, Outbox) gaan een voor een: zo komt Ongedaan maken nooit
     * voor het afvinken aan, en een afvinktik op een offline toegevoegde taak nooit voor het toevoegen.
     */
    static final Object NET = new Object();

    /**
     * Hoeveel keer er in dit proces is afgevinkt of teruggezet, alleen binnen synchronized (Prefs.class). Een lijst van de
     * server die voor de laatste tik is aangevraagd, weet daar niet van en wordt niet bewaard (saveServerList); na elke
     * tik volgt een verversing (AfterTap).
     */
    private static long taps;

    static long taps() {
        synchronized (Prefs.class) {
            return taps;
        }
    }

    static void tapped() {
        synchronized (Prefs.class) {
            taps++;
        }
    }

    /** Haalt de lijst op (blokkeert, dus niet op de hoofdthread), bewaart hem en ververst de widgets. */
    static void refresh(Context c) {
        refresh(c, false, true);
    }

    /**
     * Eerst de wachtrij versturen (force: ook wat nog even zou wachten, omdat de gebruiker erom vroeg), dan de lijst
     * ophalen. scheduleFlush: blijft er iets in de wachtrij, dan een job plannen die het opnieuw probeert (false in die
     * job zelf: een nieuwe job met hetzelfde id zou hem stoppen).
     */
    static void refresh(Context c, boolean force, boolean scheduleFlush) {
        long seen = taps(); // voor het versturen: een tik van hierna gaat misschien niet meer mee
        if (!Prefs.token(c).isEmpty()) {
            flush(c, force);
            if (scheduleFlush) scheduleFlush(c);
        }
        try {
            long fetchedFrom = System.currentTimeMillis();
            String token = Prefs.token(c);
            String json = Api.call(c, "GET", "/api/tasks", null);
            Map<String, JSONObject> open = new HashMap<>();
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) open.put(arr.getJSONObject(i).optString("id"), arr.getJSONObject(i));

            JSONObject pending = Prefs.pending(c);
            JSONObject remindThen = Prefs.pendingRemind(c);
            long now = System.currentTimeMillis();
            Iterator<String> keys = pending.keys();
            Map<String, Long> drop = new HashMap<>();
            // Een afvinktik die nog in de wachtrij staat: de taak blijft verborgen tot de server hem heeft.
            Set<String> queued = Outbox.doneIds(Prefs.outbox(c));
            while (keys.hasNext()) {
                String id = keys.next();
                if (queued.contains(id)) continue;
                JSONObject t = open.get(id);
                String then = remindThen.has(id) ? remindThen.optString(id) : null;
                if (PendingDecision.clear(t != null, now - pending.optLong(id), then, remindAt(t))) drop.put(id, pending.optLong(id));
            }
            for (String id : drop.keySet()) pending.remove(id);
            // Eerst weggeveegde meldingen: die zetten location_notified in arr (en de cache) terug op false.
            if (retryRearm(c, arr, pending)) json = arr.toString();
            synchronized (Prefs.class) {
                // Intussen uitgelogd of iemand anders gekoppeld: dit zijn niet meer de taken van deze telefoon. Of
                // intussen afgevinkt of teruggezet: dan ververst AfterTap zo weer. Een tik verdwijnt pas uit pending
                // samen met het bewaren van de lijst, anders stond de taak even weer open.
                if (!saveServerList(c, json, token, seen)) json = null;
                else if (!drop.isEmpty()) forget(c, drop);
            }
            if (json == null) {
                TaskWidgetProvider.updateAll(c);
                return;
            }
            Notify.sweep(c, new JSONArray(Prefs.cache(c)), fetchedFrom);
            Prefs.setSyncError(c, null);
            Prefs.setLastSync(c, System.currentTimeMillis());
            retryLocationNotified(c, arr, fetchedFrom);
            // Alles opnieuw aanmelden als Android de plekken kwijt kan zijn: na "Gedwongen stoppen" (de PendingIntent
            // is weg) en eens per dag, want Play-diensten kunnen ze ook kwijtraken zonder dat de app dat hoort.
            String why = GeoLog.Why.CHANGED;
            if (Geo.permitted(c)) {
                if (!Geo.intentAlive(c)) why = GeoLog.Why.LOST;
                else if (GeoPlan.fullDue(Prefs.geoFullAt(c), System.currentTimeMillis())) why = GeoLog.Why.DAILY;
            }
            // Intussen uitgelogd: de plekken zijn net weggehaald en mogen niet terugkomen.
            if (!token.equals(Prefs.token(c))) return;
            Geo.apply(c, arr, !why.isEmpty(), why);
            DeviceStatus.report(c);
            PhoneCal.sync(c); // Q-64: agenda's van deze telefoon naar Tick (slikt zijn eigen fouten)
            WidgetLists.sync(c, arr); // een lijst die anders is gaan heten (slikt zijn eigen fouten)
        } catch (Exception e) {
            Log.w("Tick", "Verversen mislukt", e);
            // Zonder sleutel toont de widget daar al een melding over. Geen verbinding alleen als de gebruiker erom
            // vroeg: met de batterijbesparing aan heeft de app op de achtergrond nooit netwerk, en de telefoon wel. Wacht er een
            // wijziging of is het langer dan een uur stil, dan zegt de widget dat al.
            boolean quiet = !force && isOffline(e);
            if (!Prefs.token(c).isEmpty() && !quiet) Prefs.setSyncError(c, c.getString(R.string.sync_failed, errorText(c, e)), isOffline(e));
        }
        TaskWidgetProvider.updateAll(c);
    }

    /**
     * Bewaart de lijst van de server als cache, maar net afgevinkte taken (nog in het ongedaan-venster) blijven zoals
     * en waar ze stonden, zodat de widget niet onder je vinger verschuift. Zie UndoPlan.merge. Hetzelfde voor een taak
     * waarvan Ongedaan maken nog in de wachtrij staat: anders stond een herhalende taak op de volgende keer, noemde een
     * nieuwe tik die, en sloeg de server hem over.
     * token: de sleutel waarmee json is opgehaald. Geldt die niet meer (uitgelogd, iemand anders gekoppeld), dan bewaart
     * dit niets en geeft het false: de widget toont nooit de taken van wie er was. Hetzelfde als er sinds het aanvragen
     * is afgevinkt of teruggezet; seen: taps() van voor het aanvragen.
     */
    static boolean saveServerList(Context c, String json, String token, long seen) {
        try {
            java.util.Set<String> held = UndoPlan.held(Prefs.pending(c), System.currentTimeMillis());
            held.addAll(Outbox.reopenIds(Prefs.outbox(c)));
            if (!held.isEmpty()) {
                json = UndoPlan.merge(new JSONArray(Prefs.cache(c)), new JSONArray(json), held).toString();
            }
        } catch (Exception e) {
            Log.w("Tick", "Vasthouden van afgevinkte taken mislukt", e);
        }
        try {
            // Offline toegevoegde taken die de server nog niet kent, blijven zichtbaar.
            JSONArray ops = Prefs.outbox(c);
            if (ops.length() > 0) json = Outbox.withLocal(new JSONArray(json), ops).toString();
        } catch (Exception e) {
            Log.w("Tick", "Toegevoegde taken uit de wachtrij tonen mislukt", e);
        }
        synchronized (Prefs.class) { // wipeAccountData heeft hetzelfde slot
            if (!token.equals(Prefs.token(c)) || taps != seen) return false;
            Prefs.setCache(c, json);
        }
        return true;
    }

    /** Haalt afvinktikken (id -> moment) uit pending, behalve als dezelfde taak intussen opnieuw is afgevinkt. */
    private static void forget(Context c, Map<String, Long> ticks) {
        synchronized (Prefs.class) {
            JSONObject pending = Prefs.pending(c);
            JSONObject remind = Prefs.pendingRemind(c);
            for (Map.Entry<String, Long> e : ticks.entrySet()) {
                if (pending.optLong(e.getKey()) != e.getValue()) continue;
                pending.remove(e.getKey());
                remind.remove(e.getKey());
            }
            Prefs.setPending(c, pending);
            Prefs.setPendingRemind(c, remind);
        }
    }

    /** Zet een wijziging in de wachtrij; een job vangt hem op als de app stopt voordat hij weg is. */
    static void enqueue(Context c, JSONObject op) {
        synchronized (Prefs.class) {
            JSONArray ops = Prefs.outbox(c);
            Outbox.add(ops, op);
            Prefs.setOutbox(c, ops);
        }
        queued(c);
    }

    /** Er staat iets nieuws in de wachtrij: een job vangt het op als de app stopt voordat het weg is. */
    static void queued(Context c) {
        SyncJob.flushLater(c, 60_000);
    }

    /**
     * Verstuurt de wachtrij, item voor item in volgorde (blokkeert). Stopt bij geen verbinding; een serverfout laat
     * alleen die taak wachten, net als een antwoord dat niet van Tick is; een afwijzing door Tick (4xx) gooit het item
     * weg, met een korte melding in de widget. false: er was geen verbinding.
     */
    static boolean flush(Context c, boolean force) {
        return flush(c, force ? Outbox.Push.ALL : Outbox.Push.DUE);
    }

    static boolean flush(Context c, Outbox.Push push) {
        synchronized (NET) {
            Set<String> skip = new HashSet<>();
            while (!Prefs.token(c).isEmpty()) {
                JSONObject op;
                synchronized (Prefs.class) {
                    JSONArray ops = Prefs.outbox(c);
                    op = Outbox.next(ops, System.currentTimeMillis(), push, skip);
                    if (op == null) break;
                    Outbox.markSending(ops, op.optString("k"), true);
                    Prefs.setOutbox(c, ops);
                }
                String id = op.optString("id");
                String res = null;
                String refusal = "";
                long wait = 0;
                int code;
                try {
                    // `sent`: de klok nu, zodat de server `at` kan omrekenen als die ernaast zit (nieuwste wint).
                    res = Api.call(c, "POST", Outbox.path(op, Uri.encode(id)), TickBody.withSent(op.optString("body"), System.currentTimeMillis()));
                    code = 200;
                } catch (IOException e) {
                    code = Outbox.httpCode(e.getMessage());
                    if (e instanceof Api.HttpException) {
                        refusal = ((Api.HttpException) e).body;
                        wait = ((Api.HttpException) e).retryAfter;
                    }
                    Log.w("Tick", "Wachtrij: " + op.optString("op") + " " + id + " mislukt", e);
                }
                Outbox.Outcome outcome = Outbox.outcome(code, refusal);
                List<JSONObject> removed;
                boolean gaveUp;
                synchronized (Prefs.class) {
                    JSONArray ops = Prefs.outbox(c);
                    gaveUp = Outbox.giveUp(ops, op.optString("k"), code, refusal, System.currentTimeMillis())
                            && outcome == Outbox.Outcome.RETRY;
                    if (gaveUp) outcome = Outbox.Outcome.DROPPED;
                    removed = Outbox.settle(ops, op.optString("k"), outcome, System.currentTimeMillis(), Outbox.asked(code, wait));
                    Prefs.setOutbox(c, ops);
                }
                if (outcome == Outbox.Outcome.SENT) {
                    sent(c, op, res);
                } else if (outcome == Outbox.Outcome.DROPPED) {
                    String note = dropped(c, removed, code);
                    // Na een dag proberen kijkt niemand meer naar de widget: dan ook een melding, met de titel.
                    if (gaveUp && !note.isEmpty()) Notify.notSaved(c, id, note);
                } else if (outcome == Outbox.Outcome.RETRY) {
                    skip.add(id);
                } else {
                    return outcome != Outbox.Outcome.OFFLINE; // geen verbinding, of de sleutel geldt niet meer
                }
            }
        }
        return true;
    }

    /** Plant de job die de wachtrij later opnieuw probeert, of haalt hem weg als de wachtrij leeg is. */
    static void scheduleFlush(Context c) {
        long now = System.currentTimeMillis();
        long due = Outbox.nextDue(Prefs.outbox(c), now);
        if (due < 0 || Prefs.token(c).isEmpty()) SyncJob.cancelFlush(c);
        else SyncJob.flushLater(c, due - now);
    }

    /** De server heeft een item: een toegevoegde taak meteen vervangen door die van de server. */
    private static void sent(Context c, JSONObject op, String res) {
        if (!Outbox.CREATE.equals(op.optString("op")) || res == null) return;
        try {
            JSONObject task = new JSONObject(res);
            if (!op.optString("id").equals(task.optString("id"))) return;
            synchronized (Prefs.class) { // uitloggen heeft hetzelfde slot: de lijst mag daarna niet terugkomen
                Prefs.setCache(c, Outbox.replace(new JSONArray(Prefs.cache(c)), task).toString());
            }
        } catch (Exception e) {
            Log.w("Tick", "Toegevoegde taak bijwerken mislukt", e);
        }
    }

    /**
     * De server wees items af (taak weg, niet meer gedeeld, ongeldig): niet opnieuw proberen. Een afgevinkte taak staat
     * weer zoals de server hem heeft, een toegevoegde verdwijnt, en de widget zegt het even. Geeft die tekst terug.
     */
    private static String dropped(Context c, List<JSONObject> removed, int code) {
        if (removed.isEmpty()) return "";
        // Weg of niet meer gedeeld: dat zeggen, in plaats van een statuscode.
        String reason = code == 403 || code == 404 ? c.getString(R.string.outbox_gone)
                : c.getString(R.string.error_server, String.valueOf(code));
        JSONObject pending = Prefs.pending(c);
        Map<String, Long> refused = new HashMap<>();
        for (JSONObject op : removed) {
            String id = op.optString("id");
            String kind = op.optString("op");
            if (Outbox.DONE.equals(kind) && pending.optLong(id) == op.optLong("at")) {
                refused.put(id, op.optLong("at"));
                Notify.doneFailed(c, id, reason);
            } else if (Outbox.CREATE.equals(kind)) {
                try {
                    synchronized (Prefs.class) { // als in sent
                        Prefs.setCache(c, Outbox.without(new JSONArray(Prefs.cache(c)), id).toString());
                    }
                } catch (Exception ignored) {
                    // kapotte cache: de volgende verversing zet hem goed
                }
            }
        }
        if (!refused.isEmpty()) forget(c, refused);
        String title = removed.get(0).optString("title");
        String note = c.getString(R.string.outbox_dropped, title, reason);
        Prefs.setOutboxNote(c, note, System.currentTimeMillis());
        Log.w("Tick", "Wachtrij: " + removed.size() + " wijziging(en) afgewezen (HTTP " + code + ")");
        return note;
    }

    /**
     * Locatiemeldingen die getoond zijn maar die de server nog niet kent: PATCH opnieuw proberen.
     * Is de taak weg, gewijzigd van plek of al gemeld op de server, dan hoeft de app het niet meer te onthouden.
     * Kende de server de melding al vóór deze GET en staat location_notified toch weer op false, dan is dezelfde
     * plek opnieuw gezet: dan ook vergeten, zodat hij weer kan afgaan.
     */
    private static void retryLocationNotified(Context c, JSONArray arr, long fetchedFrom) {
        JSONObject fired = Prefs.locFired(c);
        if (fired.length() == 0) return;
        JSONObject synced = Prefs.locSynced(c);
        Map<String, JSONObject> byId = new HashMap<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject t = arr.optJSONObject(i);
            if (t != null) byId.put(t.optString("id"), t);
        }
        Map<String, String> drop = new HashMap<>();
        Iterator<String> ids = fired.keys();
        while (ids.hasNext()) {
            String id = ids.next();
            JSONObject t = byId.get(id);
            JSONObject loc = t == null ? null : t.optJSONObject("location");
            boolean waiting = t != null && !t.optBoolean("done") && loc != null
                    && GeoPlan.key(loc).equals(fired.optString(id)) && !t.optBoolean("location_notified")
                    && !(synced.has(id) && synced.optLong(id) < fetchedFrom);
            if (!waiting) {
                drop.put(id, fired.optString(id));
                continue;
            }
            try {
                Api.call(c, "PATCH", "/api/tasks/" + Uri.encode(id), "{\"location_notified\":true}");
                Prefs.markLocSynced(c, id);
            } catch (Exception e) {
                Log.w("Tick", "location_notified opnieuw doorgeven mislukt", e);
            }
        }
        // Alleen weghalen wat er nog zo staat: de GeofenceReceiver kan intussen een nieuwe melding gezet hebben.
        if (!drop.isEmpty()) Prefs.dropLocFired(c, drop);
    }

    /**
     * Weggeveegde locatiemeldingen die de server nog als gemeld kent: PATCH false opnieuw proberen. Is de plek intussen
     * opnieuw afgegaan (locFired heeft dezelfde key weer), de taak af of weg, of de plek veranderd, dan vergeten.
     * Geeft true als arr is aangepast (location_notified terug op false), zodat de geofence meteen weer staat.
     */
    private static boolean retryRearm(Context c, JSONArray arr, JSONObject pending) {
        JSONObject rearm = Prefs.locRearm(c);
        if (rearm.length() == 0) return false;
        JSONObject fired = Prefs.locFired(c);
        boolean changed = false;
        Iterator<String> ids = rearm.keys();
        Map<String, String> drop = new HashMap<>();
        while (ids.hasNext()) {
            String id = ids.next();
            String key = rearm.optString(id);
            JSONObject t = NotifyDecision.find(arr, id);
            if (key.equals(fired.optString(id, null))
                    || RearmDecision.decide(arr, id, key, pending) != RearmDecision.Result.REARM
                    || !t.optBoolean("location_notified")) {
                drop.put(id, key);
                continue;
            }
            try {
                Api.call(c, "PATCH", "/api/tasks/" + Uri.encode(id), "{\"location_notified\":false}");
                t.put("location_notified", false);
                changed = true;
                drop.put(id, key);
            } catch (Exception e) {
                Log.w("Tick", "location_notified terugzetten opnieuw mislukt", e);
            }
        }
        for (Map.Entry<String, String> e : drop.entrySet()) Prefs.dropLocRearm(c, e.getKey(), e.getValue());
        return changed;
    }

    /** remind_at van een taak, of "" als hij er geen heeft (of de taak onbekend is). */
    static String remindAt(JSONObject t) {
        return t == null || t.isNull("remind_at") ? "" : t.optString("remind_at", "");
    }

    /** Korte, leesbare reden voor in de widget of een Toast. */
    static String errorText(Context c, Exception e) {
        if (!isOffline(e)) return c.getString(R.string.error_server, e.getMessage().substring(5));
        return c.getString(R.string.error_offline);
    }

    /** Geen verbinding (of geen leesbaar antwoord), tegenover een HTTP-fout van de server ("HTTP 503"). */
    static boolean isOffline(Exception e) {
        String msg = e.getMessage();
        return !(e instanceof IOException && msg != null && msg.startsWith("HTTP "));
    }

    private Sync() {}
}
