package nl.detussenpartij.tick;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.location.Location;
import android.os.SystemClock;
import android.util.Log;

import com.google.android.gms.location.Geofence;
import com.google.android.gms.location.GeofenceStatusCodes;
import com.google.android.gms.location.GeofencingEvent;

import org.json.JSONArray;
import org.json.JSONObject;
import nl.detussenpartij.tick.core.sync.Aftermath;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Een geofence ging af: toon de melding (één keer per plek) en meld het aan de server. */
public class GeofenceReceiver extends BroadcastReceiver {
    /** Na zoveel ms niets meer doorgeven; LocationSync probeert de rest na de volgende sync opnieuw. */
    private static final long PATCH_BUDGET_MS = 7_000;
    /** Zo lang mag de verse controle bij de server duren (in de oude app: 3 s verbinden plus 3 s lezen). */
    private static final long FRESH_TIMEOUT_MS = 6_000;

    @Override
    public void onReceive(Context context, Intent intent) {
        GeofencingEvent event = GeofencingEvent.fromIntent(intent);
        if (event == null) return;
        if (event.hasError()) {
            Log.w("Tick", "Geofence-fout: " + GeofenceStatusCodes.getStatusCodeString(event.getErrorCode()));
            Prefs.log(context.getApplicationContext(), GeoLog.eventError(System.currentTimeMillis(), event.getErrorCode()));
            // Locatie is uitgezet: Play-diensten hebben alle geofences weggegooid. Signature wissen,
            // zodat de volgende refresh (of het openen van de app) ze opnieuw zet.
            if (event.getErrorCode() == GeofenceStatusCodes.GEOFENCE_NOT_AVAILABLE) {
                Prefs.setGeoSig(context.getApplicationContext(), null);
            }
            return;
        }
        List<Geofence> triggered = event.getTriggeringGeofences();
        if (triggered == null || triggered.isEmpty()) return;
        final Context app = context.getApplicationContext();
        final boolean exit = event.getGeofenceTransition() == Geofence.GEOFENCE_TRANSITION_EXIT;
        final List<String> requestIds = new ArrayList<>();
        for (Geofence g : triggered) requestIds.add(g.getRequestId());
        // Waar je was toen hij afging (mag ontbreken): alleen voor de meting van hoe laat de melding kwam.
        final Location fix = event.getTriggeringLocation();
        Prefs.log(app, GeoLog.event(System.currentTimeMillis(), exit, requestIds.size()));

        // De beslissing pas op de achtergrond: eerst kort bij de server navragen of de taak nog open is.
        // Een tik in een melding hoeft daar niet op te wachten (Aftermath).
        final PendingResult result = goAsync();
        Aftermath.receive(app, result::finish, LegacyTasks.pin(app, () -> handle(app, requestIds, exit, fix, false)));
    }

    /** Een geofence en het vangnet tegelijk: één van beide beslist, zodat er geen dubbele melding komt. */
    private static final Object LOCK = new Object();

    /**
     * Toont de meldingen voor deze request-ids (als ze nog moeten) en meldt ze aan de server. Blokkeert (netwerk).
     * net: de aankomst kwam van het vangnet (SafetyNet) in plaats van Android; dan geen meting, want die zou zeggen
     * hoe laat Android meldt. Geeft het aantal getoonde meldingen.
     */
    static int handle(Context app, List<String> requestIds, boolean exit, Location fix, boolean net) {
        synchronized (LOCK) {
            return handleLocked(app, requestIds, exit, fix, net);
        }
    }

