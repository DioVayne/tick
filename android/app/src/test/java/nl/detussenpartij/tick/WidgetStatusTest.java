package nl.detussenpartij.tick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

public class WidgetStatusTest {
    private static final long NOW = 1_800_000_000_000L;
    private static final long FRESH = NOW - 5 * 60 * 1000L;
    private static final long OLD = NOW - 2 * 60 * 60 * 1000L;

    private static WidgetStatus decide(boolean paired, boolean note, int waiting, boolean error, boolean offline,
                                       boolean empty, long last) {
        return WidgetStatus.decide(paired, note, waiting, error, offline, empty, last, NOW);
    }

    @Test
    public void gewoonGebruikToontNiets() {
        WidgetStatus s = decide(true, false, 0, false, false, false, FRESH);
        assertEquals(WidgetStatus.Kind.NONE, s.kind);
        assertFalse(s.visible());
        // Nog nooit ververst (net gekoppeld): ook niets; de eerste verversing komt zo.
        assertEquals(WidgetStatus.Kind.NONE, decide(true, false, 0, false, false, false, 0).kind);
    }

    @Test
    public void oudeLijstToontKleinDeTijd() {
        WidgetStatus s = decide(true, false, 0, false, false, false, OLD);
        assertEquals(WidgetStatus.Kind.STALE, s.kind);
        assertEquals(WidgetStatus.Action.NONE, s.action);
        assertFalse(s.alert());
        // Precies op de grens nog niet.
        assertEquals(WidgetStatus.Kind.NONE,
                WidgetStatus.decide(true, false, 0, false, false, false, NOW - WidgetStatus.STALE_MS, NOW).kind);
    }

    @Test
    public void nietGekoppeldWintAltijd() {
        WidgetStatus s = decide(false, true, 3, true, true, true, OLD);
        assertEquals(WidgetStatus.Kind.PAIR, s.kind);
        assertEquals(WidgetStatus.Action.PAIR, s.action);
    }

    @Test
    public void afgewezenWijzigingVoorWachtrij() {
        WidgetStatus s = decide(true, true, 2, true, true, true, OLD);
        assertEquals(WidgetStatus.Kind.NOTE, s.kind);
        assertEquals(WidgetStatus.Action.NONE, s.action);
        assertTrue(s.alert());
    }

    @Test
    public void wachtrijIsRustigMetOpnieuwProberen() {
        WidgetStatus s = decide(true, false, 2, true, true, true, OLD);
        assertEquals(WidgetStatus.Kind.WAITING, s.kind);
        assertEquals(WidgetStatus.Action.RETRY, s.action);
        assertFalse(s.alert());
    }

    @Test
    public void geenVerbindingOfServerfoutMetOpnieuwProberen() {
        WidgetStatus off = decide(true, false, 0, true, true, true, OLD);
        assertEquals(WidgetStatus.Kind.OFFLINE, off.kind);
        assertEquals(WidgetStatus.Action.RETRY, off.action);
        assertTrue(off.alert());
        WidgetStatus server = decide(true, false, 0, true, false, false, FRESH);
        assertEquals(WidgetStatus.Kind.SERVER, server.kind);
        assertEquals(WidgetStatus.Action.RETRY, server.action);
    }

    @Test
    public void legeLijstBiedtToevoegen() {
        WidgetStatus s = decide(true, false, 0, false, false, true, OLD);
        assertEquals(WidgetStatus.Kind.EMPTY, s.kind);
        assertEquals(WidgetStatus.Action.ADD, s.action);
        assertFalse(s.alert());
    }

    // ---------- de melding tijdens Ongedaan maken ----------

    private static final long WINDOW = UndoPlan.UNDO_WINDOW_MS;
    private static final WidgetStatus NOTHING = decide(true, false, 0, false, false, false, FRESH);
    private static final WidgetStatus WAITING = decide(true, false, 1, true, true, false, FRESH).with("1 wijziging");
    private static final WidgetStatus TWO = decide(true, false, 2, true, true, false, FRESH).with("2 wijzigingen");
    private static final WidgetStatus EMPTY = decide(true, false, 0, false, false, true, FRESH).with("Geen taken");
    private static final WidgetStatus PAIR = decide(false, false, 0, false, false, false, 0).with("Log in");

