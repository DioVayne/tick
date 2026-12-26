package nl.detussenpartij.tick;

import android.Manifest;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Looper;
import android.util.Log;

import com.google.android.gms.location.Geofence;
import com.google.android.gms.location.GeofenceStatusCodes;
import com.google.android.gms.location.GeofencingClient;
import com.google.android.gms.location.GeofencingRequest;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;

import java.util.function.Supplier;
import nl.detussenpartij.tick.core.account.SessionMark;
import org.json.JSONArray;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Zet de geofences voor taken met een plek (via Google Play-diensten). */
final class Geo {
    /** Fijne locatie en achtergrondlocatie ("Altijd toestaan"); zonder die twee werkt geofencing niet. */
    static boolean permitted(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                && c.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    /** Toestemming is er en de functie plekmeldingen staat aan (Features): alleen dan staan er geofences. */
    static boolean active(Context c) {
        return permitted(c) && Features.on(c, Features.PLACES);
    }

    /** In tests: een eigen GeofencingClient, zodat het zetten en weghalen zonder Play-diensten na te gaan is. */
    static volatile GeofencingClient testClient;

    private static GeofencingClient client(Context app) {
        GeofencingClient test = testClient;
        return test != null ? test : LocationServices.getGeofencingClient(app);
    }

    /**
     * Een vraag aan Play-diensten, alleen als de login waar dit werk voor is er nog is (mark; null: werk dat aan geen
     * login vastzit, zoals het opruimen na uitloggen): laat werk van het vorige account mag de plekken van het volgende
     * niet weghalen of vervangen. Kort: de vraag gaat uit, op het antwoord wordt hier niet gewacht.
     */
    private static Task<Void> ours(SessionMark mark, Supplier<Task<Void>> ask) {
        if (mark == null) return ask.get();
        final List<Task<Void>> asked = new ArrayList<>();
        mark.ifLive(() -> asked.add(ask.get()));
        return asked.isEmpty() ? Tasks.forException(new IllegalStateException("login voorbij")) : asked.get(0);
    }

    /** Wat er na het antwoord gebeurt (op een thread van Android), hoort bij dezelfde login als de vraag. */
    private static void back(SessionMark mark, Runnable then) {
        if (mark == null) then.run();
        else SessionMark.runOn(mark, then);
    }

    /** Als back, voor een volgende vraag in dezelfde reeks. */
    private static Task<Void> next(SessionMark mark, Supplier<Task<Void>> then) {
        final List<Task<Void>> asked = new ArrayList<>();
        back(mark, () -> asked.add(then.get()));
        return asked.get(0);
    }

    /** Eén PendingIntent voor alle geofences; mutable, want Play-diensten vullen er de gebeurtenis in. */
    private static PendingIntent intent(Context c) {
        return PendingIntent.getBroadcast(c, 4, new Intent(c, GeofenceReceiver.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
    }

    /**
     * Na "Gedwongen stoppen" annuleert Android alle PendingIntents van de app; de geofences staan dan nog bij
     * Play-diensten, maar kunnen ons niet meer bereiken. Zonder levende PendingIntent moet alles opnieuw gezet worden.
     */
    static boolean intentAlive(Context c) {
        Context app = c.getApplicationContext();
        return PendingIntent.getBroadcast(app, 4, new Intent(app, GeofenceReceiver.class),
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_MUTABLE) != null;
    }

    static Task<Void> apply(Context c, JSONArray tasks, boolean force) {
        return apply(c, tasks, force, GeoLog.Why.START);
    }

    /**
     * Registreert de geofences opnieuw als de set veranderd is (of bij force, zoals na een herstart; why zegt waarom,
     * voor het logboek). Zonder permissie, of als de functie plekmeldingen uit staat, haalt hij alles weg (ook de
     * wekker van condall). Geeft de taak die klaar is als Android geantwoord heeft en dat bewaard is; wie een proces
     * wakker houdt (een receiver, de job) wacht daarop (await).
     *
     * Weghalen en weer zetten zijn twee stappen, en daartussen kan het proces stoppen. Daarom staat vóór het weghalen al
     * vast dat het niet meer klopt (geen signature, of HALF): de volgende keer zet dan wat er mist.
     */
    static Task<Void> apply(Context c, JSONArray tasks, boolean force, String why) {
        final Context app = c.getApplicationContext();
        final GeofencingClient client = client(app);
        final PendingIntent pi = intent(app);
        final SessionMark mark = SessionMark.pinned();
        if (!active(app)) {
            ours(mark, () -> client.removeGeofences(pi));
            Prefs.setGeoSig(app, null);
            CondAllAlarm.schedule(app, new JSONArray()); // geen taken: de wekker gaat weg
            return Tasks.forResult(null);
        }
        CondAllAlarm.schedule(app, tasks); // condall: wekker op de eerstvolgende poort
        // Onderweg (auto of fiets) zijn aankomstcirkels groter; zie Road.
        final List<GeoPlan.Fence> fences = GeoPlan.select(tasks, Prefs.locFired(app), GeoPlan.MAX, Road.radii(app), Road.activeMode(app));
        // condall: initial trigger alleen de eerste keer na de poort, niet bij opnieuw zetten.
        GeoPlan.dropUsedInitial(fences, Prefs.condInitial(app));
        final String sig = GeoPlan.signature(fences);
        if (!force && sig.equals(Prefs.geoSig(app))) return Tasks.forResult(null);
        final List<String> ids = new ArrayList<>();
        for (GeoPlan.Fence f : fences) ids.add(GeoPlan.requestId(f));

        // Is bekend wat er staat, dan alleen het verschil: ongewijzigde geofences blijven staan, zodat een nog niet
        // afgeleverde aankomst of vertrek niet verloren gaat (bijvoorbeeld bij het begin of einde van een rit).
        final Set<String> registered = Prefs.geoIds(app);
        if (!force && !Prefs.geoSig(app).isEmpty() && registered != null) {
            final GeoPlan.Diff d = GeoPlan.diff(registered, fences);
            if (!d.remove.isEmpty()) {
                List<String> left = new ArrayList<>(registered);
                left.removeAll(d.remove);
                Prefs.setGeo(app, HALF, left);
            }
            Task<Void> removed = d.remove.isEmpty() ? Tasks.forResult(null) : ours(mark, () -> client.removeGeofences(d.remove));
            return removed.continueWithTask(r -> next(mark, () -> add(app, client, pi, d.add, d.addArrived, sig, ids, null, tasks)));
        }
        final String reason = force ? why : GeoLog.Why.START;
        // condall: een aankomst net na de poort van "Pas als alles klopt" ook hier met initial trigger.
        final List<GeoPlan.Fence> plain = new ArrayList<>();
        final List<GeoPlan.Fence> initial = new ArrayList<>();
        for (GeoPlan.Fence f : fences) (f.initial ? initial : plain).add(f);
        Prefs.setGeoSig(app, null);
        return ours(mark, () -> client.removeGeofences(pi))
                .continueWithTask(r -> next(mark, () -> add(app, client, pi, plain, initial, sig, ids, reason, tasks)));
    }

    /** Signature zolang een wijziging loopt: gelijk aan geen enkele echte. Wat er dan nog staat, zeggen de geoIds. */
    private static final String HALF = "?";
    /** Zo lang (ms) wacht await hooguit op Android. */
    private static final long AWAIT_MS = 4_000;

    /**
     * Wacht tot Android de plekken gezet heeft: is de receiver eerder klaar, dan mag Android het proces stoppen en staat
     * er niets. Op de hoofdthread (daar komt het antwoord binnen) wacht hij niet.
     */
    private static void await(Task<Void> set) {
        if (Looper.myLooper() == Looper.getMainLooper()) return;
        try {
            Tasks.await(set, AWAIT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            Log.w("Tick", "Geofences: nog geen antwoord van Android", e);
        }
    }

    /**
     * Zet de geofences in wantFresh zonder initiële trigger (sta je al op de plek, dan meldt hij pas bij de volgende
     * aankomst) en die in wantArrived met (GeoPlan.Diff.addArrived). Bewaart daarna signature en request-ids.
     * fullWhy: waarom alles opnieuw aangemeld werd, of null als alleen het verschil. tasks: om een gebruikte initial
     * trigger te onthouden (condall).
     */
    private static Task<Void> add(Context app, GeofencingClient client, PendingIntent pi, List<GeoPlan.Fence> wantFresh,
                            List<GeoPlan.Fence> wantArrived, String sig, List<String> wantIds, String fullWhy, JSONArray tasks) {
        final SessionMark mark = SessionMark.pinned();
        final List<GeoPlan.Fence> fresh = accepted(wantFresh), arrived = accepted(wantArrived);
        final List<String> ids = new ArrayList<>(wantIds);
        for (List<GeoPlan.Fence> want : Arrays.asList(wantFresh, wantArrived)) {
            for (GeoPlan.Fence f : want) {
                if (fresh.contains(f) || arrived.contains(f)) continue;
                Log.w("Tick", "Geofence geweigerd, overgeslagen: " + f.fid());
                ids.remove(GeoPlan.requestId(f));
            }
        }
        try {
            Task<Void> first = fresh.isEmpty() ? Tasks.forResult(null) : ours(mark, () -> client.addGeofences(request(fresh, 0), pi));
            return first.onSuccessTask(v -> arrived.isEmpty() ? Tasks.forResult(null)
                            : ours(mark, () -> client.addGeofences(request(arrived, GeofencingRequest.INITIAL_TRIGGER_ENTER), pi)))
                    .continueWith(r -> {
                        back(mark, () -> {
                            if (!r.isSuccessful()) {
                                Exception e = r.getException();
                                Log.w("Tick", "Geofences zetten mislukt", e);
                                Prefs.setGeoSig(app, null);
                                Prefs.log(app, GeoLog.regFailed(System.currentTimeMillis(), e == null ? "" : failure(e)));
                                return;
                            }
                            int added = fresh.size() + arrived.size();
                            Log.i("Tick", "Geofences: " + ids.size() + " (nieuw " + added + ")");
                            Prefs.setGeo(app, sig, ids);
                            // condall: deze initial triggers zijn gebruikt; opnieuw zetten gaat zonder.
                            Prefs.setCondInitial(app, GeoPlan.markInitial(Prefs.condInitial(app), arrived, tasks));
                            long now = System.currentTimeMillis();
                            if (fullWhy != null) Prefs.setGeoFullAt(app, now);
                            // Per aangemelde plek de straal die Android kreeg (en of die onderweg vergroot was).
                            Prefs.log(app, GeoLog.reg(now, ids.size(), added, fullWhy != null,
                                    fullWhy == null ? GeoLog.Why.CHANGED : fullWhy, fresh, arrived));
                        });
                        return null;
                    });
        } catch (SecurityException e) {
            notSet(app, "Geen locatietoestemming voor geofences", e);
        } catch (RuntimeException e) {
            notSet(app, "Geofences zetten mislukt", e); // dit draait vanuit een listener: nooit doorgooien
        }
        return Tasks.forResult(null);
    }

    private static void notSet(Context app, String what, RuntimeException e) {
        Log.w("Tick", what, e);
        Prefs.setGeoSig(app, null);
        Prefs.log(app, GeoLog.regFailed(System.currentTimeMillis(), failure(e)));
    }

    /** Korte naam van een fout voor het logboek: de statuscode van Play-diensten, of de soort fout. */
    private static String failure(Exception e) {
        if (e instanceof com.google.android.gms.common.api.ApiException) {
            return GeofenceStatusCodes.getStatusCodeString(((com.google.android.gms.common.api.ApiException) e).getStatusCode());
        }
        return e.getClass().getSimpleName();
    }

    private static GeofencingRequest request(List<GeoPlan.Fence> fences, int initialTrigger) {
        List<Geofence> list = new ArrayList<>();
        for (GeoPlan.Fence f : fences) list.add(geofence(f));
        return new GeofencingRequest.Builder().setInitialTrigger(initialTrigger).addGeofences(list).build();
    }

    private static Geofence geofence(GeoPlan.Fence f) {
        return new Geofence.Builder()
                .setRequestId(GeoPlan.requestId(f))
                .setCircularRegion(f.lat, f.lng, f.radius)
                .setExpirationDuration(Geofence.NEVER_EXPIRE)
                .setTransitionTypes(f.exit ? Geofence.GEOFENCE_TRANSITION_EXIT : Geofence.GEOFENCE_TRANSITION_ENTER)
                .build();
    }

    /**
     * Uitgelogd, of iemand anders logt in: alle geofences en de wekker van condall weg. Zonder iets te bewaren als het
     * antwoord komt: wat Prefs van de plekken weet is al gewist, en kan dan al van het volgende account zijn.
     */
    static void forget(Context c) {
        final Context app = c.getApplicationContext();
        client(app).removeGeofences(intent(app));
        CondAllAlarm.schedule(app, new JSONArray());
    }

    /**
     * Haalt alleen de geofences weg die net afgingen (request-ids), zonder de rest opnieuw te registreren:
     * opnieuw registreren kan een aankomst wissen die Play-diensten nog niet afgeleverd hebben.
     */
    static void removeFired(Context c, List<String> requestIds) {
        if (requestIds.isEmpty()) return;
        final Context app = c.getApplicationContext();
        final Set<String> taskIds = new HashSet<>();
        for (String rid : requestIds) taskIds.add(GeoPlan.taskId(rid));
        final SessionMark mark = SessionMark.pinned();
        ours(mark, () -> client(app).removeGeofences(requestIds))
                .addOnSuccessListener(v -> back(mark, () -> {
                    Log.i("Tick", "Geofences weggehaald: " + requestIds.size());
                    Prefs.setGeoSig(app, GeoPlan.signatureWithout(Prefs.geoSig(app), taskIds));
                    Prefs.removeGeoIds(app, requestIds);
                }))
                // Blijft de signature staan, dan registreert de volgende refresh alles opnieuw; locFired
                // voorkomt intussen een tweede melding.
                .addOnFailureListener(e -> Log.w("Tick", "Geofences weghalen mislukt", e));
    }

    /** De plekken die de geofence-bouwer aanneemt: één plek die hij weigert, mag de andere niet tegenhouden. */
    static List<GeoPlan.Fence> accepted(List<GeoPlan.Fence> fences) {
        List<GeoPlan.Fence> out = new ArrayList<>();
        for (GeoPlan.Fence f : fences) {
            try {
                geofence(f);
                out.add(f);
            } catch (IllegalArgumentException e) {
                // Komt niet in de lijst; add meldt het in het log.
            }
        }
        return out;
    }

    /** Zelfde als apply, met de taken zoals de telefoon ze heeft (zonder netwerk). Leest de database en wacht op Android (await): niet op de hoofdthread. */
    static void applyFromCache(Context c, boolean force) {
        applyFromCache(c, force, GeoLog.Why.START);
    }

    static void applyFromCache(Context c, boolean force, String why) {
        JSONArray tasks;
        try {
            tasks = new JSONArray(LegacyTasks.of(c).cache());
        } catch (Exception e) {
            tasks = new JSONArray();
        }
        applyAndWait(c, tasks, force, why);
    }

    /** Zelfde als apply, en wacht op Android (await). */
    static void applyAndWait(Context c, JSONArray tasks, boolean force, String why) {
        await(apply(c, tasks, force, why));
    }

    private Geo() {}
}
