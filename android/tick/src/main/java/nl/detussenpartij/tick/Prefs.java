package nl.detussenpartij.tick;

import android.content.Context;
import android.content.SharedPreferences;

import nl.detussenpartij.tick.core.account.SessionMark;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Wat de plekmeldingen op de telefoon onthouden: het deel van Prefs.java van de oude app (android/app) dat bij locatie
 * hoort, met hetzelfde bestand ("tick") en dezelfde sleutels. Bij de overstap heeft de nieuwe app hetzelfde pakket en
 * vindt hij deze stand terug; hernoem dus niets (zie LegacyInvariants). De taken zelf, de wachtrij en de sleutel staan
 * hier niet meer: die komen uit de gegevenslaag (LegacyTasks, :core). Sinds mijlpaal 4A staat hier ook wat de widget en
 * snel toevoegen onthouden (het uiterlijk per widget, wat net is afgevinkt, het concept, de agenda), ook met de sleutels
 * van de oude app.
 */
final class Prefs {
    /*
     * Via de applicatie, niet via het scherm: elk scherm heeft zijn eigen weg naar de bestanden, en Android kijkt per
     * weg opnieuw op de schijf of de map er is, ook als het bestand allang gelezen is. Een context die nog geen
     * applicatie heeft (heel vroeg in de start) gaat zelf.
     */
    private static SharedPreferences sp(Context c) {
        Context app = c.getApplicationContext();
        return (app == null ? c : app).getSharedPreferences("tick", Context.MODE_PRIVATE);
    }

    /*
     * Alles wat bij het account hoort, wordt alleen via mine en mineNow bewaard: hoort de thread bij een login die er
     * niet meer is (SessionMark), dan gebeurt er niets en blijft staan wat het volgende account heeft. Wat bij het
     * toestel hoort (het uiterlijk van de widgets, roadOn, arrivals, de updatecontrole) gaat zonder.
     */
    private static boolean mine(SharedPreferences.Editor change) {
        return SessionMark.guarded(change::apply);
    }

    /** Als mine, maar het staat op schijf als dit terugkomt. */
    private static boolean mineNow(SharedPreferences.Editor change) {
        return SessionMark.guarded(change::commit);
    }

