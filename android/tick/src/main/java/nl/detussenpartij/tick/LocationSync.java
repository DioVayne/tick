package nl.detussenpartij.tick;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Wat er na elke geslaagde sync met de plekken gebeurt: het locatiedeel van Sync.refresh uit de oude app, regel voor
 * regel. Daar haalde Sync zelf de lijst op en deed dan dit; hier doet :core de sync en roept deze klasse daarna aan
 * (SyncHooks.afterSync, zie LegacyLocation). De taken komen uit de gegevenslaag en wat de server moet weten
 * (location_notified) gaat via haar wachtrij.
 */
final class LocationSync {
    /** Eén tegelijk: twee rondes vlak na elkaar mogen elkaars werk niet doorkruisen. */
    private static final Object LOCK = new Object();

    /**
     * Na een geslaagde ronde van de sync. startedAt: het moment (ms) waarop die ronde begon. Blokkeert (database, en
     * voor de apparaatstatus soms het netwerk): niet op de hoofdthread.
     */
    static void afterSync(Context c, long startedAt) {
        final Context app = c.getApplicationContext();
        synchronized (LOCK) {
            try {
                Notify.sweep(app);
            } catch (Exception e) {
                Log.w("Tick", "Oude locatiemeldingen opruimen mislukt", e);
            }
            // Staat de functie plekmeldingen uit, dan gebeurt er met de plekken niets (de geofences zijn bij het
            // uitzetten weggehaald); de apparaatstatus zegt dan "locatie uit".
            if (Features.on(app, Features.PLACES)) {
                try {
                    places(app, startedAt);
                } catch (Exception e) {
                    Log.w("Tick", "Plekken bijwerken na de sync mislukt", e);
                }
            }
            try {
                DeviceStatus.report(app);
            } catch (Exception e) {
                Log.w("Tick", "Apparaatstatus melden mislukt", e);
            }
        }
    }

    private static void places(Context app, long startedAt) throws Exception {
        LegacyTasks data = LegacyTasks.of(app);
        JSONArray arr = new JSONArray(data.cache());
        // Eerst weggeveegde meldingen: die zetten location_notified in arr (en op de telefoon) terug op false.
        retryRearm(app, data, arr);
        retryLocationNotified(app, data, arr, startedAt);
        // Alles opnieuw aanmelden als Android de plekken kwijt kan zijn: na "Gedwongen stoppen" (de PendingIntent
        // is weg) en eens per dag, want Play-diensten kunnen ze ook kwijtraken zonder dat de app dat hoort.
        String why = GeoLog.Why.CHANGED;
        if (Geo.permitted(app)) {
            if (!Geo.intentAlive(app)) why = GeoLog.Why.LOST;
            else if (GeoPlan.fullDue(Prefs.geoFullAt(app), System.currentTimeMillis())) why = GeoLog.Why.DAILY;
        }
        Geo.applyAndWait(app, arr, !why.isEmpty(), why);
    }

    /**
     * Locatiemeldingen die getoond zijn maar die nog niet doorgegeven konden worden: opnieuw proberen.
     * Is de taak weg, gewijzigd van plek of al gemeld, dan hoeft de app het niet meer te onthouden.
     * Was de melding al vóór deze ronde doorgegeven en staat location_notified toch weer op false, dan is dezelfde
     * plek opnieuw gezet: dan ook vergeten, zodat hij weer kan afgaan.
     */
    private static void retryLocationNotified(Context c, LegacyTasks data, JSONArray arr, long fetchedFrom) {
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
            if (data.locationNotified(id, true)) Prefs.markLocSynced(c, id);
            else Log.w("Tick", "location_notified opnieuw doorgeven mislukt");
        }
        // Alleen weghalen wat er nog zo staat: de GeofenceReceiver kan intussen een nieuwe melding gezet hebben.
        if (!drop.isEmpty()) Prefs.dropLocFired(c, drop);
    }

    /**
     * Weggeveegde locatiemeldingen die nog als gemeld te boek staan: location_notified opnieuw terugzetten. Is de plek
     * intussen opnieuw afgegaan (locFired heeft dezelfde key weer), de taak af of weg, of de plek veranderd, dan vergeten.
     * Geeft true als arr is aangepast (location_notified terug op false), zodat de geofence meteen weer staat.
     */
    private static boolean retryRearm(Context c, LegacyTasks data, JSONArray arr) {
        JSONObject rearm = Prefs.locRearm(c);
        if (rearm.length() == 0) return false;
        JSONObject fired = Prefs.locFired(c);
        JSONObject pending = data.pending();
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
                if (!data.locationNotified(id, false)) throw new IllegalStateException("niet bewaard");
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

    private LocationSync() {}
}
