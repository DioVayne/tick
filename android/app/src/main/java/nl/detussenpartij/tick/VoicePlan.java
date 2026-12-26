package nl.detussenpartij.tick;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONArray;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Testfeature "voicetasks" (Q-83): het rekenwerk achter taken inspreken in de snelle-taak-popup (VoiceAdd), los van
 * Android zodat het te testen is. De server (POST /api/voice/tasks, src/voicetasks.ts) maakt niets aan; hij geeft
 * `{ transcript, tasks: [{ title, remind_at, list, subtasks }], left }`. Net als public/voicetasks.js gebruikt de app
 * daarvan alleen die velden, opnieuw opgeschoond en begrensd: titels als platte tekst, een datum alleen als het een
 * geldig tijdstip is, een lijst alleen als naam. Wat de server nog meer stuurt, telt niet.
 */
final class VoicePlan {
    /** Zelfde grenzen als src/voicetasks.ts (MAX_TASKS, MAX_SUBTASKS, MAX_TITLE, MAX_TRANSCRIPT). */
    static final int MAX_TASKS = 20;
    static final int MAX_SUBTASKS = 10;
    static final int MAX_TITLE = 500;
    static final int MAX_LIST = 100;
    static final int MAX_TRANSCRIPT = 4000;
    /** Hooguit een minuut opnemen, net als de web-app; AAC mono 32 kbit/s is dan zo'n 240 kB. */
    static final int MAX_MS = 60_000;
    static final int BITRATE = 32_000;
    static final int SAMPLE_RATE = 16_000;
    /** Ruim onder de 3 MB van de server (MAX_AUDIO_BYTES). */
    static final long MAX_BYTES = 2_500_000;
    /** Content-type van de opname (MPEG-4 met AAC, .m4a); de server neemt audio/… aan. */
    static final String CONTENT_TYPE = "audio/mp4";
    /** `left` noemen als er nog zo weinig opnames over zijn (zoals de web-app). */
    static final int LEFT_WARN = 5;

    /** Eén voorgestelde taak. remindAt is een ISO-tijdstip (UTC) of null, list een lijstnaam of null. */
    static final class Task {
        final String title;
        final String remindAt;
        final String list;
        final List<String> subtasks;

        Task(String title, String remindAt, String list, List<String> subtasks) {
            this.title = title;
            this.remindAt = remindAt;
            this.list = list;
            this.subtasks = subtasks;
        }
    }

    /** Het antwoord van de server, opgeschoond. left is -1 als hij ontbrak. */
    static final class Answer {
        final String transcript;
        final List<Task> tasks;
        final int left;

        Answer(String transcript, List<Task> tasks, int left) {
            this.transcript = transcript;
            this.tasks = tasks;
            this.left = left;
        }

        boolean warnLeft() {
            return left >= 0 && left <= LEFT_WARN;
        }
    }

    private VoicePlan() {}