    private static int handleLocked(Context app, List<String> requestIds, boolean exit, Location fix, boolean net) {
        // De functie plekmeldingen staat uit: een geofence die nog nakwam, geeft geen melding meer.
        if (!Features.on(app, Features.PLACES)) return 0;
        long start = SystemClock.elapsedRealtime();
        LegacyTasks data = LegacyTasks.of(app);
        JSONArray tasks = fresh(data);
        JSONObject pending = data.pending();
        JSONObject fired = Prefs.locFired(app);
        Map<String, String> notified = new HashMap<>();
        List<String> done = new ArrayList<>();
        for (String rid : requestIds) {
            String id = GeoPlan.taskId(rid);
            // Twee plekken van dezelfde taak tegelijk (cirkels die overlappen): één melding is genoeg.
            if (notified.containsKey(id)) {
                done.add(rid);
                continue;
            }
            NotifyDecision.Result r = NotifyDecision.decide(tasks, id, GeoPlan.fenceKey(rid), exit, fired, pending);
            if (r != NotifyDecision.Result.MELDEN) {
                Log.i("Tick", "Geen locatiemelding voor " + id + ": " + r);
                JSONObject t = NotifyDecision.find(tasks, id);
                // Een taak die er niet (meer) is, heeft geen titel; die regel helpt wel bij het nagaan.
                Prefs.log(app, GeoLog.decide(System.currentTimeMillis(), t == null ? "" : t.optString("title"), r.name(), net));
                continue;
            }
            JSONObject task = NotifyDecision.find(tasks, id);
            JSONObject loc = task.optJSONObject("location");
            // De plek die afging (bij meerdere plekken een van de extra); de key is die van de hele taak.
            JSONObject place = GeoPlan.place(loc, GeoPlan.placeIndex(rid));
            // Onderweg vergrote cirkel: je bent er nog niet, maar bijna.
            boolean road = !exit && !GeoPlan.roadMode(rid).isEmpty();
            boolean shown = Notify.location(app, id, GeoPlan.key(loc), NotifyDecision.occurrence(tasks, task), task.optString("title"),
                    app.getString(exit ? R.string.nat_loc_left : road ? R.string.nat_loc_almost : R.string.nat_loc_arrived, place.optString("name")));
            if (!shown) {
                // Meldingen staan uit: de herinnering niet stilletjes opmaken.
                Log.w("Tick", "Locatiemelding niet getoond: meldingen staan uit");
                Prefs.log(app, GeoLog.decide(System.currentTimeMillis(), task.optString("title"), GeoLog.OFF, net));
                continue;
            }
            notified.put(id, GeoPlan.key(loc));
            done.add(rid);
            Prefs.log(app, GeoLog.decide(System.currentTimeMillis(), task.optString("title"), GeoLog.SHOWN, net));
            if (!net) measure(app, exit, rid, place, fix);
        }
        if (notified.isEmpty()) return 0;
        Prefs.markLocFired(app, notified);
        Prefs.dropNetOutside(app, notified.keySet());
        // Alleen deze taken zijn klaar, met al hun plekken; de rest blijft gewoon staan.
        Set<String> gone = new LinkedHashSet<>(done);
        Set<String> registered = Prefs.geoIds(app);
        if (registered != null) gone.addAll(GeoPlan.ofTasks(registered, notified.keySet()));
        Geo.removeFired(app, new ArrayList<>(gone));

        for (String id : notified.keySet()) {
            if (SystemClock.elapsedRealtime() - start > PATCH_BUDGET_MS) break;
            // Via de wachtrij van de gegevenslaag: die brengt het bij de server, nu of zodra er verbinding is. Lukt
            // bewaren niet, dan probeert LocationSync het later opnieuw (locFired onthoudt het).
            if (data.locationNotified(id, true)) Prefs.markLocSynced(app, id);
            else Log.w("Tick", "location_notified doorgeven mislukt");
        }
        return notified.size();
    }

    /**
     * Legt vast hoe ver je van het midden was (van de plek die afging). Een fout hierin mag de melding en de PATCH
     * nooit tegenhouden.
     */
    private static void measure(Context app, boolean exit, String rid, JSONObject loc, Location fix) {
        try {
            double radius = loc.optDouble("radius");
            // Soort en gebruikte straal uit de request-id: de stand onderweg kan al voorbij zijn als Android meldt.
            float road = GeoPlan.roadRadius(rid);
            double used = Float.isNaN(road) ? radius : road;
            JSONObject m = ArrivalStats.fromFix(System.currentTimeMillis(), exit, GeoPlan.roadMode(rid), loc.optDouble("lat"),
                    loc.optDouble("lng"), radius, used,
                    fix == null ? null : fix.getLatitude(), fix == null ? null : fix.getLongitude(),
                    fix != null && fix.hasSpeed() ? (double) fix.getSpeed() : null,
                    fix != null && fix.hasAccuracy() ? (double) fix.getAccuracy() : null,
                    fix == null ? null : fix.getTime());
            if (m != null) Prefs.addArrival(app, m);
        } catch (Exception e) {
            Log.w("Tick", "Meting van locatiemelding mislukt", e);
        }
    }

    /**
     * De open taken vers van de server (één ronde van de sync voor alle geofences samen). Lukt dat niet op tijd
     * (offline, time-out), dan de taken zoals de telefoon ze had.
     */
    private static JSONArray fresh(LegacyTasks data) {
        try {
            return new JSONArray(data.fresh(FRESH_TIMEOUT_MS));
        } catch (Exception e) {
            return new JSONArray();
        }
    }
}