    /** De tekst die widget 7 toont, met taken eronder. */
    private static String shown(JSONObject state, WidgetStatus current, long now) throws Exception {
        return WidgetStatus.hold(state, 7, current, true, now).text;
    }

    @Test
    public void eenNieuweMeldingWachtTotHetVensterVoorbijIs() throws Exception {
        JSONObject state = new JSONObject();
        assertEquals("", shown(state, NOTHING, NOW));
        WidgetStatus.tapped(state, NOW);
        assertEquals(WidgetStatus.Kind.NONE, WidgetStatus.hold(state, 7, WAITING, true, NOW + 10).kind);
        assertEquals("", shown(state, WAITING, NOW + WINDOW));
        WidgetStatus after = WidgetStatus.hold(state, 7, WAITING, true, NOW + WINDOW + 1);
        assertEquals("1 wijziging", after.text);
        assertEquals(WidgetStatus.Action.RETRY, after.action);
    }

    @Test
    public void eenMeldingDieErStondBlijftMetDezelfdeTekstEnActie() throws Exception {
        JSONObject state = new JSONObject();
        shown(state, WAITING, NOW);
        WidgetStatus.tapped(state, NOW);
        assertEquals("1 wijziging", shown(state, TWO, NOW + 1_000));
        WidgetStatus held = WidgetStatus.hold(state, 7, NOTHING, true, NOW + 2_000);
        assertEquals("1 wijziging", held.text);
        assertEquals(WidgetStatus.Action.RETRY, held.action);
        assertEquals("", shown(state, NOTHING, NOW + WINDOW + 1));
    }

    @Test
    public void eenReeksTikkenHoudtHetHooguitEenHalveMinuutTegen() throws Exception {
        JSONObject state = new JSONObject();
        shown(state, NOTHING, NOW);
        long t = NOW;
        for (; t <= NOW + WidgetStatus.HOLD_MAX_MS; t += 5_000) {
            WidgetStatus.tapped(state, t);
            assertEquals("na " + (t - NOW), "", shown(state, WAITING, t));
        }
        WidgetStatus.tapped(state, t);
        assertEquals("1 wijziging", shown(state, WAITING, t));
        // Na een pauze is het een nieuwe reeks, met wat er dan staat.
        t += WINDOW + 1;
        WidgetStatus.tapped(state, t);
        assertEquals("1 wijziging", shown(state, NOTHING, t + 1));
    }

    @Test
    public void nietIngelogdEnLeegWachtenNiet() throws Exception {
        JSONObject state = new JSONObject();
        shown(state, WAITING, NOW);
        WidgetStatus.tapped(state, NOW);
        assertEquals("Log in", shown(state, PAIR, NOW + 1));
        // Geen rijen meer: er is niets dat kan zakken.
        state = new JSONObject();
        shown(state, NOTHING, NOW);
        WidgetStatus.tapped(state, NOW);
        assertEquals("Geen taken", WidgetStatus.hold(state, 7, EMPTY, false, NOW + 1).text);
        // Er kwam weer een taak: "geen taken" blijft er niet boven staan.
        assertEquals("", shown(state, NOTHING, NOW + 2));
    }

    @Test
    public void elkeWidgetHeeftZijnEigenMelding() throws Exception {
        JSONObject state = new JSONObject();
        shown(state, NOTHING, NOW);
        WidgetStatus.hold(state, 8, WAITING, true, NOW);
        WidgetStatus.tapped(state, NOW);
        assertEquals("", shown(state, TWO, NOW + 1));
        assertEquals("1 wijziging", WidgetStatus.hold(state, 8, TWO, true, NOW + 1).text);
        // Een widget die nog nooit iets toonde, houdt niets tegen.
        assertEquals("2 wijzigingen", WidgetStatus.hold(state, 9, TWO, true, NOW + 1).text);
    }

    @Test
    public void eenTeruggezetteKlokHoudtNietsTegen() throws Exception {
        JSONObject state = new JSONObject();
        shown(state, NOTHING, NOW);
        WidgetStatus.tapped(state, NOW);
        assertEquals("1 wijziging", shown(state, WAITING, NOW - 60_000));
    }
}