    /**
     * Als mineNow, voor wat iemand hier typte of insprak: heeft de server de login beëindigd, dan blijft het ook dan
     * bewaard voor als dezelfde persoon terugkomt, zolang er niemand anders inlogde (wipeAccountData met mayReturn).
     */
    private static boolean mineWaiting(SharedPreferences.Editor change) {
        return SessionMark.guardedWaiting(change::commit);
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
     * mayReturn (niet in de oude app): de server heeft de sleutel ingetrokken, niemand koos voor uitloggen. Wat iemand
     * hier zelf typte, insprak of koos (het concept van Snel toevoegen, een opname, de aangevinkte agenda's)
     * blijft dan voor als dezelfde persoon terugkomt; logt een ander in, dan komt hier een tweede ronde zonder mayReturn.
     */
    static synchronized void wipeAccountData(Context c, boolean mayReturn) {
        SharedPreferences.Editor e = sp(c).edit()
                .remove("locFired").remove("locSynced").remove("locRearm").remove("geoSig").remove("geoIds").remove("condInitial")
                .remove("roadMode").remove("roadModeAt").remove("roadRadii")
                .remove("geoLog").remove("netOutside").remove("geoFullAt")
                .remove("deviceStatus").remove("deviceStatusAt")
                // Widget en snel toevoegen: wat net is afgevinkt, het concept en (van een
                // oudere versie) de agenda zijn van het account. Het
                // uiterlijk van de widgets en "hierna nog een" horen bij het toestel en blijven.
                .remove("pending").remove("pendingRemind").remove("pendingLine").remove("agenda")
                .remove("lastSync")
                // Agenda's van deze telefoon (PhoneCal): de vinkjes zijn van het account.
                .remove("phoneCalsSent").remove("phoneCalsError");
        // Wat de app van voor de overstap van het account bewaarde (docs/switch-over.md); er is er geen, dan doet dit niets.
        for (String key : LegacyInvariants.OLD_WIPED) e.remove(key);
        if (!mayReturn) e.remove("quickDraft").remove("phoneCals").remove("phoneCalsDirty");
        wipe(c, e, mayReturn);
    }

    /**
     * Van wipeAccountData alleen wat de app van voor de overstap niet kent, en dus niet wist als daar iemand anders
     * inlogt. Voor de overname na zo'n terugkeer: al het andere in dit bestand is dan al van de nieuwe persoon.
     */
    static synchronized void wipeOwnData(Context c) {
        wipe(c, sp(c).edit(), false);
    }

    /** Voegt bij e wat alleen deze app kent, en wist het. */
    private static void wipe(Context c, SharedPreferences.Editor e, boolean mayReturn) {
        for (String key : LegacyInvariants.OWN_WIPED) if (!mayReturn || !key.equals("voiceKept")) e.remove(key);
        e.commit();
        if (mayReturn) return;
        File[] spoken = voiceDir(c).listFiles();
        if (spoken != null) for (File f : spoken) f.delete();
    }

    /*
     * Uiterlijk per widget (WidgetLook): tekstgrootte, regelafstand en weergave (Automatisch, Compact, Ruim), onder
     * widget_<id>_font, _spacing en _mode. Tot versie 1.15.9 golden tekstgrootte en regelafstand voor alle widgets samen
     * (fontSp, spacingDp); bij het eerste lezen krijgt elke bestaande widget die waarden (migrateLook).
     */
    static int widgetFont(Context c, int widgetId) {
        migrateLook(c);
        return WidgetLook.clamp(sp(c).getInt(WidgetLook.fontKey(widgetId), WidgetLook.FONT_DEFAULT),
                WidgetLook.FONT_MIN, WidgetLook.FONT_MAX);
    }

    static int widgetSpacing(Context c, int widgetId) {
        migrateLook(c);
        return WidgetLook.clamp(sp(c).getInt(WidgetLook.spacingKey(widgetId), WidgetLook.SPACING_DEFAULT),
                WidgetLook.SPACING_MIN, WidgetLook.SPACING_MAX);
    }

    static int widgetMode(Context c, int widgetId) {
        return WidgetLook.mode(sp(c).getInt(WidgetLook.modeKey(widgetId), WidgetLook.AUTO));
    }

    static void setWidgetLook(Context c, int widgetId, int font, int spacing, int mode) {
        migrateLook(c);
        sp(c).edit().putInt(WidgetLook.fontKey(widgetId), font).putInt(WidgetLook.spacingKey(widgetId), spacing)
                .putInt(WidgetLook.modeKey(widgetId), WidgetLook.mode(mode)).apply();
    }

    /** Eenmalig: de oude algemene tekstgrootte en regelafstand naar elke bestaande widget, daarna weg. */
    static synchronized void migrateLook(Context c) {
        SharedPreferences p = sp(c);
        if (!p.contains(WidgetLook.LEGACY_FONT) && !p.contains(WidgetLook.LEGACY_SPACING)) return;
        Integer font = p.contains(WidgetLook.LEGACY_FONT) ? p.getInt(WidgetLook.LEGACY_FONT, WidgetLook.FONT_DEFAULT) : null;
        Integer spacing = p.contains(WidgetLook.LEGACY_SPACING)
                ? p.getInt(WidgetLook.LEGACY_SPACING, WidgetLook.SPACING_DEFAULT) : null;
        int[] ids = android.appwidget.AppWidgetManager.getInstance(c).getAppWidgetIds(
                new android.content.ComponentName(c, TaskWidgetProvider.class));
        SharedPreferences.Editor e = p.edit();
        for (Map.Entry<String, Integer> kv : WidgetLook.migrate(font, spacing, ids, p.getAll().keySet()).entrySet()) {
            e.putInt(kv.getKey(), kv.getValue());
        }
        e.remove(WidgetLook.LEGACY_FONT).remove(WidgetLook.LEGACY_SPACING).commit();
    }

    /** Wat een widget toont: "" (Alles), WidgetFilter.TODAY of een lijstnaam. Per widget-id. */
    static String widgetView(Context c, int widgetId) {
        return sp(c).getString("widget_" + widgetId + "_view", "");
    }

    /** Een nieuwe keuze: van welke lijst de naam is, zoekt LegacyWidget.follow daarna opnieuw uit. */
    static synchronized void setWidgetView(Context c, int widgetId, String view) {
        sp(c).edit().putString("widget_" + widgetId + "_view", view == null ? "" : view)
                .remove("widget_" + widgetId + "_list").apply();
    }

    /**
     * De vaste id van de lijst die een widget toont, of leeg als die (nog) niet bekend is: een widget van de oude app kent
     * alleen de naam. De naam erbij (widgetView) is hoe de lijst nu heet; zie LegacyWidget.follow.
     */
    static String widgetList(Context c, int widgetId) {
        return sp(c).getString("widget_" + widgetId + "_list", "");
    }

    /** De lijst van een widget heet nu view en heeft deze id; niet als er sinds het lezen (seen) iets anders is gekozen. */
    static synchronized boolean followWidgetList(Context c, int widgetId, String seen, String view, String listId) {
        if (!seen.equals(widgetView(c, widgetId))) return false;
        // De keuze is van het toestel, maar deze naam en id komen uit de lijsten van een account: alleen zolang dat er is.
        return mineNow(sp(c).edit().putString("widget_" + widgetId + "_view", view).putString("widget_" + widgetId + "_list", listId));
    }

    /** Een widget is weg: zijn keuze en zijn uiterlijk ook. */
    static void forgetWidget(Context c, int widgetId) {
        sp(c).edit().remove("widget_" + widgetId + "_view").remove("widget_" + widgetId + "_list").remove(WidgetLook.fontKey(widgetId))
                .remove(WidgetLook.spacingKey(widgetId)).remove(WidgetLook.modeKey(widgetId)).apply();
    }

    /**
     * Moment (ms) van de laatste geslaagde verversing, of 0. Alleen voor de omschrijving van de knop Verversen in de
     * widget (die op de hoofdthread wordt opgebouwd en dan geen database leest); de gegevenslaag houdt zijn eigen tijd bij
     * en LegacyWidget zet deze na elke gelukte ronde.
     */
    static long lastSync(Context c) {
        return sp(c).getLong("lastSync", 0);
    }

    static void setLastSync(Context c, long ms) {
        mine(sp(c).edit().putLong("lastSync", ms));
    }

    /** Taken die net zijn afgevinkt in de widget: id -> tijdstip van de tik (ms). */
    static synchronized JSONObject pending(Context c) {
        try {
            return new JSONObject(sp(c).getString("pending", "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    /**
     * De open taken zoals de widget ze toonde bij de laatste afvinktik (een JSON-array als tekst), of "[]". De
     * gegevenslaag haalt een afgevinkte taak meteen uit de open taken; hieruit zet TaskListService hem zolang het venster
     * van Ongedaan maken loopt terug op zijn plek (UndoPlan.merge). In de oude app deed de cache zelf dat.
     */
    static synchronized String pendingShown(Context c) {
        return sp(c).getString("pendingShown", "[]");
    }

    /** Wat er nu vastgehouden wordt, in een keer gelezen: pending en pendingShown, als tekst. */
    static final class Held {
        final String pending;
        final String shown;

        private Held(String pending, String shown) {
            this.pending = pending;
            this.shown = shown;
        }

        boolean same(Held other) {
            return pending.equals(other.pending) && shown.equals(other.shown);
        }
    }

    static synchronized Held held(Context c) {
        return new Held(pending(c).toString(), pendingShown(c));
    }

    /** De melding die elke widget het laatst toonde en wanneer er het laatst is afgevinkt: zie WidgetStatus.hold. */
    static synchronized JSONObject pendingLine(Context c) {
        try {
            return new JSONObject(sp(c).getString("pendingLine", "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    /** De melding die deze widget nu toont, en onthoudt wat hij toont (WidgetStatus.hold). */
    static synchronized WidgetStatus holdLine(Context c, int widgetId, WidgetStatus current, boolean rows, long now) {
        JSONObject line = pendingLine(c);
        String before = line.toString();
        try {
            WidgetStatus shown = WidgetStatus.hold(line, widgetId, current, rows, now);
            if (!line.toString().equals(before)) mineNow(sp(c).edit().putString("pendingLine", line.toString()));
            return shown;
        } catch (Exception e) {
            return current;
        }
    }

    /** De tik ging niet door: het moment van de tik daarvoor (was: pendingLine van toen) geldt weer. */
    static synchronized void untapLine(Context c, JSONObject was) {
        JSONObject line = pendingLine(c);
        try {
            line.put("at", was.optLong("at")).put("from", was.optLong("from"));
        } catch (Exception e) {
            return;
        }
        mineNow(sp(c).edit().putString("pendingLine", line.toString()));
    }

    /** Een afvinktik op moment now: het moment erbij, en de lijst van dat moment als er nog geen vastgehouden rij was. */
    static synchronized void setPending(Context c, JSONObject pending, String shown, long now) {
        SharedPreferences.Editor e = sp(c).edit().putString("pending", pending.toString());
        try {
            JSONObject line = pendingLine(c);
            WidgetStatus.tapped(line, now);
            e.putString("pendingLine", line.toString());
        } catch (Exception ignored) {
            // dan staat de melding er meteen
        }
        if (shown != null) e.putString("pendingShown", shown);
        // pendingRemind hield in de oude app bij of de server een herhalende taak had doorgeschoven; dat weet de
        // gegevenslaag nu zelf.
        mineNow(e.remove("pendingRemind"));
    }

    /**
     * Haalt weg wat niet meer vastgehouden hoeft: tikken van voor het venster van Ongedaan maken, of alleen de tik van
     * `id` (ongedaan gemaakt). Is er daarna niets meer, dan gaat ook de bewaarde lijst weg. Geeft terug of er iets
     * veranderde.
     */
    static synchronized boolean dropPending(Context c, String id, long now) {
        JSONObject pending = pending(c);
        java.util.List<String> drop = new java.util.ArrayList<>();
        java.util.Iterator<String> keys = pending.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            if (k.equals(id) || now - pending.optLong(k) > UndoPlan.UNDO_WINDOW_MS) drop.add(k);
        }
        if (drop.isEmpty() && pending.length() > 0) return false;
        for (String k : drop) pending.remove(k);
        SharedPreferences.Editor e = sp(c).edit().remove("pendingRemind");
        if (pending.length() == 0) e.remove("pending").remove("pendingShown");
        else e.putString("pending", pending.toString());
        mineNow(e);
        return !drop.isEmpty();
    }

    /** "Hierna nog een toevoegen" in de snelle-taak-popup: na Toevoegen blijft hij open. */
    static boolean quickKeepOpen(Context c) {
        return sp(c).getBoolean("quickKeepOpen", false);
    }

    static void setQuickKeepOpen(Context c, boolean on) {
        sp(c).edit().putBoolean("quickKeepOpen", on).apply();
    }

    /** Concept van de snelle-taak-popup (QuickAddPlan.Draft als JSON), of leeg. */
    static String quickDraft(Context c) {
        return sp(c).getString("quickDraft", "");
    }

    static void setQuickDraft(Context c, String json) {
        if (json == null || json.isEmpty()) mineWaiting(sp(c).edit().remove("quickDraft"));
        else mineWaiting(sp(c).edit().putString("quickDraft", json));
    }

    /**
     * Wat in snel toevoegen is ingesproken en nog geen taken is (VoiceAdd): een opname of de voorbeeldlijst, als JSON;
     * leeg als er niets ligt. Hoort bij het account.
     */
    static String voiceKept(Context c) {
        return sp(c).getString("voiceKept", "");
    }

    /**
     * mark is de login waarvoor ingesproken is. Is er intussen uitgelogd of een ander ingelogd, dan verandert er niets
     * (false): een antwoord dat laat komt, mag niet bij een ander account belanden.
     */
    static boolean setVoiceKept(Context c, SessionMark mark, String json) {
        final boolean[] kept = {false};
        SessionMark.runOn(mark, () -> kept[0] = mineWaiting(json.isEmpty()
                ? sp(c).edit().remove("voiceKept") : sp(c).edit().putString("voiceKept", json)));
        return kept[0];
    }

    /** De map van de opnames. Niet de cache: die mag Android legen terwijl er nog een opname ligt. */
    static File voiceDir(Context c) {
        return new File(c.getFilesDir(), "voice");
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
        mineNow(sp(c).edit().putString("locFired", fired.toString()));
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
        mineNow(sp(c).edit().putString("condInitial", used.toString()));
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
        mineNow(sp(c).edit().putString("locSynced", synced.toString()));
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
        mineNow(sp(c).edit().putString("locRearm", r.toString()));
    }

    /** Vergeet een weggeveegde melding, maar alleen als er intussen geen nieuwere (andere key) voor is. */
    static synchronized void dropLocRearm(Context c, String id, String key) {
        JSONObject r = locRearm(c);
        if (!key.equals(r.optString(id, null))) return;
        r.remove(id);
        mineNow(sp(c).edit().putString("locRearm", r.toString()));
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
        mineNow(sp(c).edit().putString("roadMode", mode).putLong("roadModeAt", at).putString("roadRadii", radiiJson));
    }

    static synchronized void clearRoad(Context c) {
        mineNow(sp(c).edit().remove("roadMode").remove("roadModeAt").remove("roadRadii"));
    }

    /** GeoPlan.signature van de geofences die nu geregistreerd zijn, of leeg als er niets (bekend) staat. */
    static String geoSig(Context c) {
        return sp(c).getString("geoSig", "");
    }

    /** Een lege signature betekent: onbekend wat er staat; dan ook de request-ids vergeten (volgende keer alles). */
    static synchronized void setGeoSig(Context c, String sig) {
        SharedPreferences.Editor e = sp(c).edit();
        if (sig == null || sig.isEmpty()) e.remove("geoSig").remove("geoIds");
        else e.putString("geoSig", sig);
        mine(e);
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
        mine(sp(c).edit().putString("geoSig", sig).putString("geoIds", new JSONArray(ids).toString()));
    }

    static synchronized void removeGeoIds(Context c, List<String> ids) {
        Set<String> now = geoIds(c);
        if (now == null) return;
        now.removeAll(ids);
        mine(sp(c).edit().putString("geoIds", new JSONArray(now).toString()));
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
            mine(sp(c).edit().putString("geoLog", GeoLog.add(geoLog(c), entry)));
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
        mine(sp(c).edit().putString("netOutside", outside.toString()));
    }

    /** Van deze taken is net een melding getoond: niet meer "buiten" (zie NetPlan.without). */
    static synchronized void dropNetOutside(Context c, java.util.Collection<String> taskIds) {
        setNetOutside(c, NetPlan.without(netOutside(c), taskIds));
    }

    /** Moment (ms) waarop alle plekken voor het laatst volledig opnieuw bij Android aangemeld zijn, of 0. */
    static long geoFullAt(Context c) {
        return sp(c).getLong("geoFullAt", 0);
    }

    static void setGeoFullAt(Context c, long ms) {
        mine(sp(c).edit().putLong("geoFullAt", ms));
    }

    /** De laatst aan Tick gemelde apparaatstatus (JSON) en het tijdstip (ms) van die melding. */
    static String deviceStatus(Context c) {
        return sp(c).getString("deviceStatus", "");
    }

    static long deviceStatusAt(Context c) {
        return sp(c).getLong("deviceStatusAt", 0);
    }

    static void setDeviceStatus(Context c, String json, long atMs) {
        mine(sp(c).edit().putString("deviceStatus", json).putLong("deviceStatusAt", atMs));
    }

    /*
     * Agenda's van deze telefoon (PhoneCal, Q-64): de aangevinkte agenda's ("3,7"), of de vinkjes veranderd zijn sinds
     * de laatste gelukte keer, wanneer dat was en de laatste fout. Horen bij het account: wipeAccountData wist ze.
     * Dezelfde sleutels als in de oude app.
     */
    static synchronized String phoneCals(Context c) {
        return sp(c).getString("phoneCals", "");
    }

    static synchronized boolean phoneCalsDirty(Context c) {
        return sp(c).getBoolean("phoneCalsDirty", false);
    }

    static synchronized void setPhoneCals(Context c, String ids, boolean dirty) {
        mineNow(sp(c).edit().putString("phoneCals", ids).putBoolean("phoneCalsDirty", dirty));
    }

    static long phoneCalsSent(Context c) {
        return sp(c).getLong("phoneCalsSent", 0);
    }

    /** Gelukt: de tijd bewaren en de fout wissen. */
    static void setPhoneCalsSent(Context c, long ms) {
        mine(sp(c).edit().putLong("phoneCalsSent", ms).remove("phoneCalsError"));
    }

    static String phoneCalsError(Context c) {
        return sp(c).getString("phoneCalsError", "");
    }

    static void setPhoneCalsError(Context c, String text) {
        mine(sp(c).edit().putString("phoneCalsError", text));
    }

    /**
     * Staat de functie "agenda's van deze telefoon" uit en weet de server dat al? Nieuw in deze app (de oude had geen
     * schakelaar): zo wordt "vergeet de agenda's van deze telefoon" één keer verstuurd en niet bij elke sync opnieuw.
     * Hoort bij het account.
     */
    static boolean phoneCalsOffSent(Context c) {
        return sp(c).getBoolean("phoneCalsOffSent", false);
    }

    static void setPhoneCalsOffSent(Context c, boolean sent) {
        if (sent) mine(sp(c).edit().putBoolean("phoneCalsOffSent", true));
        else mine(sp(c).edit().remove("phoneCalsOffSent"));
    }

    /**
     * Welke agenda's in Tick deze login zelf stuurt (JSON: nummer op de telefoon naar nummer op de server), uit het
     * laatste antwoord. Null zolang de server dat nog niet zei: de oude app bewaarde het niet. Nieuw in deze app.
     */
    static String phoneCalsOwn(Context c) {
        return sp(c).getString("phoneCalsOwn", null);
    }

    static void setPhoneCalsOwn(Context c, String json) {
        if (!java.util.Objects.equals(json, phoneCalsOwn(c))) PhoneCalLinks.INSTANCE.ownChanged();
        if (json != null) mine(sp(c).edit().putString("phoneCalsOwn", json));
        else mine(sp(c).edit().remove("phoneCalsOwn"));
    }

    /** Wat de app onthoudt over agenda's die al via iets anders in Tick staan (LinkMemory in :core). Nieuw in deze app. */
    static synchronized String phoneCalsLinks(Context c) {
        return sp(c).getString("phoneCalsLinks", "");
    }

    static synchronized void setPhoneCalsLinks(Context c, String json) {
        mineNow(sp(c).edit().putString("phoneCalsLinks", json));
    }

    /** Vinkjes en wat erover onthouden wordt in een stap: stopt de app hier, dan horen ze nog bij elkaar. */
    static synchronized void setPhoneCalsAndLinks(Context c, String ids, String json) {
        mineNow(sp(c).edit().putString("phoneCals", ids).putBoolean("phoneCalsDirty", true).putString("phoneCalsLinks", json));
    }

    /** Wanneer (ms) hier is ingelogd, of 0 als dat niet bekend is (ingelogd in een oudere versie of in de oude app). */
    static long phoneCalsLogin(Context c) {
        return sp(c).getLong("phoneCalsLogin", 0);
    }

    static void setPhoneCalsLogin(Context c, long ms) {
        mine(sp(c).edit().putLong("phoneCalsLogin", ms));
    }

    /** Wanneer (ms) de app voor het laatst keek of er een nieuwe versie is (Updates). Hoort bij het toestel. */
    static long updateCheckedAt(Context c) {
        return sp(c).getLong("updateCheckedAt", 0);
    }

    static void setUpdateCheckedAt(Context c, long ms) {
        sp(c).edit().putLong("updateCheckedAt", ms).apply();
    }

    /** De laatste versie waarvoor al een updatemelding kwam, of leeg. */
    static String updateNotified(Context c) {
        return sp(c).getString("updateNotified", "");
    }

    static void setUpdateNotified(Context c, String version) {
        sp(c).edit().putString("updateNotified", version).apply();
    }

    /**
     * Het koppelgeheim (PairNonce) dat de oude app meegaf als hij Tick opende om te koppelen, en wanneer het gemaakt
     * is. Deze app maakt er zelf geen (inloggen gaat in de app); een geheim van de oude app telt na de overstap nog
     * zolang het geldig is.
     */
    static synchronized String pairNonce(Context c) {
        return sp(c).getString("pairNonce", "");
    }

    static synchronized long pairNonceAt(Context c) {
        return sp(c).getLong("pairNonceAt", 0);
    }

    /** Na het koppelen: het geheim is gebruikt. */
    static synchronized void clearPairNonce(Context c) {
        sp(c).edit().remove("pairNonce").remove("pairNonceAt").apply();
    }

    private Prefs() {}
}
