package nl.detussenpartij.tick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

public class PhoneCalPlanTest {
    private static Set<String> set(String... ids) {
        return new LinkedHashSet<>(Arrays.asList(ids));
    }

    @Test
    public void heleDagGaatAlsDatum() throws Exception {
        long dec20 = 1797724800000L; // 2026-12-20T00:00:00Z
        JSONObject e = PhoneCalPlan.event("Verjaardag", dec20, dec20 + PhoneCalPlan.DAY, true, 0);
        assertEquals("2026-12-20", e.getString("start"));
        assertEquals("2026-12-21", e.getString("end"));
        assertTrue(e.getBoolean("allDay"));
        assertFalse(e.getBoolean("free"));
    }

    @Test
    public void heleDagZonderEindKrijgtEenDag() throws Exception {
        long dec20 = 1797724800000L;
        assertEquals("2026-12-21", PhoneCalPlan.event("x", dec20, dec20, true, 0).getString("end"));
    }

    @Test
    public void metTijdInMillisEnVrij() throws Exception {
        JSONObject e = PhoneCalPlan.event(null, 1000, 500, false, PhoneCalPlan.AVAILABILITY_FREE);
        assertEquals("", e.getString("title"));
        assertEquals(1000, e.getLong("start"));
        assertEquals(1000, e.getLong("end"));
        assertTrue(e.getBoolean("free"));
    }

    @Test
    public void afgezegdOfAfgewezenTeltNiet() {
        assertTrue(PhoneCalPlan.skip(PhoneCalPlan.STATUS_CANCELED, 0));
        assertTrue(PhoneCalPlan.skip(0, PhoneCalPlan.ATTENDEE_DECLINED));
        assertFalse(PhoneCalPlan.skip(1, 1));
    }

    @Test
    public void bodyMetAgendasEnHooguit500Afspraken() throws Exception {
        PhoneCalPlan.Cal cal = new PhoneCalPlan.Cal("3", "Werk");
        for (int i = 0; i < 600; i++) cal.events.add(PhoneCalPlan.event("a", i, i + 1, false, 0));
        JSONObject b = new JSONObject(PhoneCalPlan.body("Pixel 9", true, Collections.singletonList(cal)));
        assertEquals("Pixel 9", b.getString("device"));
        assertTrue(b.getBoolean("select"));
        JSONArray cals = b.getJSONArray("calendars");
        assertEquals("3", cals.getJSONObject(0).getString("id"));
        assertEquals("Werk", cals.getJSONObject(0).getString("name"));
        assertEquals(500, cals.getJSONObject(0).getJSONArray("events").length());
    }

    @Test
    public void ontkoppeldOpDePcGaatOokOpDeTelefoonUit() throws Exception {
        Set<String> known = PhoneCalPlan.known("{\"feeds\":[{\"id\":\"x\",\"cal\":\"7\"}]}");
        assertEquals(set("7"), known);
        assertEquals(set("7"), PhoneCalPlan.keep(set("3", "7"), known));
        assertEquals(set(), PhoneCalPlan.known("{\"feeds\":[]}")); // echt niets meer: alles gaat uit
    }

    @Test
    public void antwoordZonderGeldigeLijstWistDeVinkjesNiet() {
        for (String res : new String[] {"{}", "{\"feeds\":null}", "{\"feeds\":\"x\"}", "{\"feeds\":[null]}", "{\"feeds\":[{\"id\":\"y\"}]}", "<html>"}) {
            try {
                PhoneCalPlan.known(res);
            } catch (org.json.JSONException e) {
                continue;
            }
            org.junit.Assert.fail(res);
        }
    }

    @Test
    public void alleenSturenAlsErIetsIs() {
        long now = 1_800_000_000_000L;
        assertFalse(PhoneCalPlan.due(set(), false, 0, now));
        assertTrue(PhoneCalPlan.due(set(), true, now, now)); // alles uitgevinkt: de server moet het horen
        assertTrue(PhoneCalPlan.due(set("1"), false, 0, now)); // nog nooit gestuurd
    }

    @Test
    public void hooguitEensPerKwartierZonderNieuweVinkjes() {
        long now = 1_800_000_000_000L;
        long min = 60_000L;
        assertFalse(PhoneCalPlan.due(set("1"), false, now - 5 * min, now)); // net gestuurd (openen, afvinken, widget)
        assertTrue(PhoneCalPlan.due(set("1"), true, now - 5 * min, now)); // vinkje veranderd: meteen
        assertTrue(PhoneCalPlan.due(set("1"), false, now - 14 * min, now)); // de periodieke job, iets vroeg
        assertTrue(PhoneCalPlan.due(set("1"), false, now + 10 * min, now)); // klok teruggezet
    }

    @Test
    public void selectieAlsTekstEnTerug() {
        assertEquals("3,7", PhoneCalPlan.join(set("3", "7")));
        assertEquals(set("3", "7"), PhoneCalPlan.split(" 3, ,7"));
        assertEquals(set(), PhoneCalPlan.split(""));
        assertEquals(set(), PhoneCalPlan.split(null));
    }

    @Test public void linkNaarHetBlok() {
        assertTrue(PhoneCalPlan.wantsBlock("tick://settings?show=phonecal"));
        assertTrue(PhoneCalPlan.wantsBlock("tick://settings?x=1&show=phonecal#y"));
        assertFalse(PhoneCalPlan.wantsBlock("tick://settings"));
        assertFalse(PhoneCalPlan.wantsBlock("tick://settings?show=phonecalx"));
        assertFalse(PhoneCalPlan.wantsBlock(null));
    }
}
