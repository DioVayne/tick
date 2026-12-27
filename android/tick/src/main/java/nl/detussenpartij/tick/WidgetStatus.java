package nl.detussenpartij.tick;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Welke melding de widget bovenaan zijn lijst toont, en wat een tik erop doet. Zonder Android, zodat het testbaar is;
 * TaskListService zet de keuze om in tekst (WidgetRows.status).
 *
 * Gewoon gebruik: geen melding, of hooguit een kleine tijd als de lijst al een tijd niet ververst is. Problemen: een
 * duidelijke melding met een actie (tikvlak minstens 48 dp). De volgorde hieronder is de voorrang: wat bovenaan staat,
 * wint.
 *
 * Zolang een net afgevinkte rij Ongedaan maken toont, blijft de melding zoals hij was (hold): kwam hij er in die tijd bij,
 * dan zakten de rijen en miste een tik op Ongedaan maken de knop.
 */
final class WidgetStatus {
    /** Wat er te melden is, van belangrijk naar onbelangrijk. NONE: niets, dan staat er geen statusregel. */
    enum Kind { PAIR, NOTE, WAITING, OFFLINE, SERVER, EMPTY, STALE, NONE }

    /** Wat een tik op de regel doet. */
    enum Action { NONE, PAIR, RETRY, ADD }

    /** Zo lang toont de widget dat een wijziging niet kon (de server wees hem af); Outbox.NOTE_MS in de oude app. */
    static final long NOTE_MS = 5 * 60_000;
    /** Een wijziging die zo lang wacht (of een ronde die mislukte), noemt de widget; Outbox.QUIET_MS in de oude app. */
    static final long QUIET_MS = 15_000;

    /** Na zo lang zonder geslaagde verversing toont de widget klein de tijd van de laatste. */
    static final long STALE_MS = 60 * 60 * 1000L;

    /** Zo lang na de eerste tik van een reeks houdt afvinken een nieuwe melding hooguit tegen. */
    static final long HOLD_MAX_MS = 30_000;

    final Kind kind;
    final Action action;
    /** Wat er staat; leeg tot with. */
    final String text;

    private WidgetStatus(Kind kind, String text) {
        this.kind = kind;
        this.text = text;
        switch (kind) {
            case PAIR: action = Action.PAIR; break;
            case WAITING: case OFFLINE: case SERVER: action = Action.RETRY; break;
            case EMPTY: action = Action.ADD; break;
            default: action = Action.NONE;
        }
    }

    /** Dezelfde melding, met zijn tekst. */
    WidgetStatus with(String words) {
        return new WidgetStatus(kind, words);
    }

    /** Is er een regel te tonen? */
    boolean visible() {
        return kind != Kind.NONE;
    }

    /** Rood: er ging iets mis dat de gebruiker moet weten. Wachten en leeg zijn rustig (grijs). */
    boolean alert() {
        return kind == Kind.NOTE || kind == Kind.OFFLINE || kind == Kind.SERVER;
    }

    /**
     * De keuze.
     *
     * @param paired     de telefoon heeft een sleutel
     * @param noteActive de server wees net een wijziging af en die melding is nog vers (NOTE_MS)
     * @param waiting    aantal wijzigingen in de wachtrij
     * @param error      de laatste verversing mislukte
     * @param offline    die fout was geen verbinding (anders: een fout van de server)
     * @param empty      de widget toont geen taken
     * @param lastSyncMs laatste geslaagde verversing (ms), of 0
     * @param nowMs      nu (ms)
     */
    static WidgetStatus decide(boolean paired, boolean noteActive, int waiting, boolean error, boolean offline,
                               boolean empty, long lastSyncMs, long nowMs) {
        return new WidgetStatus(kind(paired, noteActive, waiting, error, offline, empty, lastSyncMs, nowMs), "");
    }

    private static Kind kind(boolean paired, boolean noteActive, int waiting, boolean error, boolean offline,
                             boolean empty, long lastSyncMs, long nowMs) {
        if (!paired) return Kind.PAIR;
        if (noteActive) return Kind.NOTE;
        // Wijzigingen in de wachtrij gaan vanzelf weg; de tik probeert het meteen opnieuw.
        if (waiting > 0) return Kind.WAITING;
        if (error) return offline ? Kind.OFFLINE : Kind.SERVER;
        if (empty) return Kind.EMPTY;
        // Nooit ververst, of al lang niet: klein de tijd (zonder actie; de knop Verversen staat erboven).
        if (lastSyncMs > 0 && nowMs - lastSyncMs > STALE_MS) return Kind.STALE;
        return Kind.NONE;
    }

    // De stand (Prefs.pendingLine): "at" en "from" zijn de laatste tik en de eerste van zijn reeks (ms), en per widget-id
    // staat er welke melding hij het laatst toonde ("k") en met welke tekst ("t").

    /** Een afvinktik op moment now. Tikken binnen elkaars venster zijn een reeks. */
    static void tapped(JSONObject state, long now) throws JSONException {
        if (!within(now, state.optLong("at"), UndoPlan.UNDO_WINDOW_MS)) state.put("from", now);
        state.put("at", now);
    }

    /**
     * De melding die deze widget nu toont. Loopt het venster van Ongedaan maken nog (ook als er intussen ongedaan is
     * gemaakt), dan die van voor de tik, met dezelfde tekst: zo komt, gaat of groeit er niets boven de rijen. Anders
     * current, en die onthoudt state voor de volgende tik.
     *
     * Wel meteen: niet ingelogd, een widget zonder rijen (er is niets dat zakt), en iets anders dan "geen taken" zodra er
     * weer een taak staat. Wie blijft afvinken, houdt een melding hooguit HOLD_MAX_MS tegen.
     */
    static WidgetStatus hold(JSONObject state, int widgetId, WidgetStatus current, boolean rows, long now) throws JSONException {
        JSONObject stood = state.optJSONObject(String.valueOf(widgetId));
        if (stood != null && rows && current.kind != Kind.PAIR && !Kind.EMPTY.name().equals(stood.optString("k"))
                && within(now, state.optLong("at"), UndoPlan.UNDO_WINDOW_MS) && within(now, state.optLong("from"), HOLD_MAX_MS)) {
            return new WidgetStatus(Kind.valueOf(stood.getString("k")), stood.optString("t"));
        }
        state.put(String.valueOf(widgetId), new JSONObject().put("k", current.kind.name()).put("t", current.text));
        return current;
    }

    /** Is moment then hooguit ms geleden? Niet als het nog moet komen: de klok is teruggezet. */
    private static boolean within(long now, long then, long ms) {
        return then > 0 && now >= then && now - then <= ms;
    }
}