    /** Stuurtekens, zero-width en richtingtekens eruit, witruimte samen, ingekort (zoals cleanText op de server). */
    static String clean(Object v, int max) {
        if (!(v instanceof String)) return "";
        String s = ((String) v)
                .replaceAll("[\\u0000-\\u001F\\u007F-\\u009F\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFEFF]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        int[] cps = s.codePoints().limit(max).toArray();
        return new String(cps, 0, cps.length).trim();
    }

    /** Een geldig tijdstip (ISO-8601 met zone, zoals de server het geeft), genormaliseerd; anders null. */
    static String instant(Object v) {
        if (!(v instanceof String)) return null;
        try {
            return Instant.parse((String) v).toString();
        } catch (Exception e) {
            try {
                return java.time.OffsetDateTime.parse((String) v).toInstant().toString();
            } catch (Exception e2) {
                return null;
            }
        }
    }

    /** Leest het antwoord van POST /api/voice/tasks. Kapotte of ontbrekende delen vallen weg; nooit een fout. */
    static Answer parse(String body) {
        JSONObject o;
        try {
            o = new JSONObject(body);
        } catch (Exception e) {
            return new Answer("", new ArrayList<>(), -1);
        }
        String transcript = clean(o.opt("transcript"), MAX_TRANSCRIPT);
        List<Task> tasks = new ArrayList<>();
        JSONArray arr = o.optJSONArray("tasks");
        for (int i = 0; arr != null && i < arr.length() && tasks.size() < MAX_TASKS; i++) {
            JSONObject t = arr.optJSONObject(i);
            if (t == null) continue;
            String title = clean(t.opt("title"), MAX_TITLE);
            if (title.isEmpty()) continue;
            String list = clean(t.opt("list"), MAX_LIST);
            List<String> subs = new ArrayList<>();
            JSONArray s = t.optJSONArray("subtasks");
            for (int j = 0; s != null && j < s.length() && subs.size() < MAX_SUBTASKS; j++) {
                String sub = clean(s.opt(j), MAX_TITLE);
                if (!sub.isEmpty()) subs.add(sub);
            }
            tasks.add(new Task(title, instant(t.opt("remind_at")), list.isEmpty() ? null : list, subs));
        }
        Object left = o.opt("left");
        return new Answer(transcript, tasks, left instanceof Number ? Math.max(0, ((Number) left).intValue()) : -1);
    }

    /** De foutsleutel uit een foutantwoord van de server (`key`, zie src/errors.ts), of "" als die er niet is. */
    static String errorKey(String body) {
        try {
            return new JSONObject(body).optString("key", "");
        } catch (Exception e) {
            return "";
        }
    }

    /** Een variabele uit het foutantwoord (bijvoorbeeld `max` bij err.voice_limit), of def. */
    static int errorVar(String body, String name, int def) {
        try {
            JSONObject vars = new JSONObject(body).optJSONObject("vars");
            return vars == null ? def : vars.optInt(name, def);
        } catch (Exception e) {
            return def;
        }
    }

    /** Wat je in de voorbeeldlijst overhield: een taak (eventueel met nieuwe titel) en de subtaken die nog aangevinkt zijn. */
    static final class Choice {
        final Task task;
        final String title;
        final List<String> subtasks;

        Choice(Task task, String title, List<String> subtasks) {
            this.task = task;
            this.title = title;
            this.subtasks = subtasks;
        }
    }

    /** Eén taak voor de wachtrij: het id, de body voor POST /api/tasks en de titel. */
    static final class Create {
        final String id;
        final JSONObject body;
        final String title;

        Create(String id, JSONObject body, String title) {
            this.id = id;
            this.body = body;
            this.title = title;
        }

        String parentId() {
            String p = body.optString("parent_id", "");
            return p.isEmpty() || "null".equals(p) ? null : p;
        }
    }

    /**
     * De verzoeken om aan te maken, in volgorde: elke hoofdtaak meteen gevolgd door zijn subtaken (met parent_id). Een
     * taak zonder (herkende) lijst komt in fallbackList; Inbox stuurt de app niet mee (dan kiest de server Inbox), net
     * als bij een getypte taak. Lege titels (na opschonen) vallen weg.
     */
    static List<Create> creates(List<Choice> choices, String fallbackList, Supplier<String> ids) throws JSONException {
        List<Create> out = new ArrayList<>();
        for (Choice c : choices) {
            String title = clean(c.title, MAX_TITLE);
            if (title.isEmpty()) continue;
            String id = ids.get();
            JSONObject body = new JSONObject().put("id", id).put("title", title);
            String list = c.task.list != null ? c.task.list : fallbackList;
            if (list != null && !list.isEmpty() && !WidgetFilter.INBOX.equals(list)) body.put("list", list);
            if (c.task.remindAt != null) body.put("remind_at", c.task.remindAt);
            out.add(new Create(id, body, title));
            int n = 0;
            for (String s : c.subtasks) {
                String sub = clean(s, MAX_TITLE);
                if (sub.isEmpty() || n++ >= MAX_SUBTASKS) continue;
                String subId = ids.get();
                out.add(new Create(subId, new JSONObject().put("id", subId).put("title", sub).put("parent_id", id), sub));
            }
        }
        return out;
    }

    /** Hoeveel hoofdtaken er in de verzoeken zitten (voor "3 toegevoegd"). */
    static int topLevel(List<Create> creates) {
        int n = 0;
        for (Create c : creates) if (c.parentId() == null) n++;
        return n;
    }

    /**
     * De taak zoals de widget hem toont tot de server hem kent (QuickAddPlan.localTask), voor een subtaak met
     * parent_id en de lijst van zijn hoofdtaak.
     */
    static JSONObject localTask(Create c, String parentList, String nowIso) throws JSONException {
        JSONObject t = QuickAddPlan.localTask(c.body, nowIso);
        String parent = c.parentId();
        if (parent != null) {
            t.put("parent_id", parent);
            t.put("list", parentList == null ? JSONObject.NULL : parentList);
        }
        return t;
    }

    /**
     * Een nieuw bestand voor een opname. Elke opname haar eigen: een geannuleerd verzoek dat nog loopt, wist het zijne en
     * niet de volgende opname. Wat een gestopt proces liet liggen (ouder dan STALE_MS), gaat weg.
     */
    static File recording(File dir, long now) throws IOException {
        File[] old = dir.listFiles((d, name) -> name.startsWith("voice") && name.endsWith(".m4a"));
        if (old != null) for (File f : old) if (now - f.lastModified() > STALE_MS) f.delete();
        return File.createTempFile("voice", ".m4a", dir);
    }

    /** Langer dan opnemen en versturen samen ooit duren. */
    static final long STALE_MS = 10 * 60_000;

    /** "0:07 / 1:00" voor de klok tijdens het opnemen. */
    static String clock(long elapsedMs) {
        long s = Math.max(0, Math.min(elapsedMs, MAX_MS)) / 1000;
        return s / 60 + ":" + String.format(java.util.Locale.ROOT, "%02d", s % 60) + " / " + MAX_MS / 60_000 + ":00";
    }
}
