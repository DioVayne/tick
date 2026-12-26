package nl.detussenpartij.tick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.json.JSONObject;
import org.junit.Test;

public class TickBodyTest {
    @Test
    public void herhalendeTaakStuurtDeGetoondeKeerEnEenActieMee() throws Exception {
        JSONObject task = new JSONObject("{\"id\":\"a\",\"parent_id\":null,\"repeat\":{\"rule\":\"FREQ=WEEKLY\",\"start\":\"2026-11-01T09:00:00.000Z\",\"at\":\"2026-11-15T09:00:00.000Z\"}}");
        JSONObject b = new JSONObject(TickBody.done(task, 1234L));
        assertEquals("2026-11-15T09:00:00.000Z", b.getString("occurrence"));
        assertEquals("android-1234", b.getString("action"));
    }

    @Test
    public void afvinkenStuurtHetMomentVanDeTikMee() throws Exception {
        // Komt de tik pas later aan (offline), dan schuift de server vanaf dit moment door en wint een nieuwere
        // wijziging van elders; ook bij een gewone taak.
        JSONObject task = new JSONObject("{\"id\":\"a\",\"parent_id\":null,\"repeat\":{\"rule\":\"FREQ=DAILY\",\"start\":\"2026-11-01T08:00:00.000Z\",\"at\":\"2026-11-16T08:00:00.000Z\"}}");
        long tick = java.time.Instant.parse("2026-11-16T22:00:00.250Z").toEpochMilli();
        JSONObject b = new JSONObject(TickBody.done(task, tick));
        assertEquals(tick, java.time.Instant.parse(b.getString("at")).toEpochMilli());
        JSONObject plain = new JSONObject(TickBody.done(new JSONObject("{\"id\":\"a\",\"repeat\":null}"), tick));
        assertEquals(tick, java.time.Instant.parse(plain.getString("at")).toEpochMilli());
    }

    @Test
    public void gewoneTaakZonderKeer() throws Exception {
        JSONObject b = new JSONObject(TickBody.done(new JSONObject("{\"id\":\"a\",\"repeat\":null}"), 5L));
        assertFalse(b.has("occurrence"));
        assertEquals("android-5", b.getString("action"));
        assertFalse(new JSONObject(TickBody.done(null, 5L)).has("occurrence"));
    }

    @Test
    public void ongedaanMakenNoemtDezelfdeActieEnHetMomentVanOngedaanMaken() throws Exception {
        JSONObject b = new JSONObject(TickBody.reopen(1234L, 5678L));
        assertEquals("android-1234", b.getString("undo"));
        assertEquals(5678L, java.time.Instant.parse(b.getString("at")).toEpochMilli());
        assertEquals("{}", TickBody.reopen(0L, 0L));
    }

    @Test
    public void bijVersturenGaatDeKlokVanDeTelefoonMee() throws Exception {
        JSONObject b = new JSONObject(TickBody.withSent(TickBody.done(null, 1000L), 9000L));
        assertEquals(9000L, java.time.Instant.parse(b.getString("sent")).toEpochMilli());
        assertEquals(1000L, java.time.Instant.parse(b.getString("at")).toEpochMilli());
        // Zonder `at` (bijvoorbeeld toevoegen) blijft de body zoals hij is.
        assertEquals("{\"title\":\"x\"}", TickBody.withSent("{\"title\":\"x\"}", 9000L));
    }

    @Test
    public void klaarInEenMeldingNoemtDeKeerVanDieMelding() throws Exception {
        // Q-99: de taak is al doorgeschoven naar de 22e; de melding ging over de 15e.
        JSONObject task = new JSONObject("{\"id\":\"a\",\"repeat\":{\"at\":\"2026-11-22T09:00:00.000Z\"}}");
        assertEquals("2026-11-15T09:00:00.000Z",
                new JSONObject(TickBody.done(task, 5L, "2026-11-15T09:00:00.000Z")).getString("occurrence"));
        // Een melding van voor de update (of de widget) heeft geen keer: dan die uit de cache, zoals altijd.
        assertEquals(TickBody.done(task, 5L), TickBody.done(task, 5L, null));
        assertEquals("2026-11-22T09:00:00.000Z", new JSONObject(TickBody.done(task, 5L, null)).getString("occurrence"));
        assertFalse(new JSONObject(TickBody.done(new JSONObject("{\"id\":\"a\"}"), 5L, null)).has("occurrence"));
    }
}
