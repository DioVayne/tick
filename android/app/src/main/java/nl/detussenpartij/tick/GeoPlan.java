package nl.detussenpartij.tick;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Welke taken een geofence krijgen. Puur Java, zodat het zonder toestel te testen is.
 * Een taak kan meerdere plekken hebben (location.more): elke plek krijgt een eigen geofence, en de eerste die afgaat
 * geeft de ene melding voor de hele taak (daarna gaan de andere van die taak weg).
 */
final class GeoPlan {
    /** Android staat maximaal 100 geofences per app toe. */
    static final int MAX = 100;

    /** Zo lang mag een request-id bij Play-diensten zijn. */
    static final int MAX_ID = 100;
    /** Zo lang mag een taak-id zijn: dan past de langste request-id met een korte key (zie requestId) altijd. Een UUID is 36. */
    static final int MAX_TASK_ID = 55;

    /**
     * Zo vaak worden alle geofences volledig opnieuw aangemeld, ook als de app denkt dat ze er nog staan: Play-diensten
     * kunnen ze kwijtraken (een update, locatie even uit) zonder dat de app dat hoort.
     */
    static final long FULL_EVERY_MS = 24L * 60 * 60 * 1000;

    /** Moeten alle geofences nu volledig opnieuw aangemeld worden? Ook als de klok terugsprong. */
    static boolean fullDue(long lastFullAt, long now) {
        return now - lastFullAt >= FULL_EVERY_MS || now < lastFullAt;
    }

    static final class Fence {
        final String id, title, name, key;
        /** Welke plek van de taak: 0 = de eerste (location zelf), 1.. = location.more[idx - 1]. */
        final int idx;
        final double lat, lng;
        /** Straal van de geofence: de ingestelde, of onderweg de vergrote. */
        final float radius;
        final boolean exit;
        /** "car" of "bike" als de cirkel onderweg vergroot is, anders "". */
        final String mode;
        /**
         * condall: een aankomst na de poort van "Pas als alles klopt", met initial trigger (je bent er al).
         * Alleen de eerste keer na de poort (zie dropUsedInitial): bij opnieuw zetten (melding weggeveegd, dagelijkse
         * volledige aanmelding, herstart) niet, anders gaat hij meteen weer af terwijl je er nog bent.
         */
        boolean initial;
        /** condall: key van de plek plus de poort (ms) zolang de poort open is, anders null. */
        String gateMark;

        Fence(String id, String title, String name, String key, double lat, double lng, float radius, boolean exit, String mode) {
            this(id, 0, title, name, key, lat, lng, radius, exit, mode);
        }

        Fence(String id, int idx, String title, String name, String key, double lat, double lng, float radius, boolean exit, String mode) {
            this.id = id;
            this.idx = idx;
            this.key = key;
            this.title = title;
            this.name = name;
            this.lat = lat;
            this.lng = lng;
            this.radius = radius;
            this.exit = exit;
            this.mode = mode;
        }

        /** Taak-id, met "/idx" erachter voor een extra plek (zo heeft de eerste plek het oude formaat). */
        String fid() {
            return GeoPlan.fid(id, idx);
        }
    }

    static String fid(String id, int idx) {
        return idx == 0 ? id : id + "/" + idx;
    }

    /**
     * Herkent de plek(ken) van een taak: verandert er een, dan mag dezelfde taak opnieuw een melding geven. Met een
     * plek de leesbare vorm van altijd (zodat bestaande geofences en meldingen blijven kloppen); met meer plekken een
     * korte hash over allemaal. In een te lange request-id komt ook die van één plek als hash (zie requestId).
     */
    static String key(JSONObject location) {
        String one = location.optDouble("lat") + "|" + location.optDouble("lng") + "|"
                + location.optDouble("radius") + "|" + trigger(location);
        List<JSONObject> all = places(location);
        if (all.size() == 1) return one;
        StringBuilder sb = new StringBuilder(one);
        for (int i = 1; i < all.size(); i++) {
            JSONObject m = all.get(i);
            sb.append(';').append(m.optDouble("lat")).append('|').append(m.optDouble("lng")).append('|').append(m.optDouble("radius"));
        }
        return "m" + fnv64(sb.toString());
    }

