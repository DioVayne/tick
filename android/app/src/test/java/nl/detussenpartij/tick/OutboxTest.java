package nl.detussenpartij.tick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class OutboxTest {
    private static final long T = 1_700_000_000_000L;

    private static JSONObject done(String id, long at) {
        return Outbox.op(Outbox.DONE, id, TickBody.done(null, at), at, at, "Taak " + id, null);
    }

    private static JSONObject create(String id, long at) throws Exception {
        JSONObject body = new JSONObject().put("id", id).put("title", "Nieuw " + id);
        return Outbox.op(Outbox.CREATE, id, body.toString(), at, at, "Nieuw " + id, QuickAddPlan.localTask(body, "2026-11-11T10:00:00Z"));
    }

    private static String kinds(JSONArray ops) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < ops.length(); i++) {
            JSONObject o = ops.optJSONObject(i);
            if (s.length() > 0) s.append(',');
            s.append(o.optString("op")).append(':').append(o.optString("id"));
        }
        return s.toString();
    }

    private static String ids(JSONArray tasks) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < tasks.length(); i++) s.append(tasks.optJSONObject(i).optString("id"));
        return s.toString();
    }

    private static final Set<String> NONE = Collections.emptySet();

    @Test
    public void ongedaanVoorVersturenHaaltHetAfvinkenWeg() {
        JSONArray ops = new JSONArray();
        Outbox.add(ops, done("a", T));
        assertTrue(Outbox.cancelDone(ops, "a", T));
        assertEquals(0, ops.length());
    }

    @Test
    public void ongedaanTerwijlHetOnderwegIsLaatHetStaan() {
        JSONArray ops = new JSONArray();
        JSONObject op = done("a", T);
        Outbox.add(ops, op);
        Outbox.markSending(ops, op.optString("k"), true);
        assertFalse(Outbox.cancelDone(ops, "a", T)); // dan moet er een reopen achteraan
        assertEquals(1, ops.length());
    }

    @Test
    public void ongedaanNaEenPogingZonderAntwoordStuurtEenReopen() {
        // Het verzoek ging weg maar het antwoord kwam niet aan (geen verbinding of time-out): de server kan hem al
        // verwerkt hebben. Lokaal wissen zou de taak op de server afgevinkt laten.
        for (Outbox.Outcome o : new Outbox.Outcome[] {Outbox.Outcome.OFFLINE, Outbox.Outcome.RETRY}) {
            JSONArray ops = new JSONArray();
            JSONObject op = done("a", T);
            Outbox.add(ops, op);
            Outbox.markSending(ops, op.optString("k"), true);
            Outbox.settle(ops, op.optString("k"), o, T + 1);
            assertFalse(o.name(), Outbox.cancelDone(ops, "a", T)); // dan moet er een reopen achteraan
            assertEquals(1, ops.length()); // het afvinken blijft staan, de reopen komt erna
        }
    }

    @Test
    public void ongedaanVanEenAndereTikHaaltNietsWeg() {
        JSONArray ops = new JSONArray();
        Outbox.add(ops, done("a", T));
        assertFalse(Outbox.cancelDone(ops, "a", T + 1));
        assertFalse(Outbox.cancelDone(ops, "b", T));
        assertEquals(1, ops.length());
    }

    @Test
    public void volgendeHoudtDeVolgordePerTaak() throws Exception {
        JSONArray ops = new JSONArray();
        Outbox.add(ops, create("n", T));
        Outbox.add(ops, done("n", T + 1));
        Outbox.add(ops, done("b", T + 2));
        assertEquals(Outbox.CREATE, Outbox.next(ops, T + 5, false, NONE).optString("op"));
        // Het toevoegen mislukte net (serverfout): de afvinktik van dezelfde taak wacht, een andere taak niet.
        Set<String> skip = new HashSet<>();
        skip.add("n");
        assertEquals("b", Outbox.next(ops, T + 5, false, skip).optString("id"));
    }

    private static JSONObject sub(String id, String parent, long at) throws Exception {
        JSONObject body = new JSONObject().put("id", id).put("title", "Sub " + id).put("parent_id", parent);
        return Outbox.op(Outbox.CREATE, id, body.toString(), at, at, "Sub " + id, null);
    }

    @Test
    public void subtaakWachtOpZijnHoofdtaak() throws Exception {
        JSONArray ops = new JSONArray();
        JSONObject p = create("p", T);
        Outbox.add(ops, p);
        Outbox.add(ops, sub("s", "p", T));
        Outbox.add(ops, done("b", T + 1));
        assertEquals("p", Outbox.parentOf(ops.optJSONObject(1)));
        assertNull(Outbox.parentOf(p));
        // De hoofdtaak mislukte net: zijn subtaak wacht, een andere taak niet.
        Set<String> skip = new HashSet<>();
        skip.add("p");
        assertEquals("b", Outbox.next(ops, T + 5, false, skip).optString("id"));
        // Hoofdtaak moet nog wachten (serverfout): subtaak ook, en de volgende keer is die van de hoofdtaak.
        Outbox.settle(ops, p.optString("k"), Outbox.Outcome.RETRY, T);
        Outbox.settle(ops, ops.optJSONObject(2).optString("k"), Outbox.Outcome.SENT, T);
        assertNull(Outbox.next(ops, T + 10, false, NONE));
        assertEquals(T + Outbox.BACKOFF_MS, Outbox.nextDue(ops, T));
        // Hoofdtaak aangekomen: dan de subtaak.
        Outbox.settle(ops, p.optString("k"), Outbox.Outcome.SENT, T + Outbox.BACKOFF_MS);
        assertEquals("s", Outbox.next(ops, T + Outbox.BACKOFF_MS, false, NONE).optString("id"));
    }

    @Test
    public void afgewezenHoofdtaakNeemtZijnSubtakenMee() throws Exception {
        JSONArray ops = new JSONArray();
        JSONObject p = create("p", T);
        Outbox.add(ops, p);
        Outbox.add(ops, sub("s1", "p", T));
        Outbox.add(ops, done("b", T + 1));
        Outbox.add(ops, sub("s2", "p", T));
        assertEquals(3, Outbox.settle(ops, p.optString("k"), Outbox.Outcome.DROPPED, T + 2).size());
        assertEquals("done:b", kinds(ops));
    }

    @Test
    public void wachttijdSlaatDieTaakOverBehalveMetForce() {
        JSONArray ops = new JSONArray();
        JSONObject a = done("a", T);
        Outbox.add(ops, a);
        Outbox.add(ops, Outbox.op(Outbox.REOPEN, "a", TickBody.reopen(T, T), T, T, "", null));
        Outbox.settle(ops, a.optString("k"), Outbox.Outcome.RETRY, T);
        assertNull(Outbox.next(ops, T + 1000, false, NONE)); // ook de reopen van a wacht
        assertEquals(Outbox.DONE, Outbox.next(ops, T + 1000, true, NONE).optString("op"));
        assertEquals(Outbox.DONE, Outbox.next(ops, T + Outbox.BACKOFF_MS, false, NONE).optString("op"));
    }

    @Test
    public void uitkomstPerStatus() {
        assertEquals(Outbox.Outcome.SENT, Outbox.outcome(200, ""));
        assertEquals(Outbox.Outcome.SENT, Outbox.outcome(201, ""));
        assertEquals(Outbox.Outcome.OFFLINE, Outbox.outcome(-1, ""));
        assertEquals(Outbox.Outcome.STOP, Outbox.outcome(401, TICK));
        for (int code : new int[] {500, 503, 429, 408, 425}) assertEquals(Outbox.Outcome.RETRY, Outbox.outcome(code, TICK));
        // 403: niet meer gedeeld, 404: verwijderd
        for (int code : new int[] {403, 404, 409, 400}) assertEquals(Outbox.Outcome.DROPPED, Outbox.outcome(code, TICK));
    }

    private static final String TICK = "{\"error\":\"Weg\",\"key\":\"err.not_found\",\"vars\":{}}";
    private static final String OLD_TICK = "{\"error\":\"Weg\"}";

    @Test
    public void eenAntwoordDatNietVanTickIsLaatDeWijzigingStaan() {
        for (String body : new String[] {"", "<html>Just a moment...</html>", "error code: 1020", "{\"key\":\"blocked\"}", OLD_TICK}) {
            for (int code : new int[] {302, 307, 400, 401, 403, 404, 409, 425}) {
                assertEquals(code + " " + body, Outbox.Outcome.RETRY, Outbox.outcome(code, body));
            }
        }
    }

    @Test
    public void eenOudereTickWordtNaEenDagOpgegeven() {
        JSONArray ops = new JSONArray();
        JSONObject a = done("a", T);
        Outbox.add(ops, a);
        String k = a.optString("k");
        // Vaak geprobeerd in korte tijd (elke tik van de gebruiker): nog niet.
        for (int i = 0; i < 20; i++) assertFalse(Outbox.giveUp(ops, k, 404, OLD_TICK, T + i));
        assertFalse(Outbox.giveUp(ops, k, 404, OLD_TICK, T + Outbox.GIVE_UP_MS - 1));
        // Een webpagina, een 401 of een serverfout telt nooit, hoe lang het ook duurt.
        assertFalse(Outbox.giveUp(ops, k, 403, "<html>", T + 10 * Outbox.GIVE_UP_MS));
        assertFalse(Outbox.giveUp(ops, k, 401, OLD_TICK, T + 10 * Outbox.GIVE_UP_MS));
        assertFalse(Outbox.giveUp(ops, k, 500, OLD_TICK, T + 10 * Outbox.GIVE_UP_MS));
        assertTrue(Outbox.giveUp(ops, k, 404, OLD_TICK, T + Outbox.GIVE_UP_MS));
        // Lang uit gestaan: een paar keer proberen hoort er ook bij.
        JSONArray other = new JSONArray();
        JSONObject b = done("b", T);
        Outbox.add(other, b);
        assertFalse(Outbox.giveUp(other, b.optString("k"), 404, OLD_TICK, T));
        assertFalse(Outbox.giveUp(other, b.optString("k"), 404, OLD_TICK, T + 2 * Outbox.GIVE_UP_MS));
    }

    @Test
    public void klokTeruggezetWachtNietOpDeOudeTijd() {
        JSONArray ops = new JSONArray();
        JSONObject a = done("a", T);
        Outbox.add(ops, a);
        Outbox.settle(ops, a.optString("k"), Outbox.Outcome.RETRY, T);
        long back = T - 24 * 60 * 60_000L;
        assertEquals("a", Outbox.next(ops, back, false, NONE).optString("id"));
        assertEquals(0, Outbox.nextDue(ops, back));
        // Een gewone wachttijd geldt nog.
        assertNull(Outbox.next(ops, T + 1, false, NONE));
    }

    @Test
    public void statusUitDeFoutmeldingVanApi() {
        assertEquals(404, Outbox.httpCode("HTTP 404"));
        assertEquals(-1, Outbox.httpCode("Unable to resolve host"));
        assertEquals(-1, Outbox.httpCode(null));
        assertEquals(-1, Outbox.httpCode("HTTP x"));
    }

    @Test
    public void wachttijdLooptOpMetEenGrens() {
        assertEquals(30_000, Outbox.backoff(1, Outbox.Outcome.RETRY));
        assertEquals(60_000, Outbox.backoff(2, Outbox.Outcome.RETRY));
        assertEquals(Outbox.MAX_SERVER_BACKOFF_MS, Outbox.backoff(30, Outbox.Outcome.RETRY));
        assertEquals(Outbox.MAX_OFFLINE_BACKOFF_MS, Outbox.backoff(30, Outbox.Outcome.OFFLINE));
        assertEquals(Outbox.MAX_OFFLINE_BACKOFF_MS, Outbox.backoff(5, Outbox.Outcome.OFFLINE));
    }

    @Test
    public void gelukteGaatWegMisluktePogingTelt() {
        JSONArray ops = new JSONArray();
        JSONObject a = done("a", T);
        Outbox.add(ops, a);
        Outbox.markSending(ops, a.optString("k"), true);
        assertTrue(Outbox.settle(ops, a.optString("k"), Outbox.Outcome.OFFLINE, T).isEmpty());
        JSONObject left = ops.optJSONObject(0);
        assertEquals(1, left.optInt("tries"));
        assertEquals(T + Outbox.BACKOFF_MS, left.optLong("next"));
        assertFalse(left.optBoolean("sending"));
        List<JSONObject> gone = Outbox.settle(ops, a.optString("k"), Outbox.Outcome.SENT, T);
        assertEquals(1, gone.size());
        assertEquals(0, ops.length());
    }

    @Test
    public void afgewezenNeemtDeRestVanDieTaakMee() throws Exception {
        JSONArray ops = new JSONArray();
        JSONObject n = create("n", T);
        Outbox.add(ops, n);
        Outbox.add(ops, done("b", T + 1));
        Outbox.add(ops, done("n", T + 2));
        List<JSONObject> gone = Outbox.settle(ops, n.optString("k"), Outbox.Outcome.DROPPED, T + 3);
        assertEquals(2, gone.size());
        assertEquals(Outbox.CREATE, gone.get(0).optString("op"));
        assertEquals("done:b", kinds(ops));
    }

    @Test
    public void wachtendAlleenAlsHetLangerDuurt() {
        JSONArray ops = new JSONArray();
        assertEquals(0, Outbox.waiting(ops, T));
        Outbox.add(ops, done("a", T));
        Outbox.add(ops, done("b", T));
        assertEquals(0, Outbox.waiting(ops, T + 1000)); // gaat gewoon even
        assertEquals(2, Outbox.waiting(ops, T + Outbox.QUIET_MS + 1));
        Outbox.settle(ops, ops.optJSONObject(0).optString("k"), Outbox.Outcome.OFFLINE, T + 10);
        assertEquals(2, Outbox.waiting(ops, T + 20)); // al eens mislukt: meteen noemen
    }

    @Test
    public void volgendeKeerIsDeVroegsteVanDeEersteItemsPerTaak() {
        JSONArray ops = new JSONArray();
        assertEquals(-1, Outbox.nextDue(ops, T));
        JSONObject a = done("a", T);
        Outbox.add(ops, a);
        Outbox.add(ops, Outbox.op(Outbox.REOPEN, "a", TickBody.reopen(T, T), T, T, "", null)); // next 0, maar wacht op a
        Outbox.settle(ops, a.optString("k"), Outbox.Outcome.RETRY, T);
        assertEquals(T + Outbox.BACKOFF_MS, Outbox.nextDue(ops, T));
        Outbox.add(ops, done("b", T));
        assertEquals(0, Outbox.nextDue(ops, T));
    }

    @Test
    public void afvinkenInDeWachtrijHoudtDeTaakVerborgen() throws Exception {
        JSONArray ops = new JSONArray();
        Outbox.add(ops, done("a", T));
        Outbox.add(ops, create("n", T));
        assertEquals(Collections.singleton("a"), Outbox.doneIds(ops));
    }

    @Test
    public void toegevoegdeTakenStaanNaDeVastgezetteNieuwsteEerst() throws Exception {
        JSONArray server = new JSONArray()
                .put(new JSONObject().put("id", "p").put("pinned", true).put("parent_id", JSONObject.NULL))
                .put(new JSONObject().put("id", "x").put("pinned", false).put("parent_id", JSONObject.NULL));
        JSONArray ops = new JSONArray();
        Outbox.add(ops, create("1", T));
        Outbox.add(ops, done("x", T));
        Outbox.add(ops, create("2", T + 1));
        assertEquals("p21x", ids(Outbox.withLocal(server, ops)));
        // Kent de server hem al, dan blijft die van de server staan.
        JSONArray known = new JSONArray().put(new JSONObject().put("id", "1").put("title", "van de server"));
        JSONArray merged = Outbox.withLocal(known, ops);
        assertEquals("21", ids(merged));
        assertEquals("van de server", merged.optJSONObject(1).optString("title"));
    }

    @Test
    public void vervangenEnWeghalen() throws Exception {
        JSONArray list = new JSONArray()
                .put(new JSONObject().put("id", "a").put("title", "lokaal"))
                .put(new JSONObject().put("id", "b"));
        JSONArray r = Outbox.replace(list, new JSONObject().put("id", "a").put("title", "server"));
        assertEquals("server", r.optJSONObject(0).optString("title"));
        assertEquals("b", ids(Outbox.without(list, "a")));
    }

    @Test
    public void padPerSoort() throws Exception {
        assertEquals("/api/tasks/a%20b/done", Outbox.path(done("a b", T), "a%20b"));
        assertEquals("/api/tasks/a/reopen", Outbox.path(Outbox.op(Outbox.REOPEN, "a", "{}", T, T, "", null), "a"));
        assertEquals("/api/tasks", Outbox.path(create("n", T), "n"));
    }

    @Test
    public void afvinkenDraagtHetActieId() throws Exception {
        JSONObject op = done("a", T);
        assertEquals("android-" + T, new JSONObject(op.optString("body")).optString("action"));
    }

    /** Q-115: wie doorduwt, slaat zijn eigen wachttijd over, nooit die van de server. */
    @Test
    public void deWachttijdVanDeServerGeldtAltijd() throws Exception {
        for (Outbox.Push push : Outbox.Push.values()) {
            JSONArray ops = new JSONArray();
            JSONObject a = Outbox.op(Outbox.DONE, "a", "{}", T, T, "A", null);
            ops.put(a);
            String k = a.optString("k");
            Outbox.settle(ops, k, Outbox.Outcome.OFFLINE, T);
            assertEquals("geen verbinding", push != Outbox.Push.DUE, Outbox.next(ops, T + 1, push, new HashSet<>()) != null);
            Outbox.settle(ops, k, Outbox.Outcome.RETRY, T, Outbox.asked(503, 0));
            assertEquals("503", push == Outbox.Push.ALL, Outbox.next(ops, T + 1, push, new HashSet<>()) != null);
            Outbox.settle(ops, k, Outbox.Outcome.RETRY, T, Outbox.asked(503, 600_000));
            assertEquals("Retry-After", null, Outbox.next(ops, T + 599_000, push, new HashSet<>()));
            assertEquals(T + 600_000, Outbox.nextDue(ops, T));
            assertTrue(Outbox.next(ops, T + 600_000, push, new HashSet<>()) != null);
        }
        assertEquals(30_000, Outbox.asked(429, 0));
        assertEquals(Outbox.MAX_SERVER_BACKOFF_MS, Outbox.asked(503, 99_999_999));
        assertEquals(120_000, Api.retryAfter("120", 0, T));
        assertEquals(5_000, Api.retryAfter("Mon, 28 Dec 2026 05:00:00 GMT", T + 5_000, T));
        assertEquals(0, Api.retryAfter(null, 0, T));
    }
}
