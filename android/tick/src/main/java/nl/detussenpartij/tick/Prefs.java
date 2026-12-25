package nl.detussenpartij.tick;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Wat de plekmeldingen op de telefoon onthouden: het deel van Prefs.java van de oude app (android/app) dat bij locatie
 * hoort, met hetzelfde bestand ("tick") en dezelfde sleutels. Bij de overstap heeft de nieuwe app hetzelfde pakket en
 * vindt hij deze stand terug; hernoem dus niets (zie LegacyInvariants). De taken zelf, de wachtrij en de sleutel staan
 * hier niet meer: die komen uit de gegevenslaag (LegacyTasks, :core).
 */
final class Prefs {
    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("tick", Context.MODE_PRIVATE);
    }

    /** De sleutel van het account, of leeg zonder login. Alleen lezen: de login is van :core (PrefsAccountStore, zelfde bestand en sleutel). */
    static String token(Context c) {
        return sp(c).getString("token", "");
    }

    /**
     * Wist wat bij het vorige account hoorde: getoonde locatiemeldingen, de geofence-handtekening, de stand onderweg,
     * het logboek en het vangnet. De metingen (arrivals) en de schakelaar van onderweg (roadOn) horen bij het toestel
     * en blijven. Dezelfde regels als wipeAccountData in de oude app, voor de sleutels van locatie. Ook wat het laatst
     * aan de server gemeld is (deviceStatus) gaat weg, zodat een nieuw account de stand opnieuw krijgt: de oude app
     * deed dat apart bij koppelen en ontkoppelen (DeviceStatus.reset).
     */
    static synchronized void wipeAccountData(Context c) {
        sp(c).edit()
                .remove("locFired").remove("locSynced").remove("locRearm").remove("geoSig").remove("geoIds").remove("condInitial")
                .remove("roadMode").remove("roadModeAt").remove("roadRadii")
                .remove("geoLog").remove("netOutside").remove("geoFullAt")
                .remove("deviceStatus").remove("deviceStatusAt").commit();
    }

    /**
     * Locatiemeldingen die al getoond zijn: taak-id -> GeoPlan.key van de plek die afging.
     * Voorkomt een dubbele melding zolang de server location_notified nog niet kent (bijvoorbeeld offline).
     */
    static synchronized JSONObject locFired(Context c) {
        try {
            return new JSONObject(sp(c).getString("locFired", "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    static synchronized void setLocFired(Context c, JSONObject fired) {
        sp(c).edit().putString("locFired", fired.toString()).commit();
    }

    /**
     * condall: aankomst-geofences die hun initial trigger al kregen: taak-id -> GeoPlan.Fence.gateMark.
     * Zo gaat een opnieuw gezette geofence (melding weggeveegd, herstart) niet meteen weer af.
     */
    static synchronized JSONObject condInitial(Context c) {
        try {
            return new JSONObject(sp(c).getString("condInitial", "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    static synchronized void setCondInitial(Context c, JSONObject used) {
        sp(c).edit().putString("condInitial", used.toString()).commit();
    }

    /**
     * Locatiemeldingen uit locFired die al aan de gegevenslaag zijn doorgegeven: taak-id -> tijdstip (ms). (In de oude
     * app: het tijdstip van de geslaagde PATCH.) Zegt de lijst daarna toch location_notified == false, dan is de plek
     * opnieuw gezet en mag hij weer afgaan.
     */
    static synchronized JSONObject locSynced(Context c) {
        try {
            return new JSONObject(sp(c).getString("locSynced", "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    static synchronized void setLocSynced(Context c, JSONObject synced) {
        sp(c).edit().putString("locSynced", synced.toString()).commit();
    }

    /** Nieuwe meldingen (id -> key): onthouden als afgegaan; de server kent ze pas na de PATCH. */
    static synchronized void markLocFired(Context c, Map<String, String> fired) {
        JSONObject f = locFired(c);
        JSONObject s = locSynced(c);
        try {
            for (Map.Entry<String, String> e : fired.entrySet()) {
                f.put(e.getKey(), e.getValue());
                s.remove(e.getKey());
            }
        } catch (Exception ignored) {
        }
        setLocFired(c, f);
        setLocSynced(c, s);
    }

    /** location_notified voor deze taak is net doorgegeven (staat in de wachtrij van :core, die hem bij de server brengt). */
    static synchronized void markLocSynced(Context c, String id) {
        JSONObject s = locSynced(c);
        try {
            s.put(id, System.currentTimeMillis());
        } catch (Exception ignored) {
        }
        setLocSynced(c, s);
    }

    /** Vergeet meldingen (id -> key zoals gezien), maar alleen als er intussen geen nieuwere melding voor is. */
    static synchronized void dropLocFired(Context c, Map<String, String> seen) {
        JSONObject f = locFired(c);
        JSONObject s = locSynced(c);
        for (Map.Entry<String, String> e : seen.entrySet()) {
            if (!e.getValue().equals(f.optString(e.getKey(), null))) continue;
            f.remove(e.getKey());
            s.remove(e.getKey());
        }
        setLocFired(c, f);
        setLocSynced(c, s);
    }

    /**
     * Metingen van locatiemeldingen (ArrivalStats, JSON-array): alleen afstanden en tijden, geen coördinaten. Hoort bij
     * het toestel, niet bij een account: wipeAccountData laat ze staan.
     */
    static synchronized String arrivals(Context c) {
        return sp(c).getString("arrivals", "[]");
    }

    static synchronized void addArrival(Context c, JSONObject m) {
        sp(c).edit().putString("arrivals", ArrivalStats.add(arrivals(c), m)).apply();
    }

    /**
     * Weggeveegde locatiemeldingen waarvan location_notified = false nog niet doorgegeven kon worden: taak-id ->
     * GeoPlan.key. LocationSync probeert het na de volgende sync opnieuw.
     */
    static synchronized JSONObject locRearm(Context c) {
        try {
            return new JSONObject(sp(c).getString("locRearm", "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    static synchronized void markLocRearm(Context c, String id, String key) {
        JSONObject r = locRearm(c);
        try {
            r.put(id, key);
        } catch (Exception ignored) {
        }
        sp(c).edit().putString("locRearm", r.toString()).commit();
    }

    /** Vergeet een weggeveegde melding, maar alleen als er intussen geen nieuwere (andere key) voor is. */
    static synchronized void dropLocRearm(Context c, String id, String key) {
        JSONObject r = locRearm(c);
        if (!key.equals(r.optString(id, null))) return;
        r.remove(id);
        sp(c).edit().putString("locRearm", r.toString()).commit();
    }

    /** "Op tijd melden onderweg" staat aan (de schakelaar in de instellingen). */
    static boolean roadOn(Context c) {
        return sp(c).getBoolean("roadOn", false);
    }

    static void setRoadOn(Context c, boolean on) {
        sp(c).edit().putBoolean("roadOn", on).apply();
    }

    /** Huidige stand onderweg: "car", "bike" of "" (RoadPlan.isActive bepaalt of hij nog geldt). */
    static synchronized String roadMode(Context c) {
        return sp(c).getString("roadMode", "");
    }

    /** Moment (ms) waarop de stand begon, volgens Android. */
    static synchronized long roadModeAt(Context c) {
        return sp(c).getLong("roadModeAt", 0);
    }

    /** Onderwegstralen bij het begin van de stand: taak-id -> straal (m), als JSON-object. */
    static synchronized String roadRadii(Context c) {
        return sp(c).getString("roadRadii", "{}");
    }

    static synchronized void setRoad(Context c, String mode, long at, String radiiJson) {
        sp(c).edit().putString("roadMode", mode).putLong("roadModeAt", at).putString("roadRadii", radiiJson).commit();
    }

    static synchronized void clearRoad(Context c) {
        sp(c).edit().remove("roadMode").remove("roadModeAt").remove("roadRadii").commit();
    }

    /** GeoPlan.signature van de geofences die nu geregistreerd zijn, of leeg als er niets (bekend) staat. */
    static String geoSig(Context c) {
        return sp(c).getString("geoSig", "");
    }

    /** Een lege signature betekent: onbekend wat er staat; dan ook de request-ids vergeten (volgende keer alles). */
    static synchronized void setGeoSig(Context c, String sig) {
        SharedPreferences.Editor e = sp(c).edit().putString("geoSig", sig == null ? "" : sig);
        if (sig == null || sig.isEmpty()) e.remove("geoIds");
        e.apply();
    }

    /** Request-ids van de geofences die nu geregistreerd zijn, of null als dat niet bekend is. */
    static synchronized Set<String> geoIds(Context c) {
        String json = sp(c).getString("geoIds", null);
        if (json == null) return null;
        try {
            JSONArray arr = new JSONArray(json);
            Set<String> out = new HashSet<>();
            for (int i = 0; i < arr.length(); i++) out.add(arr.getString(i));
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    static synchronized void setGeo(Context c, String sig, List<String> ids) {
        sp(c).edit().putString("geoSig", sig).putString("geoIds", new JSONArray(ids).toString()).apply();
    }

    static synchronized void removeGeoIds(Context c, List<String> ids) {
        Set<String> now = geoIds(c);
        if (now == null) return;
        now.removeAll(ids);
        sp(c).edit().putString("geoIds", new JSONArray(now).toString()).apply();
    }

    /**
     * Logboek van de locatiemeldingen (GeoLog, JSON-array). Bevat taaktitels, dus hoort bij het account:
     * wipeAccountData wist het.
     */
    static synchronized String geoLog(Context c) {
        return sp(c).getString("geoLog", "[]");
    }

    /** Voegt een regel toe aan het logboek. Een fout daarin mag een melding of aanmelding nooit tegenhouden. */
    static synchronized void log(Context c, JSONObject entry) {
        try {
            sp(c).edit().putString("geoLog", GeoLog.add(geoLog(c), entry)).apply();
        } catch (Exception e) {
            android.util.Log.w("Tick", "Logboek bijwerken mislukt", e);
        }
    }

    /** Stand van het vangnet (NetPlan): taak-id -> key van de plek waar je de vorige keer buiten was. */
    static synchronized JSONObject netOutside(Context c) {
        try {
            return new JSONObject(sp(c).getString("netOutside", "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    static synchronized void setNetOutside(Context c, JSONObject outside) {
        sp(c).edit().putString("netOutside", outside.toString()).apply();
    }

    /** Moment (ms) waarop alle plekken voor het laatst volledig opnieuw bij Android aangemeld zijn, of 0. */
    static long geoFullAt(Context c) {
        return sp(c).getLong("geoFullAt", 0);
    }

    static void setGeoFullAt(Context c, long ms) {
        sp(c).edit().putLong("geoFullAt", ms).apply();
    }

    /** De laatst aan Tick gemelde apparaatstatus (JSON) en het tijdstip (ms) van die melding. */
    static String deviceStatus(Context c) {
        return sp(c).getString("deviceStatus", "");
    }

    static long deviceStatusAt(Context c) {
        return sp(c).getLong("deviceStatusAt", 0);
    }

    static void setDeviceStatus(Context c, String json, long atMs) {
        sp(c).edit().putString("deviceStatus", json).putLong("deviceStatusAt", atMs).apply();
    }

    private Prefs() {}
}
