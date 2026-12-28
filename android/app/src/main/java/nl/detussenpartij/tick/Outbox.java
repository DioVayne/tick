package nl.detussenpartij.tick;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Wachtrij van wijzigingen uit de widget en de snelle-taak-popup (afvinken, ongedaan maken, toevoegen), zonder Android,
 * zodat het testbaar is. De app bewaart eerst lokaal (Prefs "outbox", een JSON-array in volgorde) en stuurt later
 * (Sync.flush); zo werkt de widget ook offline.
 *
 * Een item: {k: eigen sleutel, op: done|reopen|create, id: taak-id, body: JSON-tekst voor de server,
 * at: moment van de tik (done/reopen) of van toevoegen, q: moment in de wachtrij, title: voor een melding,
 * tries: mislukte pogingen, next: niet voor dit moment opnieuw (ms), sending: nu onderweg,
 * refused/refusedAt: hoe vaak en sinds wanneer een fout zonder sleutel hem afwees (giveUp),
 * task: (alleen create) de taak zoals de widget hem toont tot de server hem kent}.
 *
 * Dubbel versturen kan geen kwaad: afvinken en ongedaan maken dragen een actie-id (TickBody) en een herhalende taak de
 * keer (`occurrence`); toevoegen draagt een eigen uuid als `id`, en POST /api/tasks geeft bij een bekend id de bestaande
 * taak terug. Daarom is het tijdelijke id van een offline toegevoegde taak meteen ook zijn echte id.
 */
final class Outbox {
    static final String DONE = "done";
    static final String REOPEN = "reopen";
    static final String CREATE = "create";

    /** Eerste wachttijd na een mislukte poging; daarna steeds twee keer zo lang. */
    static final long BACKOFF_MS = 30_000;
    /** Geen verbinding: hooguit zo lang wachten, zodat het snel weer gaat als het netwerk terug is. */
    static final long MAX_OFFLINE_BACKOFF_MS = 5 * 60_000;
    /** Serverfout (5xx, 408, 425, 429) of een antwoord dat niet van Tick is: hooguit zo lang wachten. */
    static final long MAX_SERVER_BACKOFF_MS = 60 * 60_000;
    /** Een wijziging die zo lang in de wachtrij staat (of al eens mislukte), noemt de widget. */
    static final long QUIET_MS = 15_000;
    /** Zo lang toont de widget dat een wijziging niet kon (de server wees hem af). */
    static final long NOTE_MS = 5 * 60_000;
    /** Een afwijzing die van een oudere Tick kan zijn: pas opgeven na zoveel keer en zo lang (giveUp). */
    static final int GIVE_UP_TRIES = 8;
    static final long GIVE_UP_MS = 24 * 60 * 60_000;

    /** Wat er na een verzoek met een item gebeurt. */
    enum Outcome {
        /** De server heeft hem (2xx): weg uit de wachtrij. */
        SENT,
        /** Serverfout, te druk of een antwoord dat niet van Tick is: later opnieuw, met een langere wachttijd. */
        RETRY,
        /** Geen verbinding: later opnieuw, en nu niet verder proberen. */
        OFFLINE,
        /** Tick wijst hem af (4xx met zijn foutsleutel: weg, geen toegang, ongeldig): niet opnieuw, de rest van deze taak ook niet. */
        DROPPED,
        /** De sleutel geldt niet meer (401): de app vergeet het account, dus ook deze wachtrij. */
        STOP
    }

    static JSONObject op(String kind, String id, String body, long at, long now, String title, JSONObject task) {
        JSONObject o = new JSONObject();
        try {
            o.put("k", kind + ":" + id + ":" + at + ":" + now);
            o.put("op", kind);
            o.put("id", id);
            o.put("body", body == null ? "{}" : body);
            o.put("at", at);
            o.put("q", now);
            o.put("title", title == null ? "" : title);
            o.put("tries", 0);
            o.put("next", 0);
            if (task != null) o.put("task", task);
        } catch (Exception ignored) {
            // put met een geldige sleutel faalt niet
        }
        return o;
    }

    /** Achteraan in de wachtrij. */
    static void add(JSONArray ops, JSONObject op) {
        ops.put(op);
    }

