package nl.detussenpartij.tick;

import nl.detussenpartij.tick.core.model.IsoTime;

import org.json.JSONArray;
import org.json.JSONObject;

/** Moet een afgegane geofence een melding geven? Puur Java, zodat het zonder toestel te testen is. */
final class NotifyDecision {
    enum Result {
        /** Melding tonen. */
        MELDEN,
        /** Taak staat niet (meer) in de lijst met open taken: afgerond of verwijderd. */
        GEEN_TAAK,
        /** Taak is af, of net afgevinkt in de widget. */
        AF,
        /** De server kent de melding voor deze plek al. */
        AL_GEMELD,
        /** Taak heeft geen plek meer, of een andere dan die van de geofence. */
        ANDERE_PLEK,
        /** Deze plek gaf op dit toestel al een melding. */
        AL_AFGEGAAN,
        /** Aankomst bij een vertrek-plek of andersom. */
        ANDERE_RICHTING,
        /** condall: "Pas als alles klopt" en de tijd is er nog niet. */
        TE_VROEG,
    }

    /**
     * tasks: open taken (vers van de server, of de cache als dat niet lukte).
     * fenceKey: GeoPlan.key van de plek waarvoor de geofence gezet is, of null als onbekend (oudere geofence).
     * fired: taak-id -> key van een plek die al afging. pending: taken die net in de widget afgevinkt zijn.
     */
    static Result decide(JSONArray tasks, String id, String fenceKey, boolean exitEvent, JSONObject fired, JSONObject pending) {
        return decide(tasks, id, fenceKey, exitEvent, fired, pending, System.currentTimeMillis());
    }

    /** Zie decide; now is voor de condall. */
    static Result decide(JSONArray tasks, String id, String fenceKey, boolean exitEvent, JSONObject fired, JSONObject pending, long now) {
        JSONObject task = find(tasks, id);
        if (task == null) return Result.GEEN_TAAK;
        if (task.optBoolean("done") || pending.has(id)) return Result.AF;
        if (task.optBoolean("location_notified")) return Result.AL_GEMELD;
        if (CondAll.waiting(task, now)) return Result.TE_VROEG; // condall
        JSONObject loc = task.optJSONObject("location");
        if (loc == null) return Result.ANDERE_PLEK;
        String key = GeoPlan.key(loc);
        if (fenceKey != null && !GeoPlan.sameKey(fenceKey, key)) return Result.ANDERE_PLEK;
        if (key.equals(fired.optString(id, null))) return Result.AL_AFGEGAAN;
        if (exitEvent != GeoPlan.isExit(loc)) return Result.ANDERE_RICHTING;
        return Result.MELDEN;
    }

    /** De keer (repeat.at) waar een herhalende taak nu op staat; bij een subtaak die van de hoofdtaak. Null: herhaalt niet. */
    static String occurrence(JSONArray tasks, JSONObject task) {
        if (task != null && !task.isNull("parent_id")) task = find(tasks, task.optString("parent_id"));
        JSONObject repeat = task == null ? null : task.optJSONObject("repeat");
        String at = repeat == null ? "" : repeat.optString("at");
        return at.isEmpty() ? null : at;
    }

    /** Is de herhalende taak sinds occurrence doorgeschoven? occurrence null (of een taak die niet herhaalt): nee. */
    static boolean turnPassed(JSONArray tasks, JSONObject task, String occurrence) {
        String now = occurrence(tasks, task);
        return occurrence != null && now != null && !now.equals(occurrence)
                && !java.util.Objects.equals(IsoTime.INSTANCE.ms(now), IsoTime.INSTANCE.ms(occurrence));
    }

    /**
     * Mag een getoonde locatiemelding weg? Ja als de taak af of weg is, op een andere plek staat (of geen plek meer
     * heeft), of als de keer waar de melding over ging voorbij is. alertId: hashCode van het taak-id. key: GeoPlan.key
     * van de plek toen, of null als onbekend.
     */
    static boolean oldAlert(JSONArray tasks, int alertId, String key, String occurrence) {
        for (int i = 0; i < tasks.length(); i++) {
            JSONObject t = tasks.optJSONObject(i);
            if (t == null || t.optString("id").hashCode() != alertId) continue;
            JSONObject loc = t.optJSONObject("location");
            return t.optBoolean("done") || loc == null || (key != null && !key.equals(GeoPlan.key(loc))) || turnPassed(tasks, t, occurrence);
        }
        return true;
    }

    static JSONObject find(JSONArray tasks, String id) {
        for (int i = 0; i < tasks.length(); i++) {
            JSONObject t = tasks.optJSONObject(i);
            if (t != null && id.equals(t.optString("id"))) return t;
        }
        return null;
    }

    private NotifyDecision() {}
}