    /** FNV-1a (64 bit) als 16 hex-tekens: kort, stabiel, en zonder '#', '@' of '/' (die scheiden de request-id). */
    static String fnv64(String s) {
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < s.length(); i++) {
            h ^= s.charAt(i);
            h *= 0x100000001b3L;
        }
        String hex = Long.toHexString(h);
        return "0000000000000000".substring(hex.length()) + hex;
    }

    /** Alle plekken van een taak, de eerste voorop (location zelf, dan location.more). Een kapotte extra plek telt niet. */
    static List<JSONObject> places(JSONObject location) {
        List<JSONObject> out = new ArrayList<>();
        out.add(location);
        JSONArray more = location.optJSONArray("more");
        for (int i = 0; more != null && i < more.length(); i++) {
            JSONObject m = more.optJSONObject(i);
            if (m != null && m.has("lat") && m.has("lng") && m.has("radius")) out.add(m);
        }
        return out;
    }

    /** Kan Android deze plek bewaken? Buiten deze grenzen weigert de geofence-bouwer hem. */
    static boolean valid(JSONObject place) {
        double lat = place.optDouble("lat"), lng = place.optDouble("lng");
        float radius = (float) place.optDouble("radius");
        // NaN (ontbreekt of geen getal) valt overal buiten.
        return lat >= -90 && lat <= 90 && lng >= -180 && lng <= 180 && radius > 0 && radius <= Float.MAX_VALUE;
    }

    /** Plek nummer idx van een taak (0 = de eerste), of de eerste als die er niet (meer) is. */
    static JSONObject place(JSONObject location, int idx) {
        List<JSONObject> all = places(location);
        return idx >= 0 && idx < all.size() ? all.get(idx) : location;
    }

    static boolean isExit(JSONObject location) {
        return "exit".equals(trigger(location));
    }

    private static String trigger(JSONObject location) {
        return "exit".equals(location.optString("trigger")) ? "exit" : "enter";
    }

    /**
     * Open taken met een plek waarvoor nog geen melding is geweest, in lijstvolgorde en hooguit max stuks.
     * fired: taak-id -> key van de plek die al afging (lokaal, nog niet per se op de server bekend).
     */
    static List<Fence> select(JSONArray tasks, JSONObject fired, int max) {
        return select(tasks, fired, max, Collections.emptyMap(), "");
    }

    /**
     * Zelfde, maar onderweg: roadRadii (taak-id -> straal) vergroot aankomstcirkels (alleen als groter dan ingesteld),
     * met mode "car" of "bike". Vertrekcirkels blijven altijd zoals ingesteld.
     */
    static List<Fence> select(JSONArray tasks, JSONObject fired, int max, Map<String, Float> roadRadii, String mode) {
        return plan(tasks, fired, max, roadRadii, mode).fences;
    }

    /** De gekozen geofences, en hoeveel taken met een plek er niet meer bij pasten. */
    static final class Plan {
        final List<Fence> fences = new ArrayList<>();
        /** Taken met een plek die nog moet afgaan, maar waarvoor geen ruimte meer was (boven max). */
        int skipped;
    }

    /**
     * Zie select. Een taak krijgt al zijn plekken of geen: past hij niet meer, dan telt hij als overgeslagen en kan een
     * latere taak met minder plekken er nog wel bij. roadRadii is per geofence (Fence.fid).
     */
    static Plan plan(JSONArray tasks, JSONObject fired, int max, Map<String, Float> roadRadii, String mode) {
        return plan(tasks, fired, max, roadRadii, mode, System.currentTimeMillis());
    }

    /** Zie plan; now is voor de condall (de poort van "Pas als alles klopt"). */
    static Plan plan(JSONArray tasks, JSONObject fired, int max, Map<String, Float> roadRadii, String mode, long now) {
        Plan p = new Plan();
        List<Fence> out = p.fences;
        for (int i = 0; i < tasks.length(); i++) {
            JSONObject t = tasks.optJSONObject(i);
            if (t == null || t.optBoolean("done") || t.optBoolean("location_notified")) continue;
            JSONObject loc = t.optJSONObject("location");
            if (loc == null) continue;
            if (CondAll.waiting(t, now)) continue; // condall: de plek pas na de tijd bewaken
            String id = t.optString("id");
            String key = key(loc);
            if (id.isEmpty() || id.length() > MAX_TASK_ID || key.equals(fired.optString(id, null))) continue;
            boolean exit = isExit(loc);
            List<JSONObject> all = places(loc);
            // Een plek die niet kan, telt niet mee en houdt de andere niet tegen.
            int usable = 0;
            for (JSONObject pl : all) if (valid(pl)) usable++;
            if (out.size() + usable > max) {
                p.skipped++;
                continue;
            }
            for (int idx = 0; idx < all.size(); idx++) {
                JSONObject pl = all.get(idx);
                if (!valid(pl)) continue;
                float radius = (float) pl.optDouble("radius");
                Float road = exit ? null : roadRadii.get(fid(id, idx));
                boolean bigger = road != null && road > radius && mode != null && !mode.isEmpty();
                Fence f = new Fence(id, idx, t.optString("title"), pl.optString("name"), key, pl.optDouble("lat"),
                        pl.optDouble("lng"), bigger ? road : radius, exit, bigger ? mode : "");
                f.initial = !exit && CondAll.open(t, now); // condall
                f.gateMark = f.initial ? key + "|" + CondAll.gate(t) : null; // condall
                out.add(f);
            }
        }
        return p;
    }

    /**
     * condall: zet initial uit voor de geofences van een taak waarvoor de initial trigger al gebruikt is,
     * voor dezelfde plek en dezelfde poort. used: taak-id -> gateMark (Prefs.condInitial). Een nieuwe poort (een
     * herhaling, een nieuwe trigger) of een andere plek krijgt hem weer.
     */
    static void dropUsedInitial(List<Fence> fences, JSONObject used) {
        for (Fence f : fences) {
            if (f.initial && f.gateMark != null && f.gateMark.equals(used.optString(f.id, null))) f.initial = false;
        }
    }

    /**
     * condall: used plus de geofences die net met initial trigger geregistreerd zijn. Taken die niet meer
     * in de lijst staan gaan eruit (bij een lege lijst niet: dat kan een kapotte cache zijn).
     */
    static JSONObject markInitial(JSONObject used, Collection<Fence> registered, JSONArray tasks) {
        Set<String> present = new HashSet<>();
        for (int i = 0; i < tasks.length(); i++) {
            JSONObject t = tasks.optJSONObject(i);
            if (t != null) present.add(t.optString("id"));
        }
        JSONObject out = new JSONObject();
        try {
            for (Iterator<String> it = used.keys(); it.hasNext(); ) {
                String id = it.next();
                if (present.isEmpty() || present.contains(id)) out.put(id, used.optString(id));
            }
            for (Fence f : registered) if (f.initial && f.gateMark != null) out.put(f.id, f.gateMark);
        } catch (JSONException e) {
            // put met een String-sleutel en -waarde gooit niet
        }
        return out;
    }

    /** Gelijk voor dezelfde set geofences, ongeacht de volgorde; anders moet er opnieuw geregistreerd worden. */
    static String signature(List<Fence> fences) {
        TreeMap<String, String> sorted = new TreeMap<>();
        for (Fence f : fences) sorted.put(f.fid(), f.lat + "|" + f.lng + "|" + f.radius + "|" + (f.exit ? "exit" : "enter")
                + (f.mode.isEmpty() ? "" : "|" + f.mode));
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : sorted.entrySet()) sb.append(e.getKey()).append('=').append(e.getValue()).append(';');
        return sb.toString();
    }

    /**
     * Request-id van de geofence, hooguit MAX_ID tekens:
     *
     *   taak-id "#" key ["/" idx] ["@" soort ":" straal]
     *
     * - key: GeoPlan.key van de plek(ken) van de taak. Zo weet de GeofenceReceiver bij welke plek de geofence hoorde, ook
     *   als de taak intussen een andere plek heeft. Zou het geheel langer dan MAX_ID worden, dan staat hier shortKey(key)
     *   ("s" plus 16 hex-tekens). Vergelijk daarom altijd met sameKey, nooit met equals.
     * - "/idx": alleen bij een extra plek (1..).
     * - "@soort:straal": alleen als de cirkel onderweg vergroot is, zodat de melding dat ook weet als de stand al voorbij
     *   is (Android meldt vaak pas na het uitstappen).
     *
     * Een id dat past, is hetzelfde als in oudere versies (tot en met 1.15.23): na een update staan die geofences er nog,
     * en zo hoeven ze niet weg en melden ze niet dubbel. Nog ouder is een id met alleen het taak-id.
     */
    static String requestId(Fence f) {
        String tail = (f.idx == 0 ? "" : "/" + f.idx) + (f.mode.isEmpty() ? "" : "@" + f.mode + ":" + f.radius);
        String full = f.id + "#" + f.key + tail;
        return full.length() <= MAX_ID ? full : f.id + "#" + shortKey(f.key) + tail;
    }

    /** De key voor in een te lange request-id: hooguit 17 tekens. Een key die al zo kort is, blijft zoals hij is. */
    static String shortKey(String key) {
        return key.length() <= 17 ? key : "s" + fnv64(key);
    }

    /** Hoort de key uit een request-id (fenceKey, lang of kort) bij deze GeoPlan.key? */
    static boolean sameKey(String fenceKey, String key) {
        return fenceKey.equals(key) || fenceKey.equals(shortKey(key));
    }

    /** Taak, plek en key van een request-id, gelijk voor de lange en de korte vorm; zonder het onderweg-deel. */
    private static String samePlace(String requestId) {
        String key = fenceKey(requestId);
        return key == null ? requestId : taskId(requestId) + "#" + shortKey(key) + "/" + placeIndex(requestId);
    }

    /** Taak-id uit een request-id; een geofence van een oudere versie heeft alleen het taak-id. */
    static String taskId(String requestId) {
        int i = requestId.lastIndexOf('#');
        return i < 0 ? requestId : requestId.substring(0, i);
    }

    /**
     * Key van de plek uit een request-id, of null als die er niet in staat. Een key bevat zelf nooit '#', '@' of '/'.
     */
    static String fenceKey(String requestId) {
        String rest = keyPart(requestId);
        if (rest == null) return null;
        int slash = rest.indexOf('/');
        return slash < 0 ? rest : rest.substring(0, slash);
    }

    /** Welke plek van de taak bij deze request-id hoort (0 = de eerste, ook bij een oudere geofence). */
    static int placeIndex(String requestId) {
        String rest = keyPart(requestId);
        int slash = rest == null ? -1 : rest.indexOf('/');
        if (slash < 0) return 0;
        try {
            return Integer.parseInt(rest.substring(slash + 1));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Alles tussen '#' en '@': de key, en bij een extra plek "/idx". */
    private static String keyPart(String requestId) {
        int i = requestId.lastIndexOf('#');
        if (i < 0) return null;
        String rest = requestId.substring(i + 1);
        int at = rest.indexOf('@');
        return at < 0 ? rest : rest.substring(0, at);
    }

    /** De geregistreerde request-ids van deze taken: na een melding gaan ook de andere plekken van de taak weg. */
    static List<String> ofTasks(Collection<String> registered, Collection<String> taskIds) {
        List<String> out = new ArrayList<>();
        for (String rid : registered) if (taskIds.contains(taskId(rid))) out.add(rid);
        return out;
    }

    /** "car" of "bike" als de geofence onderweg vergroot was, anders "". */
    static String roadMode(String requestId) {
        String road = roadPart(requestId);
        if (road == null) return "";
        int colon = road.indexOf(':');
        return colon < 0 ? "" : road.substring(0, colon);
    }

    /** De vergrote straal uit de request-id, of NaN als hij niet vergroot was. */
    static float roadRadius(String requestId) {
        String road = roadPart(requestId);
        if (road == null) return Float.NaN;
        try {
            return Float.parseFloat(road.substring(road.indexOf(':') + 1));
        } catch (Exception e) {
            return Float.NaN;
        }
    }

    /** De request-id zonder het onderweg-deel ("@soort:straal"): taak, plek en key, los van de straal. */
    static String placeId(String requestId) {
        int i = requestId.lastIndexOf('#');
        int at = i < 0 ? -1 : requestId.indexOf('@', i);
        return at < 0 ? requestId : requestId.substring(0, at);
    }

    private static String roadPart(String requestId) {
        int i = requestId.lastIndexOf('#');
        int at = i < 0 ? -1 : requestId.indexOf('@', i);
        return at < 0 ? null : requestId.substring(at + 1);
    }

    /** Wat er bij Play-diensten moet veranderen om van de geregistreerde request-ids naar deze geofences te gaan. */
    static final class Diff {
        /** Request-ids die weg moeten. */
        final List<String> remove = new ArrayList<>();
        /** Nieuwe geofences, zonder initiële trigger (sta je er al, dan pas bij de volgende keer). */
        final List<Fence> add = new ArrayList<>();
        /**
         * Aankomstcirkels die een geregistreerde cirkel van dezelfde plek vervangen, met een andere straal: terug naar
         * normaal (uitgestapt), groter (gaan rijden) of opnieuw gemeten onderweg. Met initiële trigger: sta je er al
         * binnen, dan meldt Android dat meteen. Zonder zou er nooit een aankomst komen (een geofence meldt alleen een
         * overgang), en een nog niet afgeleverde melding van de oude cirkel is met het weghalen ook weg.
         */
        final List<Fence> addArrived = new ArrayList<>();
    }

    /**
     * Alleen wat veranderd is: ongewijzigde geofences blijven staan, zodat een aankomst of vertrek die Play-diensten
     * nog niet afgeleverd hebben niet verloren gaat bij het opnieuw registreren.
     */
    static Diff diff(Collection<String> registered, List<Fence> fences) {
        Diff d = new Diff();
        Set<String> wanted = new HashSet<>();
        for (Fence f : fences) wanted.add(requestId(f));
        Set<String> wasRoad = new HashSet<>();
        Set<String> wasPlace = new HashSet<>();
        for (String rid : registered) {
            if (!wanted.contains(rid)) d.remove.add(rid);
            if (!roadMode(rid).isEmpty()) wasRoad.add(taskId(rid));
            wasPlace.add(samePlace(rid));
        }
        for (Fence f : fences) {
            String rid = requestId(f);
            if (registered.contains(rid)) continue;
            // Zelfde plek, andere straal (onderweg vergroot, opnieuw gemeten of weer normaal): met initiële trigger.
            boolean resized = !f.exit && wasPlace.contains(samePlace(rid));
            if (!f.exit && f.mode.isEmpty() && wasRoad.contains(f.id) || resized || f.initial) d.addArrived.add(f); // f.initial: condall
            else d.add.add(f);
        }
        return d;
    }

    /** Signature na het weghalen van de geofences van deze taken, zonder de rest opnieuw te registreren. */
    static String signatureWithout(String signature, Collection<String> taskIds) {
        StringBuilder sb = new StringBuilder();
        for (String part : signature.split(";")) {
            if (part.isEmpty()) continue;
            int eq = part.lastIndexOf('=');
            String fid = eq < 0 ? "" : part.substring(0, eq);
            int slash = fid.indexOf('/');
            if (eq >= 0 && taskIds.contains(slash < 0 ? fid : fid.substring(0, slash))) continue;
            sb.append(part).append(';');
        }
        return sb.toString();
    }

    private GeoPlan() {}
}
