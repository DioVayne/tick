package nl.detussenpartij.tick;

import nl.detussenpartij.tick.core.model.IsoTime;
import nl.detussenpartij.tick.logic.TextCut;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONArray;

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
    /** Onder dit deel van het dagbudget zegt de voorbeeldlijst wat er over is (public/aifeatures.js). */
    static final double SAY_LEFT_BELOW = 0.25;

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
        /** Het hele AI-dagbudget waar left van over is; -1 als het ontbrak. */
        final int budget;

        Answer(String transcript, List<Task> tasks, int left, int budget) {
            this.transcript = transcript;
            this.tasks = tasks;
            this.left = left;
            this.budget = budget;
        }

        /** Wat er van het dagbudget over is in procenten, als dat minder dan een kwart is; anders -1 (aiLeftText op het web). */
        int leftPct() {
            return left < 0 || budget <= 0 || left >= budget * SAY_LEFT_BELOW ? -1 : (int) Math.floor(left * 100.0 / budget);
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
        // De server telt hier codepunten; een samengesteld teken (een gezin-emoji) gaat er helemaal in of helemaal niet.
        return TextCut.to(s, s.offsetByCodePoints(0, Math.min(max, s.codePointCount(0, s.length())))).trim();
    }

    /** Een geldig tijdstip (ISO-8601 met zone, zoals de server het geeft), genormaliseerd; anders null. */
    static String instant(Object v) {
        // IsoTime weigert ook een tijdstip buiten de kalender: rekenen met zo'n tijdstip liep anders later vast.
        Instant at = v instanceof String ? IsoTime.INSTANCE.parse((String) v) : null;
        return at == null ? null : at.toString();
    }

    /** Leest het antwoord van POST /api/voice/tasks. Kapotte of ontbrekende delen vallen weg; nooit een fout. */
    static Answer parse(String body) {
        JSONObject o;
        try {
            o = new JSONObject(body);
        } catch (Exception e) {
            return new Answer("", new ArrayList<>(), -1, -1);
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
        return new Answer(transcript, tasks, number(o.opt("left")), number(o.opt("budget")));
    }

    private static int number(Object v) {
        return v instanceof Number ? Math.max(0, ((Number) v).intValue()) : -1;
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

    /** Een titel in de voorbeeldlijst zoals hij nu staat, en of hij nog aangevinkt is. */
    static final class Line {
        String title;
        boolean on;

        Line(String title, boolean on) {
            this.title = title;
            this.on = on;
        }

        boolean keep() {
            return on && !title.trim().isEmpty();
        }
    }

    /** Een taak in de voorbeeldlijst met zijn subtaken. */
    static final class Item {
        final Task task;
        final Line line;
        final List<Line> subs = new ArrayList<>();

        Item(Task task, Line line) {
            this.task = task;
            this.line = line;
        }

        Choice choice() {
            List<String> kept = new ArrayList<>();
            for (Line s : subs) if (s.keep()) kept.add(s.title);
            return new Choice(task, line.title, kept);
        }
    }

    /**
     * De voorbeeldlijst met wat iemand erin veranderde. Als JSON te bewaren, zodat ingesproken taken er nog zijn als de
     * popup of het proces verdwijnt voor ze zijn toegevoegd.
     */
    static final class Preview {
        final String transcript;
        /** De lijst waarvoor ingesproken is: daar komen taken zonder eigen lijst. */
        final String fallback;
        final List<Item> items = new ArrayList<>();
        /** Zie Answer.leftPct. */
        int leftPct = -1;

        Preview(String transcript, String fallback) {
            this.transcript = transcript;
            this.fallback = fallback;
        }

        static Preview of(Answer answer, String fallback) {
            Preview p = new Preview(answer.transcript, fallback);
            p.leftPct = answer.leftPct();
            for (Task t : answer.tasks) {
                Item item = new Item(t, new Line(t.title, true));
                for (String s : t.subtasks) item.subs.add(new Line(s, true));
                p.items.add(item);
            }
            return p;
        }

        /** Alleen wat toegevoegd moet worden. */
        Preview chosen() {
            Preview p = new Preview(transcript, fallback);
            for (Item i : items) if (i.line.keep()) p.items.add(i);
            return p;
        }

        JSONObject toJson() throws JSONException {
            JSONArray arr = new JSONArray();
            for (Item i : items) {
                JSONObject o = line(i.line).put("task", i.task.title);
                if (i.task.remindAt != null) o.put("remind_at", i.task.remindAt);
                if (i.task.list != null) o.put("list", i.task.list);
                JSONArray subs = new JSONArray();
                for (Line s : i.subs) subs.put(line(s));
                arr.put(o.put("subs", subs));
            }
            return new JSONObject().put("transcript", transcript).put("fallback", fallback).put("items", arr).put("left_pct", leftPct);
        }

        private static JSONObject line(Line l) throws JSONException {
            return new JSONObject().put("title", l.title).put("on", l.on);
        }

        static Preview fromJson(JSONObject o) throws JSONException {
            Preview p = new Preview(o.getString("transcript"), o.getString("fallback"));
            p.leftPct = o.optInt("left_pct", -1);
            JSONArray arr = o.getJSONArray("items");
            for (int i = 0; i < arr.length(); i++) {
                JSONObject t = arr.getJSONObject(i);
                List<String> none = new ArrayList<>();
                Item item = new Item(new Task(t.getString("task"), t.has("remind_at") ? t.getString("remind_at") : null,
                        t.has("list") ? t.getString("list") : null, none), new Line(t.getString("title"), t.getBoolean("on")));
                JSONArray subs = t.getJSONArray("subs");
                for (int j = 0; j < subs.length(); j++) {
                    JSONObject s = subs.getJSONObject(j);
                    item.subs.add(new Line(s.getString("title"), s.getBoolean("on")));
                }
                p.items.add(item);
            }
            return p;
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

    /** "0:07 / 1:00" voor de klok tijdens het opnemen. */
    static String clock(long elapsedMs) {
        long s = Math.max(0, Math.min(elapsedMs, MAX_MS)) / 1000;
        return s / 60 + ":" + String.format(java.util.Locale.ROOT, "%02d", s % 60) + " / " + MAX_MS / 60_000 + ":00";
    }
}
