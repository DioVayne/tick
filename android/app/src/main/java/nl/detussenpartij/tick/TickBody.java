package nl.detussenpartij.tick;

import org.json.JSONObject;

import java.time.Instant;

/**
 * Body van POST /api/tasks/:id/done en /reopen vanuit de widget of een melding. Bij een herhalende taak gaat de keer
 * mee die de widget toonde (`occurrence`): is de taak intussen elders al afgevinkt, dan schuift de server hem niet nog
 * een keer door. Ongedaan maken noemt dezelfde afvinkactie (`action` / `undo`), zodat de server precies die stap
 * terugdraait. Het actie-id volgt uit het moment van de tik, dat al in Prefs.pending staat.
 *
 * Beide dragen `at`: het moment van de tik. Komt hij pas later aan (offline), dan wint de nieuwste wijziging: heeft
 * iemand de taak elders daarna afgevinkt of heropend, dan doet de server niets (src/fieldtime.ts), en een herhalende
 * taak schuift vanaf de tik door. Bij versturen komt `sent` erbij (withSent), zodat de server `at` kan omrekenen als
 * de klok van de telefoon ernaast zit.
 */
final class TickBody {
    private TickBody() {}

    static String action(long tickedAt) {
        return "android-" + tickedAt;
    }

    /** Afvinken van `task` (uit de cache; mag null zijn). */
    static String done(JSONObject task, long tickedAt) {
        return done(task, tickedAt, null);
    }

    /** Zelfde, voor een melding over een bepaalde keer: die gaat mee in plaats van de keer uit de cache (null: onbekend). */
    static String done(JSONObject task, long tickedAt, String occurrence) {
        JSONObject b = new JSONObject();
        try {
            String at = occurrence == null || occurrence.isEmpty() ? occurrence(task) : occurrence;
            if (!at.isEmpty()) b.put("occurrence", at);
            b.put("at", iso(tickedAt));
            b.put("action", action(tickedAt)); // de server bewaart het alleen bij een herhalende taak
        } catch (Exception e) {
            return "{}";
        }
        return b.toString();
    }

    /** De keer (repeat.at) van een herhalende taak, of "" als hij niet herhaalt. */
    static String occurrence(JSONObject task) {
        JSONObject repeat = task == null || task.isNull("repeat") ? null : task.optJSONObject("repeat");
        return repeat == null || repeat.isNull("at") ? "" : repeat.optString("at", "");
    }

    /** Ongedaan maken van de tik op `tickedAt`, gedaan op `now`. */
    static String reopen(long tickedAt, long now) {
        JSONObject b = new JSONObject();
        try {
            if (tickedAt > 0) b.put("undo", action(tickedAt));
            if (now > 0) b.put("at", iso(now));
        } catch (Exception e) {
            return "{}";
        }
        return b.toString();
    }

    /** De body met `sent` (de klok van de telefoon bij versturen) erbij, als hij een `at` heeft; anders ongewijzigd. */
    static String withSent(String body, long now) {
        try {
            JSONObject b = new JSONObject(body == null || body.isEmpty() ? "{}" : body);
            if (!b.has("at")) return body;
            b.put("sent", iso(now));
            return b.toString();
        } catch (Exception e) {
            return body;
        }
    }

    private static String iso(long ms) {
        return Instant.ofEpochMilli(ms).toString();
    }
}