    /**
     * Ongedaan maken van een afvinktik die nog niet weg is: haalt hem uit de wachtrij en geeft true; dan hoeft de server
     * niets te horen. False als hij al verstuurd is, nu onderweg is, of al eens geprobeerd zonder antwoord (`tries`: geen
     * verbinding, time-out of serverfout; de server kan hem dan toch verwerkt hebben): dan moet er een reopen achteraan.
     * Het afvinken blijft dan in de wachtrij staan en gaat eerst; de reopen met hetzelfde actie-id draait het terug.
     */
    static boolean cancelDone(JSONArray ops, String id, long tickedAt) {
        for (int i = ops.length() - 1; i >= 0; i--) {
            JSONObject o = ops.optJSONObject(i);
            if (o == null || !DONE.equals(o.optString("op")) || !id.equals(o.optString("id"))) continue;
            if (o.optLong("at") != tickedAt || o.optBoolean("sending") || o.optInt("tries") > 0) return false;
            ops.remove(i);
            return true;
        }
        return false;
    }

    /** Wat er mee mag van wat nog even zou wachten (`next`). Een wachttijd die de server vroeg (`until`) geldt altijd. */
    enum Push {
        /** Niets: alleen wat aan de beurt is. */
        DUE,
        /** Wat wacht omdat er geen verbinding was: job 4, die een netwerk krijgt dat de app zelf niet had. */
        OFFLINE,
        /** Alles: de gebruiker deed net iets of vroeg erom. */
        ALL
    }

    static JSONObject next(JSONArray ops, long now, boolean force, Set<String> skip) {
        return next(ops, now, force ? Push.ALL : Push.DUE, skip);
    }

    /**
     * Het volgende item om te versturen, of null. Per taak in volgorde: zolang een eerder item van dezelfde taak nog
     * staat (of in `skip` zit, omdat het net mislukte), komt een later item van die taak niet aan de beurt. Een item
     * dat nog moet wachten (next) slaat de wachtrij over, tenzij push anders zegt.
     * Een subtaak (create met parent_id, uit ingesproken taken) wacht ook op zijn hoofdtaak als die nog in de wachtrij
     * staat: de server kent de hoofdtaak anders nog niet.
     */
    static JSONObject next(JSONArray ops, long now, Push push, Set<String> skip) {
        Set<String> blocked = new HashSet<>(skip);
        Set<String> earlier = new HashSet<>();
        for (int i = 0; i < ops.length(); i++) {
            JSONObject o = ops.optJSONObject(i);
            if (o == null) continue;
            String id = o.optString("id");
            String parent = parentOf(o);
            earlier.add(id);
            if (blocked.contains(id) || (parent != null && earlier.contains(parent))) {
                blocked.add(id);
                continue;
            }
            boolean waits = dueAt(o, now) > now;
            boolean may = push == Push.ALL || (push == Push.OFFLINE && !o.optBoolean("server"));
            if (waits && (!may || o.optLong("until") > now)) {
                blocked.add(id);
                continue;
            }
            return o;
        }
        return null;
    }

    /**
     * Het moment waarop een item weer mag. Verder weg dan de langste wachttijd kan alleen als de klok is teruggezet: dan
     * nu, anders zou hij op de oude tijd wachten.
     */
    private static long dueAt(JSONObject o, long now) {
        long next = o.optLong("next");
        return next - now > MAX_SERVER_BACKOFF_MS ? 0 : next;
    }

    static void markSending(JSONArray ops, String key, boolean sending) {
        JSONObject o = find(ops, key);
        if (o == null) return;
        try {
            o.put("sending", sending);
        } catch (Exception ignored) {
        }
    }

    /** POST-pad voor een item. */
    static String path(JSONObject op, String encodedId) {
        String kind = op.optString("op");
        if (CREATE.equals(kind)) return "/api/tasks";
        return "/api/tasks/" + encodedId + "/" + (REOPEN.equals(kind) ? "reopen" : "done");
    }

