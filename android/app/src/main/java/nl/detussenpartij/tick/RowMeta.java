package nl.detussenpartij.tick;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Wat een taakrij in de widget toont naast de titel. Zonder Android, zodat het testbaar is; WidgetRows zet het om in
 * views.
 *
 * De titel is het belangrijkst. Rechts op de titelregel staan de lijstnaam (als pil, op een brede widget die meer lijsten
 * toont; niet voor Inbox) en de tijd van de herinnering, kort (ShortTime) en rood als hij voorbij is. De metaregel eronder
 * toont alleen wat helpt kiezen, in deze volgorde (wat vooraan staat, valt als laatste weg als de regel te lang is):
 * <ol>
 * <li>herhaling, plaats en Home Assistant-trigger (Q-51: {@code ha_wait} van de server) als icoontje, alleen in Ruim op
 * een brede widget;</li>
 * <li>de lijst, als de widget meerdere lijsten toont en te smal is voor de pil naast de titel (niet voor Inbox);</li>
 * <li>wie het doet ("Sanne doet dit"), als iemand anders de taak in een gedeelde lijst op zijn naam heeft;</li>
 * <li>open subtaken ("3 subtaken open"), alleen in Ruim;</li>
 * <li>met wie hij gedeeld is ("Gedeeld met Sanne"), alleen in Ruim en als niet al iemand hem doet.</li>
 * </ol>
 * Zonder een van die dingen is er geen metaregel. Een kopie (ieder een eigen exemplaar) toont de widget niet: dat zie je
 * in de taak zelf.
 */
final class RowMeta {
    /** De lijstnaam als pil rechts naast de titel. */
    final boolean pill;
    /** De lijstnaam in de metaregel (smalle widget). */
    final boolean listInMeta;
    /** De tijd van de herinnering, rechts op de titelregel (niet in de metaregel). */
    final boolean time;
    final boolean repeat;
    final boolean place;
    /** Q-51: de taak wacht op een Home Assistant-trigger ({@code ha_wait} in GET /api/tasks; een oudere Tick stuurt het niet). */
    final boolean trigger;
    /** Naam van wie de taak doet (iemand anders), of null. */
    final String doer;
    /** Aantal open subtaken, of 0 als die niet getoond worden. */
    final int subtasks;
    /** Met wie hij gedeeld is (de eerste naam), of null als dat niet getoond wordt. */
    final String sharedWith;
    /** Hoeveel anderen er nog meer bij horen dan sharedWith. */
    final int sharedOthers;
    /** Gedeeld, maar (nog) niemand anders doet mee: dan alleen "Gedeeld". */
    final boolean sharedPlain;

    private RowMeta(boolean pill, boolean listInMeta, boolean time, boolean repeat, boolean place, boolean trigger, String doer,
                    int subtasks, String sharedWith, int sharedOthers, boolean sharedPlain) {
        this.pill = pill;
        this.listInMeta = listInMeta;
        this.time = time;
        this.repeat = repeat;
        this.place = place;
        this.trigger = trigger;
        this.doer = doer;
        this.subtasks = subtasks;
        this.sharedWith = sharedWith;
        this.sharedOthers = sharedOthers;
        this.sharedPlain = sharedPlain;
    }

    /**
     * Staat er iets in de metaregel? Anders blijft die weg en is de rij één (of twee) titelregels hoog. De tijd telt niet
     * mee: die staat op de titelregel.
     */
    boolean any() {
        return repeat || place || trigger || listInMeta || doer != null || subtasks > 0 || sharedWith != null || sharedPlain;
    }

    /**
     * @param t        de taak (zoals GET /api/tasks hem geeft)
     * @param done     net afgevinkt: dan niets (plaats voor Ongedaan maken)
     * @param mixed    de widget toont taken uit meer lijsten (Alles, Vandaag)
     * @param roomy    weergave Ruim
     * @param narrow   smalle widget (WidgetLook.narrow)
     * @param me       mijn user_id ("" als onbekend)
     * @param openSubs aantal open subtaken van deze taak
     * @param hasTime  er is een leesbare herinnering
     */
    static RowMeta plan(JSONObject t, boolean done, boolean mixed, boolean roomy, boolean narrow, String me,
                        int openSubs, boolean hasTime) {
        if (done) return new RowMeta(false, false, false, false, false, false, null, 0, null, 0, false);
        boolean icons = roomy && !narrow;
        boolean repeat = icons && t.optJSONObject("repeat") != null;
        boolean place = icons && t.optJSONObject("location") != null;
        boolean trigger = icons && t.optBoolean("ha_wait", false);
        String doer = doer(t, me);
        int subs = roomy ? Math.max(0, openSubs) : 0;
        String sharedWith = null;
        int others = 0;
        boolean plain = false;
        if (roomy && doer == null && WidgetFilter.isShared(t)) {
            List<String> names = sharedWith(t, me);
            if (names.isEmpty()) plain = true;
            else {
                sharedWith = names.get(0);
                others = names.size() - 1;
            }
        }
        // Inbox is de lijst zonder naam: geen pil en geen naam in de metaregel (een taak zonder lijstnaam staat in Inbox).
        boolean named = mixed && !WidgetFilter.INBOX.equals(WidgetFilter.normName(t.isNull("list") ? null : t.optString("list")));
        return new RowMeta(named && !narrow, named && narrow, hasTime, repeat, place, trigger, doer, subs, sharedWith, others, plain);
    }

    /**
     * Wie de taak doet: claimed_by ({id, name}) in een gedeelde lijst, als dat iemand anders is dan ik. Zonder mijn id
     * (oude koppeling) toch de naam: die klopt dan nog steeds.
     */
    static String doer(JSONObject t, String me) {
        JSONObject by = t.optJSONObject("claimed_by");
        if (by == null) return null;
        String name = by.optString("name", "").trim();
        if (name.isEmpty()) return null;
        if (me != null && !me.isEmpty() && me.equals(by.optString("id"))) return null;
        return name;
    }

    /**
     * De anderen met wie een gedeelde taak samen gedaan wordt (share: {owner, members}): de eigenaar als ik dat niet
     * ben, en de deelnemers die geaccepteerd hebben, behalve ik. Eigenaar eerst, dan op volgorde van delen.
     */
    static List<String> sharedWith(JSONObject t, String me) {
        List<String> out = new ArrayList<>();
        JSONObject share = t.optJSONObject("share");
        if (share == null) return out;
        String self = me == null ? "" : me;
        JSONObject owner = share.optJSONObject("owner");
        boolean mine = share.optBoolean("mine", false);
        if (owner != null && !mine && !self.equals(owner.optString("id"))) add(out, owner.optString("name"));
        JSONArray members = share.optJSONArray("members");
        if (members != null) {
            for (int i = 0; i < members.length(); i++) {
                JSONObject m = members.optJSONObject(i);
                if (m == null || !"accepted".equals(m.optString("status"))) continue;
                if (!self.isEmpty() && self.equals(m.optString("user_id"))) continue;
                add(out, m.optString("name"));
            }
        }
        return out;
    }

    private static void add(List<String> out, String name) {
        String n = name == null ? "" : name.trim();
        if (!n.isEmpty() && !out.contains(n)) out.add(n);
    }
}
