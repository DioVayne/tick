package nl.detussenpartij.tick;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

/**
 * Q-64, de rekenkant van "Agenda's van deze telefoon" (zonder Android, zodat het in gewone JUnit-tests kan): welke
 * afspraken mee gaan, hoe de body voor PUT /api/calendar/phone eruitziet en wat de app met het antwoord doet.
 * Het lezen zelf staat in PhoneCal.
 */
final class PhoneCalPlan {
    static final long DAY = 86_400_000L;
    /** Zelfde venster als iCal op de server: vanaf gisteren tot 6 weken vooruit. */
    static final long BEFORE_MS = DAY;
    static final long AFTER_MS = 42 * DAY;
    /** Zoveel agenda's van één telefoon neemt de server aan (MAX_PHONE_FEEDS). */
    static final int MAX_CALENDARS = 10;
    /** Zoveel afspraken per agenda (MAX_EVENTS op de server). */
    static final int MAX_EVENTS = 500;

    // Waarden uit CalendarContract (hier als getal, zodat de tests geen Android nodig hebben).
    static final int STATUS_CANCELED = 2;
    static final int ATTENDEE_DECLINED = 2;
    static final int AVAILABILITY_FREE = 1;

    /** Eén agenda op de telefoon die meegaat, met zijn afspraken. */
    static final class Cal {
        final String id;
        final String name;
        final List<JSONObject> events = new ArrayList<>();

        Cal(String id, String name) {
            this.id = id;
            this.name = name == null ? "" : name;
        }
    }

    /** Afgezegd of door jou afgewezen: telt niet mee. */
    static boolean skip(int status, int selfStatus) {
        return status == STATUS_CANCELED || selfStatus == ATTENDEE_DECLINED;
    }

    /**
     * Een hele-dag-afspraak staat in Android op 00:00 UTC van die dag; de server krijgt de datum zelf en rekent die om
     * met de tijdzone van de gebruiker (net als bij iCal).
     */
    static String utcDate(long ms) {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.ROOT);
        cal.setTimeInMillis(ms);
        return String.format(Locale.ROOT, "%04d-%02d-%02d", cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH));
    }

    /** Eén afspraak voor de server: alleen titel, begin, eind, hele dag en vrij/bezet. */
    static JSONObject event(String title, long begin, long end, boolean allDay, int availability) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("title", title == null ? "" : title);
        if (allDay) {
            o.put("start", utcDate(begin));
            o.put("end", utcDate(Math.max(end, begin + DAY)));
        } else {
            o.put("start", begin);
            o.put("end", Math.max(end, begin));
        }
        o.put("allDay", allDay);
        o.put("free", availability == AVAILABILITY_FREE);
        return o;
    }

    /** De body: `select` = de vinkjes zijn veranderd (de server maakt de lijst agenda's gelijk aan deze). */
    static String body(String device, boolean select, List<Cal> cals) throws JSONException {
        JSONArray arr = new JSONArray();
        for (Cal c : cals) {
            JSONArray ev = new JSONArray();
            for (int i = 0; i < c.events.size() && i < MAX_EVENTS; i++) ev.put(c.events.get(i));
            arr.put(new JSONObject().put("id", c.id).put("name", c.name).put("events", ev));
        }
        return new JSONObject().put("device", device).put("select", select).put("calendars", arr).toString();
    }

    /**
     * De agenda's (nummers op de telefoon) die Tick van deze telefoon heeft, uit het antwoord. Een antwoord zonder
     * geldige lijst `feeds` is een fout en geen lege lijst: anders gingen alle vinkjes uit.
     */
    static Set<String> known(String response) throws JSONException {
        Set<String> out = new LinkedHashSet<>();
        JSONArray feeds = new JSONObject(response).getJSONArray("feeds");
        for (int i = 0; i < feeds.length(); i++) {
            String cal = feeds.getJSONObject(i).getString("cal");
            if (cal.isEmpty()) throw new JSONException("feeds: cal ontbreekt");
            out.add(cal);
        }
        return out;
    }

    /** Het nummer dat elke agenda van deze telefoon in Tick heeft, uit hetzelfde antwoord als known: {"3":"…"}. */
    static String own(String response) throws JSONException {
        JSONObject out = new JSONObject();
        JSONArray feeds = new JSONObject(response).getJSONArray("feeds");
        for (int i = 0; i < feeds.length(); i++) {
            String id = feeds.getJSONObject(i).optString("id");
            if (!id.isEmpty()) out.put(feeds.getJSONObject(i).getString("cal"), id);
        }
        return out.toString();
    }

    /**
     * De vinkjes na een gelukte sync: wat de server niet (meer) heeft, gaat uit. Zo werkt ontkoppelen op de pc ook op
     * de telefoon, en kan een gewone sync een op de pc ontkoppelde agenda niet terugbrengen.
     */
    static Set<String> keep(Set<String> selected, Set<String> known) {
        Set<String> out = new LinkedHashSet<>();
        for (String id : selected) if (known.contains(id)) out.add(id);
        return out;
    }

    /**
     * Zo lang na de laatste geslaagde keer stuurt de app de agenda niet opnieuw. Iets korter dan de periodieke job
     * (15 min), zodat die elke ronde wel stuurt; openen, afvinken, de widget en de wachtrij verversen vaker en
     * stuurden eerst elke keer mee (veel D1-verkeer voor niets).
     */
    static final long MIN_GAP_MS = 14 * 60 * 1000L;

    /**
     * Is er iets te sturen? Vinkjes veranderd: altijd (ook alles uitgevinkt: de server moet het horen). Anders alleen
     * met iets aangevinkt en als de laatste geslaagde keer minstens MIN_GAP_MS geleden is (of de klok terugsprong).
     */
    static boolean due(Set<String> selected, boolean dirty, long sentAt, long now) {
        if (dirty) return true;
        if (selected.isEmpty()) return false;
        return sentAt <= 0 || now < sentAt || now - sentAt >= MIN_GAP_MS;
    }

    /** De selectie als tekst voor de voorkeuren ("3,7"), en terug. */
    static String join(Set<String> ids) {
        return String.join(",", ids);
    }

    static Set<String> split(String s) {
        Set<String> out = new LinkedHashSet<>();
        if (s == null) return out;
        for (String p : s.split(",")) if (!p.trim().isEmpty()) out.add(p.trim());
        return out;
    }

    private PhoneCalPlan() {}

    /**
     * Q-67: vraagt de link (tick://settings?show=phonecal uit de PWA) om meteen naar dit blok te springen? Zonder
     * Android-klassen, voor de JUnit-test.
     */
    static boolean wantsBlock(String data) {
        if (data == null) return false;
        int q = data.indexOf('?');
        if (q < 0) return false;
        int hash = data.indexOf('#', q);
        String query = hash < 0 ? data.substring(q + 1) : data.substring(q + 1, hash);
        for (String part : query.split("&")) {
            if (part.equals("show=phonecal")) return true;
        }
        return false;
    }
}