    /** De HTTP-status uit de foutmelding van Api.call ("HTTP 404"), of -1 als er geen antwoord kwam. */
    static int httpCode(String message) {
        if (message == null || !message.startsWith("HTTP ")) return -1;
        try {
            return Integer.parseInt(message.substring(5).trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * Uitkomst bij een HTTP-status (2xx is gelukt; -1 is geen verbinding) en het antwoord erbij. Alleen een 4xx met een
     * foutsleutel van Tick is een antwoord van Tick; elke andere (Cloudflare, een proxy, een omleiding) komt van iets
     * ertussen, en dan blijft de wijziging staan.
     */
    static Outcome outcome(int code, String body) {
        if (code >= 200 && code < 300) return Outcome.SENT;
        if (code < 0) return Outcome.OFFLINE;
        if (code < 400 || later(code) || !Api.saysTick(body)) return Outcome.RETRY;
        return code == 401 ? Outcome.STOP : Outcome.DROPPED;
    }

    private static boolean later(int code) {
        return code == 408 || code == 425 || code == 429 || code >= 500;
    }

    /**
     * Een oudere Tick wijst af zonder foutsleutel. Zo'n afwijzing (en alleen die) telt, zodat de app niet eeuwig blijft
     * proberen: true na GIVE_UP_TRIES keer in minstens GIVE_UP_MS. Een webpagina als antwoord telt nooit.
     */
    static boolean giveUp(JSONArray ops, String key, int code, String body, long now) {
        JSONObject o = find(ops, key);
        if (o == null || code < 400 || code == 401 || later(code) || !Api.saysOldTick(body)) return false;
        int n = o.optInt("refused") + 1;
        long since = o.optLong("refusedAt", now);
        try {
            o.put("refused", n);
            o.put("refusedAt", since);
        } catch (Exception ignored) {
        }
        return n >= GIVE_UP_TRIES && now - since >= GIVE_UP_MS;
    }

    /** Wachttijd na `tries` mislukte pogingen. */
    static long backoff(int tries, Outcome o) {
        long max = o == Outcome.OFFLINE ? MAX_OFFLINE_BACKOFF_MS : MAX_SERVER_BACKOFF_MS;
        int n = Math.max(0, Math.min(tries - 1, 20));
        return Math.min(max, BACKOFF_MS << n);
    }

    /**
     * Verwerkt de uitkomst van het item met sleutel `key` in de wachtrij. Geeft de items terug die eruit gingen: bij
     * SENT dat item, bij DROPPED dat item en alle latere van dezelfde taak (een afvinktik op een taak die niet aangemaakt
     * kon worden, of een reopen op een taak die weg is, heeft geen zin meer).
     */
    static List<JSONObject> settle(JSONArray ops, String key, Outcome o, long now) {
        return settle(ops, key, o, now, 0);
    }

    /**
     * Zo lang (ms) wil de server dat we wachten, hooguit een uur; 0 als hij niets vroeg. Een 429 zonder Retry-After vraagt
     * ook om wachten: dan de eerste wachttijd.
     */
    static long asked(int code, long retryAfter) {
        return Math.min(MAX_SERVER_BACKOFF_MS, retryAfter > 0 ? retryAfter : code == 429 ? BACKOFF_MS : 0);
    }

    /** asked: zie asked. */
    static List<JSONObject> settle(JSONArray ops, String key, Outcome o, long now, long asked) {
        List<JSONObject> removed = new ArrayList<>();
        int at = indexOf(ops, key);
        if (at < 0) return removed;
        JSONObject op = ops.optJSONObject(at);
        switch (o) {
            case SENT:
                ops.remove(at);
                removed.add(op);
                break;
            case DROPPED:
                String id = op.optString("id");
                for (int i = ops.length() - 1; i >= at; i--) {
                    JSONObject x = ops.optJSONObject(i);
                    // Ook de subtaken van een hoofdtaak die niet aangemaakt kon worden: die zouden toch afgewezen worden.
                    if (x != null && (id.equals(x.optString("id")) || id.equals(parentOf(x)))) {
                        ops.remove(i);
                        removed.add(0, x);
                    }
                }
                break;
            case RETRY:
            case OFFLINE:
                try {
                    int tries = op.optInt("tries") + 1;
                    op.put("tries", tries);
                    op.put("next", now + Math.max(asked, backoff(tries, o)));
                    op.put("server", o == Outcome.RETRY);
                    op.put("until", asked > 0 ? now + asked : 0);
                    op.put("sending", false);
                } catch (Exception ignored) {
                }
                break;
            default:
                try {
                    op.put("sending", false);
                } catch (Exception ignored) {
                }
        }
        return removed;
    }

    /**
     * Hoeveel wijzigingen de widget als wachtend noemt: alle, zodra er één al eens mislukte of langer dan QUIET_MS
     * staat; anders 0 (dan gaat het gewoon even en hoeft er niets te staan).
     */
    static int waiting(JSONArray ops, long now) {
        for (int i = 0; i < ops.length(); i++) {
            JSONObject o = ops.optJSONObject(i);
            if (o != null && (o.optInt("tries") > 0 || now - o.optLong("q") > QUIET_MS)) return ops.length();
        }
        return 0;
    }

    /** Wanneer er weer iets te versturen valt: de vroegste `next` van het eerste item per taak (0 = nu), of -1 als leeg. */
    static long nextDue(JSONArray ops, long now) {
        Set<String> seen = new HashSet<>();
        long best = -1;
        for (int i = 0; i < ops.length(); i++) {
            JSONObject o = ops.optJSONObject(i);
            if (o == null) continue;
            String parent = parentOf(o);
            // Een subtaak achter zijn hoofdtaak telt niet: die gaat pas als de hoofdtaak weg is.
            if (!seen.add(o.optString("id")) || (parent != null && seen.contains(parent))) continue;
            long n = dueAt(o, now);
            if (best < 0 || n < best) best = n;
        }
        return best;
    }

    /** Taken met een afvinktik in de wachtrij: Sync laat die in Prefs.pending staan (dus verborgen) tot hij weg is. */
    static Set<String> doneIds(JSONArray ops) {
        return ids(ops, DONE);
    }

    /**
     * Taken met een Ongedaan maken in de wachtrij. De server heeft ze dan nog afgevinkt (een herhalende al op de volgende
     * keer), dus blijven ze zoals de telefoon ze heeft (Sync.saveServerList).
     */
    static Set<String> reopenIds(JSONArray ops) {
        return ids(ops, REOPEN);
    }

    private static Set<String> ids(JSONArray ops, String kind) {
        Set<String> out = new HashSet<>();
        for (int i = 0; i < ops.length(); i++) {
            JSONObject o = ops.optJSONObject(i);
            if (o != null && kind.equals(o.optString("op"))) out.add(o.optString("id"));
        }
        return out;
    }

    /**
     * De lijst, met de taken uit de wachtrij die de server nog niet kent erbij: bovenaan na de vastgezette, net waar de
     * server een nieuwe taak zet (de nieuwste eerst). Een taak die er al in staat, blijft zoals hij is.
     */
    static JSONArray withLocal(JSONArray list, JSONArray ops) {
        List<JSONObject> out = new ArrayList<>();
        Set<String> present = new HashSet<>();
        for (int i = 0; i < list.length(); i++) {
            JSONObject t = list.optJSONObject(i);
            if (t == null) continue;
            out.add(t);
            present.add(t.optString("id"));
        }
        for (int i = 0; i < ops.length(); i++) {
            JSONObject o = ops.optJSONObject(i);
            if (o == null || !CREATE.equals(o.optString("op"))) continue;
            JSONObject task = o.optJSONObject("task");
            if (task == null || !present.add(o.optString("id"))) continue;
            int at = 0;
            while (at < out.size() && out.get(at).optBoolean("pinned") && out.get(at).isNull("parent_id")) at++;
            out.add(at, task);
        }
        JSONArray arr = new JSONArray();
        for (JSONObject t : out) arr.put(t);
        return arr;
    }

    /** De lijst met `task` (van de server) in plaats van de taak met hetzelfde id; zonder die taak: ongewijzigd. */
    static JSONArray replace(JSONArray list, JSONObject task) {
        String id = task.optString("id");
        JSONArray arr = new JSONArray();
        for (int i = 0; i < list.length(); i++) {
            JSONObject t = list.optJSONObject(i);
            arr.put(t != null && id.equals(t.optString("id")) ? task : t);
        }
        return arr;
    }

    /** De lijst zonder de taak met dit id (een toegevoegde taak die de server afwees). */
    static JSONArray without(JSONArray list, String id) {
        JSONArray arr = new JSONArray();
        for (int i = 0; i < list.length(); i++) {
            JSONObject t = list.optJSONObject(i);
            if (t != null && !id.equals(t.optString("id"))) arr.put(t);
        }
        return arr;
    }

    /** De hoofdtaak van een create voor een subtaak (body.parent_id), anders null. */
    static String parentOf(JSONObject op) {
        if (!CREATE.equals(op.optString("op"))) return null;
        try {
            String p = new JSONObject(op.optString("body", "{}")).optString("parent_id", "");
            return p.isEmpty() || "null".equals(p) ? null : p;
        } catch (Exception e) {
            return null;
        }
    }

    private static JSONObject find(JSONArray ops, String key) {
        int i = indexOf(ops, key);
        return i < 0 ? null : ops.optJSONObject(i);
    }

    private static int indexOf(JSONArray ops, String key) {
        for (int i = 0; i < ops.length(); i++) {
            JSONObject o = ops.optJSONObject(i);
            if (o != null && key.equals(o.optString("k"))) return i;
        }
        return -1;
    }

    private Outbox() {}
}
