package nl.detussenpartij.tick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class GeoPlanTest {
    private static JSONObject plek(double lat, double lng, int radius, String trigger) throws Exception {
        return new JSONObject().put("name", "Test").put("lat", lat).put("lng", lng).put("radius", radius).put("trigger", trigger);
    }

    private static JSONObject taak(String id, Object location, boolean notified, boolean done) throws Exception {
        return new JSONObject().put("id", id).put("title", "Taak " + id).put("done", done)
                .put("location", location).put("location_notified", notified);
    }

    @Test
    public void selecteertAlleenActieveLocaties() throws Exception {
        JSONArray tasks = new JSONArray()
                .put(taak("geen", JSONObject.NULL, false, false))
                .put(taak("gemeld", plek(51.0, 6.0, 300, "enter"), true, false))
                .put(taak("klaar", plek(51.0, 6.0, 300, "enter"), false, true))
                .put(taak("goed", plek(51.6415, 6.0462, 500, "enter"), false, false));

        List<GeoPlan.Fence> fences = GeoPlan.select(tasks, new JSONObject(), GeoPlan.MAX);

        assertEquals(1, fences.size());
        GeoPlan.Fence f = fences.get(0);
        assertEquals("goed", f.id);
        assertEquals("Taak goed", f.title);
        assertEquals("Test", f.name);
        assertEquals(51.6415, f.lat, 1e-9);
        assertEquals(6.0462, f.lng, 1e-9);
        assertEquals(500f, f.radius, 1e-6);
        assertFalse(f.exit);
    }

    @Test
    public void exitTrigger() throws Exception {
        JSONArray tasks = new JSONArray().put(taak("a", plek(51.0, 6.0, 200, "exit"), false, false));
        assertTrue(GeoPlan.select(tasks, new JSONObject(), GeoPlan.MAX).get(0).exit);
    }

    @Test
    public void slaatAlAfgeganeOver() throws Exception {
        JSONObject loc = plek(51.0, 6.0, 200, "enter");
        JSONArray tasks = new JSONArray().put(taak("a", loc, false, false));

        assertEquals(0, GeoPlan.select(tasks, new JSONObject().put("a", GeoPlan.key(loc)), GeoPlan.MAX).size());
        // De plek is daarna gewijzigd: dan telt hij weer mee.
        assertEquals(1, GeoPlan.select(tasks, new JSONObject().put("a", "andere-key"), GeoPlan.MAX).size());
    }

    @Test
    public void maximaal100InLijstvolgorde() throws Exception {
        JSONArray tasks = new JSONArray();
        for (int i = 0; i < 150; i++) tasks.put(taak("t" + i, plek(51.0, 6.0, 200, "enter"), false, false));

        List<GeoPlan.Fence> fences = GeoPlan.select(tasks, new JSONObject(), GeoPlan.MAX);

        assertEquals(100, fences.size());
        assertEquals("t0", fences.get(0).id);
        assertEquals("t99", fences.get(99).id);
    }

    @Test
    public void signatureStabielEnGevoelig() throws Exception {
        JSONArray a = new JSONArray().put(taak("a", plek(51.0, 6.0, 200, "enter"), false, false))
                .put(taak("b", plek(52.0, 5.0, 300, "exit"), false, false));
        JSONArray b = new JSONArray().put(taak("a", plek(51.0, 6.0, 250, "enter"), false, false))
                .put(taak("b", plek(52.0, 5.0, 300, "exit"), false, false));

        String sig = GeoPlan.signature(GeoPlan.select(a, new JSONObject(), GeoPlan.MAX));
        assertEquals(sig, GeoPlan.signature(GeoPlan.select(a, new JSONObject(), GeoPlan.MAX)));
        assertNotEquals(sig, GeoPlan.signature(GeoPlan.select(b, new JSONObject(), GeoPlan.MAX)));
    }

    @Test
    public void signatureOnafhankelijkVanVolgorde() throws Exception {
        JSONObject a = taak("a", plek(51.0, 6.0, 200, "enter"), false, false);
        JSONObject b = taak("b", plek(52.0, 5.0, 300, "exit"), false, false);

        String ab = GeoPlan.signature(GeoPlan.select(new JSONArray().put(a).put(b), new JSONObject(), GeoPlan.MAX));
        String ba = GeoPlan.signature(GeoPlan.select(new JSONArray().put(b).put(a), new JSONObject(), GeoPlan.MAX));
        assertEquals(ab, ba);
    }

    @Test
    public void zonderTriggerIsAankomst() throws Exception {
        JSONObject loc = new JSONObject().put("name", "Test").put("lat", 51.0).put("lng", 6.0).put("radius", 200);
        JSONArray tasks = new JSONArray().put(taak("a", loc, false, false));

        assertFalse(GeoPlan.select(tasks, new JSONObject(), GeoPlan.MAX).get(0).exit);
        assertEquals(GeoPlan.key(plek(51.0, 6.0, 200, "enter")), GeoPlan.key(loc));
    }

    @Test
    public void requestIdBevatTaakEnPlek() throws Exception {
        JSONObject loc = plek(51.0, 6.0, 200, "exit");
        GeoPlan.Fence f = GeoPlan.select(new JSONArray().put(taak("a#1", loc, false, false)), new JSONObject(), GeoPlan.MAX).get(0);

        String rid = GeoPlan.requestId(f);
        assertEquals("a#1", GeoPlan.taskId(rid));
        assertEquals(GeoPlan.key(loc), GeoPlan.fenceKey(rid));
        // Geofence van een oudere versie: alleen het taak-id, plek onbekend.
        assertEquals("abc", GeoPlan.taskId("abc"));
        assertNull(GeoPlan.fenceKey("abc"));
    }

    @Test
    public void signatureZonderAfgegane() throws Exception {
        JSONObject a = taak("a", plek(51.0, 6.0, 200, "enter"), false, false);
        JSONObject b = taak("b", plek(52.0, 5.0, 300, "exit"), false, false);
        JSONObject c = taak("c", plek(53.0, 4.0, 400, "enter"), false, false);
        String alle = GeoPlan.signature(GeoPlan.select(new JSONArray().put(a).put(b).put(c), new JSONObject(), GeoPlan.MAX));
        String zonderB = GeoPlan.signature(GeoPlan.select(new JSONArray().put(a).put(c), new JSONObject(), GeoPlan.MAX));

        // Na een melding voor b: gelijk aan wat de volgende refresh berekent, dus geen nieuwe registratie.
        assertEquals(zonderB, GeoPlan.signatureWithout(alle, Collections.singleton("b")));
        assertEquals(alle, GeoPlan.signatureWithout(alle, Collections.singleton("x")));
        assertEquals("", GeoPlan.signatureWithout("", Collections.singleton("a")));
    }

    @Test
    public void onderwegStraalOverschrijftAlleenAankomst() throws Exception {
        JSONArray tasks = new JSONArray().put(taak("a", plek(51.0, 6.0, 200, "enter"), false, false))
                .put(taak("b", plek(52.0, 5.0, 200, "exit"), false, false))
                .put(taak("c", plek(53.0, 4.0, 300, "enter"), false, false));
        Map<String, Float> radii = new HashMap<>();
        radii.put("a", 750f);
        radii.put("b", 900f);   // vertrek: nooit vergroot
        radii.put("c", 300f);   // niet groter dan ingesteld: gewone cirkel

        List<GeoPlan.Fence> fences = GeoPlan.select(tasks, new JSONObject(), GeoPlan.MAX, radii, "car");
        assertEquals(750f, fences.get(0).radius, 1e-6);
        assertEquals("car", fences.get(0).mode);
        assertEquals(200f, fences.get(1).radius, 1e-6);
        assertEquals("", fences.get(1).mode);
        assertEquals(300f, fences.get(2).radius, 1e-6);
        assertEquals("", fences.get(2).mode);
        // De key blijft die van de ingestelde plek, zodat NotifyDecision hem herkent.
        assertEquals(GeoPlan.key(plek(51.0, 6.0, 200, "enter")), fences.get(0).key);
    }

    @Test
    public void requestIdMetOnderwegBlijftLeesbaar() throws Exception {
        JSONObject loc = plek(51.0, 6.0, 200, "enter");
        JSONArray tasks = new JSONArray().put(taak("a#1", loc, false, false));
        Map<String, Float> radii = new HashMap<>();
        radii.put("a#1", 750f);
        String rid = GeoPlan.requestId(GeoPlan.select(tasks, new JSONObject(), GeoPlan.MAX, radii, "bike").get(0));

        assertEquals("a#1", GeoPlan.taskId(rid));
        assertEquals(GeoPlan.key(loc), GeoPlan.fenceKey(rid));
        assertEquals("bike", GeoPlan.roadMode(rid));
        assertEquals(750f, GeoPlan.roadRadius(rid), 1e-6);
        assertTrue(rid.length() <= 100 - 30); // ruimte voor een UUID in plaats van "a#1"

        String gewoon = GeoPlan.requestId(GeoPlan.select(tasks, new JSONObject(), GeoPlan.MAX).get(0));
        assertEquals("", GeoPlan.roadMode(gewoon));
        assertTrue(Float.isNaN(GeoPlan.roadRadius(gewoon)));
        assertEquals("", GeoPlan.roadMode("abc"));
    }

    @Test
    public void signatureVerandertMetOnderwegStraal() throws Exception {
        JSONArray tasks = new JSONArray().put(taak("a", plek(51.0, 6.0, 200, "enter"), false, false));
        Map<String, Float> radii = new HashMap<>();
        radii.put("a", 750f);
        String gewoon = GeoPlan.signature(GeoPlan.select(tasks, new JSONObject(), GeoPlan.MAX));
        String auto = GeoPlan.signature(GeoPlan.select(tasks, new JSONObject(), GeoPlan.MAX, radii, "car"));
        String fiets = GeoPlan.signature(GeoPlan.select(tasks, new JSONObject(), GeoPlan.MAX, radii, "bike"));
        assertNotEquals(gewoon, auto);
        assertNotEquals(auto, fiets);
        assertEquals(gewoon, GeoPlan.signature(GeoPlan.select(tasks, new JSONObject(), GeoPlan.MAX, new HashMap<>(), "car")));
    }

    private static Set<String> ids(List<GeoPlan.Fence> fences) {
        Set<String> out = new HashSet<>();
        for (GeoPlan.Fence f : fences) out.add(GeoPlan.requestId(f));
        return out;
    }

    @Test
    public void diffRaaktOngewijzigdeNietAan() throws Exception {
        JSONArray tasks = new JSONArray().put(taak("a", plek(51.0, 6.0, 200, "enter"), false, false))
                .put(taak("b", plek(52.0, 5.0, 200, "exit"), false, false));
        Map<String, Float> radii = new HashMap<>();
        radii.put("a", 750f);
        List<GeoPlan.Fence> gewoon = GeoPlan.select(tasks, new JSONObject(), GeoPlan.MAX);
        List<GeoPlan.Fence> onderweg = GeoPlan.select(tasks, new JSONObject(), GeoPlan.MAX, radii, "car");

        // Gaan rijden: alleen a wisselt; b (vertrek) blijft staan, zodat een nog niet afgeleverd vertrek niet verdwijnt.
        // De vergrote cirkel van dezelfde plek met directe trigger: sta je er al binnen, dan meldt Android het meteen.
        GeoPlan.Diff in = GeoPlan.diff(ids(gewoon), onderweg);
        assertEquals(Collections.singletonList(GeoPlan.requestId(gewoon.get(0))), in.remove);
        assertTrue(in.add.isEmpty());
        assertEquals(1, in.addArrived.size());
        assertEquals("a", in.addArrived.get(0).id);

        // Uitgestapt: a terug naar normaal, en dan met directe trigger als je er al binnen staat (aangekomen).
        GeoPlan.Diff uit = GeoPlan.diff(ids(onderweg), gewoon);
        assertEquals(Collections.singletonList(GeoPlan.requestId(onderweg.get(0))), uit.remove);
        assertTrue(uit.add.isEmpty());
        assertEquals(1, uit.addArrived.size());
        assertEquals("a", uit.addArrived.get(0).id);

        // Niets veranderd: niets te doen.
        GeoPlan.Diff niets = GeoPlan.diff(ids(gewoon), gewoon);
        assertTrue(niets.remove.isEmpty() && niets.add.isEmpty() && niets.addArrived.isEmpty());
    }

    @Test
    public void diffNieuweEnWeggevallenPlekken() throws Exception {
        JSONObject a = taak("a", plek(51.0, 6.0, 200, "enter"), false, false);
        JSONObject c = taak("c", plek(53.0, 4.0, 300, "enter"), false, false);
        List<GeoPlan.Fence> oud = GeoPlan.select(new JSONArray().put(a), new JSONObject(), GeoPlan.MAX);
        List<GeoPlan.Fence> nieuw = GeoPlan.select(new JSONArray().put(c), new JSONObject(), GeoPlan.MAX);

        GeoPlan.Diff d = GeoPlan.diff(ids(oud), nieuw);
        assertEquals(Collections.singletonList(GeoPlan.requestId(oud.get(0))), d.remove);
        assertEquals("c", d.add.get(0).id);
        assertTrue(d.addArrived.isEmpty());
    }

    @Test
    public void taakZonderIdWordtOvergeslagen() throws Exception {
        JSONObject zonderId = taak("x", plek(51.0, 6.0, 200, "enter"), false, false);
        zonderId.remove("id");
        JSONArray tasks = new JSONArray().put(zonderId).put(taak("b", plek(51.0, 6.0, 200, "enter"), false, false));

        List<GeoPlan.Fence> fences = GeoPlan.select(tasks, new JSONObject(), GeoPlan.MAX);
        assertEquals(1, fences.size());
        assertEquals("b", fences.get(0).id);
    }

    // ---------- meerdere plekken per taak ----------

    private static JSONObject meer(JSONObject eerste, double[][] extra) throws Exception {
        JSONArray more = new JSONArray();
        for (int i = 0; i < extra.length; i++) {
            more.put(new JSONObject().put("name", "Extra " + i).put("lat", extra[i][0]).put("lng", extra[i][1]).put("radius", extra[i][2]));
        }
        return eerste.put("more", more);
    }

    @Test
    public void elkePlekEenEigenGeofenceMetDezelfdeKey() throws Exception {
        JSONObject loc = meer(plek(52.09, 5.12, 500, "enter"), new double[][] {{52.11, 5.12, 300}, {52.07, 5.13, 400}});
        List<GeoPlan.Fence> fences = GeoPlan.select(new JSONArray().put(taak("a", loc, false, false)), new JSONObject(), GeoPlan.MAX);

        assertEquals(3, fences.size());
        assertEquals("Test", fences.get(0).name);
        assertEquals("Extra 0", fences.get(1).name);
        assertEquals(52.07, fences.get(2).lat, 1e-9);
        assertEquals(400f, fences.get(2).radius, 1e-6);
        Set<String> rids = new HashSet<>();
        for (GeoPlan.Fence f : fences) {
            assertEquals("a", f.id);
            assertEquals(GeoPlan.key(loc), f.key);
            String rid = GeoPlan.requestId(f);
            rids.add(rid);
            assertEquals("a", GeoPlan.taskId(rid));
            assertEquals(GeoPlan.key(loc), GeoPlan.fenceKey(rid));
            assertEquals(f.idx, GeoPlan.placeIndex(rid));
            assertTrue(rid.length() <= 100);
        }
        assertEquals(3, rids.size());
        // De eerste plek houdt het oude formaat (taak-id#key).
        assertEquals("a#" + GeoPlan.key(loc), GeoPlan.requestId(fences.get(0)));
        assertEquals(3, GeoPlan.signature(fences).split(";").length);
    }

    @Test
    public void keyMetEenPlekOnveranderdEnMetMeerPlekkenGevoelig() throws Exception {
        assertEquals("51.0|6.0|200.0|enter", GeoPlan.key(plek(51.0, 6.0, 200, "enter")));
        assertEquals("51.0|6.0|200.0|enter", GeoPlan.key(plek(51.0, 6.0, 200, "enter").put("more", new JSONArray())));
        String k = GeoPlan.key(meer(plek(51.0, 6.0, 200, "enter"), new double[][] {{52.0, 5.0, 300}}));
        assertTrue(k.startsWith("m"));
        assertEquals(17, k.length());
        assertFalse(k.contains("#") || k.contains("@") || k.contains("/"));
        assertEquals(k, GeoPlan.key(meer(plek(51.0, 6.0, 200, "enter"), new double[][] {{52.0, 5.0, 300}})));
        assertNotEquals(k, GeoPlan.key(meer(plek(51.0, 6.0, 200, "enter"), new double[][] {{52.0, 5.0, 350}})));
        assertNotEquals(k, GeoPlan.key(meer(plek(51.0, 6.0, 200, "exit"), new double[][] {{52.0, 5.0, 300}})));
        assertNotEquals(k, GeoPlan.key(meer(plek(51.0, 6.0, 200, "enter"), new double[][] {{52.0, 5.0, 300}, {53.0, 5.0, 300}})));
    }

    @Test
    public void requestIdMetVeleDecimalenEnOnderwegBlijftOnder100() throws Exception {
        JSONObject loc = meer(plek(52.123456789012345, 5.123456789012345, 2000, "enter"),
                new double[][] {{52.1, 5.1, 2000}, {52.2, 5.2, 2000}, {52.3, 5.3, 2000}, {52.4, 5.4, 2000}, {52.5, 5.5, 2000},
                        {52.6, 5.6, 2000}, {52.7, 5.7, 2000}, {52.8, 5.8, 2000}, {52.9, 5.9, 2000}});
        String id = "0f8fad5b-d9cb-469f-a165-70867728950e";
        Map<String, Float> road = new HashMap<>();
        road.put(id + "/9", 2345.6789f);
        List<GeoPlan.Fence> fences = GeoPlan.select(new JSONArray().put(taak(id, loc, false, false)), new JSONObject(), GeoPlan.MAX, road, "bike");
        assertEquals(10, fences.size());
        String rid = GeoPlan.requestId(fences.get(9));
        assertTrue(rid, rid.length() <= 100);
        assertEquals(9, GeoPlan.placeIndex(rid));
        assertEquals("bike", GeoPlan.roadMode(rid));
        assertEquals(2345.6789f, GeoPlan.roadRadius(rid), 1e-3);
        assertEquals(id, GeoPlan.taskId(rid));
        assertEquals(GeoPlan.key(loc), GeoPlan.fenceKey(rid));
    }

    @Test
    public void onderwegPerPlekVergroot() throws Exception {
        JSONObject loc = meer(plek(51.0, 6.0, 300, "enter"), new double[][] {{52.0, 5.0, 300}});
        Map<String, Float> road = new HashMap<>();
        road.put("a/1", 900f);
        List<GeoPlan.Fence> fences = GeoPlan.select(new JSONArray().put(taak("a", loc, false, false)), new JSONObject(), GeoPlan.MAX, road, "car");
        assertEquals(300f, fences.get(0).radius, 1e-6);
        assertEquals("", fences.get(0).mode);
        assertEquals(900f, fences.get(1).radius, 1e-6);
        assertEquals("car", fences.get(1).mode);
    }

    @Test
    public void eenTaakKrijgtAlZijnPlekkenOfGeen() throws Exception {
        JSONArray tasks = new JSONArray();
        for (int i = 0; i < 95; i++) tasks.put(taak("t" + i, plek(51.0, 6.0, 200, "enter"), false, false));
        // 10 plekken: past niet meer (95 + 10 > 100), dus helemaal niet; de taken erna met een plek wel.
        tasks.put(taak("groot", meer(plek(51.0, 6.0, 200, "enter"), new double[][] {
                {52.1, 5.1, 300}, {52.2, 5.2, 300}, {52.3, 5.3, 300}, {52.4, 5.4, 300}, {52.5, 5.5, 300},
                {52.6, 5.6, 300}, {52.7, 5.7, 300}, {52.8, 5.8, 300}, {52.9, 5.9, 300}}), false, false));
        for (int i = 0; i < 10; i++) tasks.put(taak("n" + i, plek(51.0, 6.0, 200, "enter"), false, false));

        GeoPlan.Plan p = GeoPlan.plan(tasks, new JSONObject(), GeoPlan.MAX, Collections.emptyMap(), "");
        assertEquals(100, p.fences.size());
        for (GeoPlan.Fence f : p.fences) assertNotEquals("groot", f.id);
        assertEquals("n4", p.fences.get(99).id);
        // Overgeslagen: de grote taak en n5..n9.
        assertEquals(6, p.skipped);
        assertEquals(0, GeoPlan.plan(new JSONArray().put(tasks.get(0)), new JSONObject(), GeoPlan.MAX, Collections.emptyMap(), "").skipped);
    }

    @Test
    public void naEenMeldingGaanAlleGeofencesVanDieTaakWeg() throws Exception {
        JSONObject loc = meer(plek(51.0, 6.0, 300, "enter"), new double[][] {{52.0, 5.0, 300}, {53.0, 4.0, 300}});
        JSONArray tasks = new JSONArray().put(taak("a", loc, false, false)).put(taak("b", plek(50.0, 4.0, 300, "enter"), false, false));
        List<GeoPlan.Fence> fences = GeoPlan.select(tasks, new JSONObject(), GeoPlan.MAX);
        Set<String> registered = new HashSet<>();
        for (GeoPlan.Fence f : fences) registered.add(GeoPlan.requestId(f));

        List<String> weg = GeoPlan.ofTasks(registered, Collections.singleton("a"));
        assertEquals(3, weg.size());
        for (String rid : weg) assertEquals("a", GeoPlan.taskId(rid));

        String zonder = GeoPlan.signatureWithout(GeoPlan.signature(fences), Collections.singleton("a"));
        assertEquals(GeoPlan.signature(GeoPlan.select(new JSONArray().put(tasks.get(1)), new JSONObject(), GeoPlan.MAX)), zonder);
        // Afgegaan (locFired heeft de key van de hele taak): geen enkele plek van die taak meer.
        assertEquals(1, GeoPlan.select(tasks, new JSONObject().put("a", GeoPlan.key(loc)), GeoPlan.MAX).size());
    }

    @Test
    public void plaatsUitRequestIdEnKapotteExtraPlek() throws Exception {
        JSONObject loc = meer(plek(51.0, 6.0, 300, "enter"), new double[][] {{52.0, 5.0, 300}});
        loc.getJSONArray("more").put(new JSONObject().put("name", "kapot"));
        assertEquals(2, GeoPlan.places(loc).size());
        assertEquals("Extra 0", GeoPlan.place(loc, 1).optString("name"));
        assertEquals("Test", GeoPlan.place(loc, 7).optString("name"));
        assertEquals(0, GeoPlan.placeIndex("a#51.0|6.0|300.0|enter"));
        assertEquals(0, GeoPlan.placeIndex("a"));
        assertNull(GeoPlan.fenceKey("a"));
    }

    @Test
    public void notifyDecisionMetMeerPlekken() throws Exception {
        JSONObject loc = meer(plek(51.0, 6.0, 300, "enter"), new double[][] {{52.0, 5.0, 300}});
        JSONArray tasks = new JSONArray().put(taak("a", loc, false, false));
        String rid = GeoPlan.requestId(GeoPlan.select(tasks, new JSONObject(), GeoPlan.MAX).get(1));
        assertEquals(NotifyDecision.Result.MELDEN,
                NotifyDecision.decide(tasks, "a", GeoPlan.fenceKey(rid), false, new JSONObject(), new JSONObject()));
        // Een plek erbij of eraf: de oude geofence hoort bij een andere set plekken.
        JSONObject anders = meer(plek(51.0, 6.0, 300, "enter"), new double[][] {{52.0, 5.0, 300}, {53.0, 5.0, 300}});
        assertEquals(NotifyDecision.Result.ANDERE_PLEK, NotifyDecision.decide(new JSONArray().put(taak("a", anders, false, false)),
                "a", GeoPlan.fenceKey(rid), false, new JSONObject(), new JSONObject()));
    }

    @Test
    public void volledigOpnieuwAanmeldenEensPerDag() {
        long dag = GeoPlan.FULL_EVERY_MS;
        assertTrue(GeoPlan.fullDue(0, 1_000_000_000_000L)); // nog nooit
        assertFalse(GeoPlan.fullDue(1_000_000L, 1_000_000L + dag - 1));
        assertTrue(GeoPlan.fullDue(1_000_000L, 1_000_000L + dag));
        assertTrue(GeoPlan.fullDue(5_000_000L, 1_000_000L)); // klok teruggezet
    }

    @Test
    public void onderwegOpnieuwGemetenMetDirecteTrigger() throws Exception {
        // Q-47: tijdens de rit wordt de cirkel opnieuw gemeten (bijv. na opnieuw abonneren) en vlak bij de plek kleiner.
        // Sta je dan al binnen de nieuwe cirkel, dan moet Android dat meteen melden, anders komt er nooit een aankomst.
        JSONArray tasks = new JSONArray().put(taak("a", plek(51.0, 6.0, 500, "enter"), false, false));
        Map<String, Float> ver = new HashMap<>();
        ver.put("a", 1500f);
        Map<String, Float> dichtbij = new HashMap<>();
        dichtbij.put("a", 650f);
        List<GeoPlan.Fence> eerst = GeoPlan.select(tasks, new JSONObject(), GeoPlan.MAX, ver, "car");
        List<GeoPlan.Fence> daarna = GeoPlan.select(tasks, new JSONObject(), GeoPlan.MAX, dichtbij, "car");

        GeoPlan.Diff d = GeoPlan.diff(ids(eerst), daarna);
        assertEquals(Collections.singletonList(GeoPlan.requestId(eerst.get(0))), d.remove);
        assertTrue(d.add.isEmpty());
        assertEquals(1, d.addArrived.size());
        assertEquals(650f, d.addArrived.get(0).radius, 1e-6);

        // Van auto naar fiets (andere stand, zelfde plek): ook.
        GeoPlan.Diff fiets = GeoPlan.diff(ids(eerst), GeoPlan.select(tasks, new JSONObject(), GeoPlan.MAX, dichtbij, "bike"));
        assertEquals(1, fiets.addArrived.size());
    }

    @Test
    public void nieuweOfVerplaatstePlekZonderDirecteTrigger() throws Exception {
        // Een nieuwe taak, of een taak waarvan de plek veranderde: zoals altijd pas bij de volgende aankomst.
        JSONArray oud = new JSONArray().put(taak("a", plek(51.0, 6.0, 500, "enter"), false, false));
        JSONArray nieuw = new JSONArray().put(taak("a", plek(51.1, 6.0, 500, "enter"), false, false))
                .put(taak("n", plek(52.0, 5.0, 300, "enter"), false, false));
        Map<String, Float> radii = new HashMap<>();
        radii.put("a", 900f);
        GeoPlan.Diff d = GeoPlan.diff(ids(GeoPlan.select(oud, new JSONObject(), GeoPlan.MAX)),
                GeoPlan.select(nieuw, new JSONObject(), GeoPlan.MAX, radii, "car"));
        assertEquals(2, d.add.size());
        assertTrue(d.addArrived.isEmpty());

        // Een vertrekcirkel nooit met directe trigger.
        JSONArray weg = new JSONArray().put(taak("w", plek(51.0, 6.0, 200, "exit"), false, false));
        JSONArray wegGroter = new JSONArray().put(taak("w", plek(51.0, 6.0, 300, "exit"), false, false));
        GeoPlan.Diff v = GeoPlan.diff(ids(GeoPlan.select(weg, new JSONObject(), GeoPlan.MAX)),
                GeoPlan.select(wegGroter, new JSONObject(), GeoPlan.MAX));
        assertTrue(v.addArrived.isEmpty());
    }

    @Test
    public void placeIdZonderOnderwegDeel() {
        assertEquals("a#k/2", GeoPlan.placeId("a#k/2@car:900.0"));
        assertEquals("a#k", GeoPlan.placeId("a#k"));
        assertEquals("oud", GeoPlan.placeId("oud"));
    }

    private static final String UUID = "0f8fad5b-d9cb-469f-a165-70867728950e";

    /** Q-99: deze coördinaten zijn geldig, maar maakten met het onderweg-deel een id van meer dan 100 tekens. */
    private static JSONObject langePlek() throws Exception {
        return plek(-0.00012345678901234567, -0.00012345678901234567, 500, "enter");
    }

    private static GeoPlan.Fence een(JSONObject loc, Float road, String mode) throws Exception {
        Map<String, Float> radii = new HashMap<>();
        if (road != null) radii.put(UUID, road);
        return GeoPlan.select(new JSONArray().put(taak(UUID, loc, false, false)), new JSONObject(), GeoPlan.MAX, radii, mode).get(0);
    }

    @Test
    public void requestIdPastAltijdOokOnderweg() throws Exception {
        for (String mode : new String[] {"car", "bike"}) {
            String rid = GeoPlan.requestId(een(langePlek(), 1500.1234f, mode));
            assertTrue(rid, rid.length() <= 100);
            assertEquals(UUID, GeoPlan.taskId(rid));
            assertEquals(mode, GeoPlan.roadMode(rid));
            assertEquals(1500.1234f, GeoPlan.roadRadius(rid), 1e-3);
            assertEquals(0, GeoPlan.placeIndex(rid));
            // De ontvanger herkent de plek nog, en een andere plek niet.
            JSONArray tasks = new JSONArray().put(taak(UUID, langePlek(), false, false));
            assertEquals(NotifyDecision.Result.MELDEN,
                    NotifyDecision.decide(tasks, UUID, GeoPlan.fenceKey(rid), false, new JSONObject(), new JSONObject()));
            JSONArray moved = new JSONArray().put(taak(UUID, plek(-0.00012345678901234567, -0.00012345678901234567, 600, "enter"), false, false));
            assertEquals(NotifyDecision.Result.ANDERE_PLEK,
                    NotifyDecision.decide(moved, UUID, GeoPlan.fenceKey(rid), false, new JSONObject(), new JSONObject()));
        }
    }

    @Test
    public void idVanVoorDeUpdateBlijftHetzelfde() throws Exception {
        // Wat paste, houdt precies het oude id: na de update hoeft er niets weg of opnieuw, dus geen dubbele melding.
        String old = UUID + "#51.6415|6.0462|500.0|enter";
        GeoPlan.Fence f = een(plek(51.6415, 6.0462, 500, "enter"), null, "");
        assertEquals(old, GeoPlan.requestId(f));
        String oldRoad = old + "@car:1500.0";
        assertEquals(oldRoad, GeoPlan.requestId(een(plek(51.6415, 6.0462, 500, "enter"), 1500f, "car")));
        String oldLong = UUID + "#-1.2345678901234567E-4|-1.2345678901234567E-4|500.0|enter";
        GeoPlan.Fence g = een(langePlek(), null, "");
        assertEquals(oldLong, GeoPlan.requestId(g));
        GeoPlan.Diff d = GeoPlan.diff(Collections.singletonList(oldLong), Collections.singletonList(g));
        assertTrue(d.remove.isEmpty() && d.add.isEmpty() && d.addArrived.isEmpty());
    }

    @Test
    public void kortEnLangIdHorenBijDezelfdePlek() throws Exception {
        // Gaan rijden en weer uitstappen: de oude cirkel gaat weg en de nieuwe krijgt de directe trigger.
        GeoPlan.Fence plain = een(langePlek(), null, "");
        GeoPlan.Fence road = een(langePlek(), 1500.1234f, "car");
        GeoPlan.Diff off = GeoPlan.diff(Collections.singletonList(GeoPlan.requestId(plain)), Collections.singletonList(road));
        assertEquals(Collections.singletonList(GeoPlan.requestId(plain)), off.remove);
        assertEquals(1, off.addArrived.size());
        GeoPlan.Diff back = GeoPlan.diff(Collections.singletonList(GeoPlan.requestId(road)), Collections.singletonList(plain));
        assertEquals(Collections.singletonList(GeoPlan.requestId(road)), back.remove);
        assertEquals(1, back.addArrived.size());
    }

    @Test
    public void ongeldigePlekWordtOvergeslagenEnDeRestBlijft() throws Exception {
        JSONArray tasks = new JSONArray()
                .put(taak("lat", plek(91, 6, 200, "enter"), false, false))
                .put(taak("lng", plek(51, -181, 200, "enter"), false, false))
                .put(taak("nul", plek(51, 6, 0, "enter"), false, false))
                .put(taak("min", plek(51, 6, -5, "exit"), false, false))
                .put(taak("leeg", new JSONObject().put("name", "x"), false, false))
                .put(taak("tekst", plek(51, 6, 200, "enter").put("lat", "geen getal"), false, false))
                .put(taak("groot", plek(51, 6, 200, "enter").put("radius", 1e300), false, false))
                .put(taak("x".concat(String.join("", Collections.nCopies(90, "y"))), plek(51, 6, 200, "enter"), false, false))
                .put(taak("goed", plek(51, 6, 200, "enter"), false, false));
        GeoPlan.Plan p = GeoPlan.plan(tasks, new JSONObject(), 1, Collections.emptyMap(), "");
        assertEquals(1, p.fences.size());
        assertEquals("goed", p.fences.get(0).id);
        assertEquals(0, p.skipped);
    }

    @Test
    public void eenKapotteExtraPlekHoudtDeAndereNietTegen() throws Exception {
        JSONObject loc = meer(plek(51, 6, 200, "enter"), new double[][] {{95, 5, 300}, {52, 5, 300}});
        List<GeoPlan.Fence> f = GeoPlan.select(new JSONArray().put(taak("a", loc, false, false)), new JSONObject(), GeoPlan.MAX);
        assertEquals(2, f.size());
        assertEquals(0, f.get(0).idx);
        assertEquals(2, f.get(1).idx); // het nummer blijft dat van de plek in de taak
    }

    @Test
    public void echteGeofenceBouwerNeemtAllesAanWatWeZetten() throws Exception {
        List<GeoPlan.Fence> all = new java.util.ArrayList<>();
        all.add(een(langePlek(), 1500.1234f, "car"));
        // Zo'n plek komt niet door GeoPlan.plan; toch mag hij de rest niet meenemen.
        all.add(new GeoPlan.Fence("stuk", "", "", "k", 100, 6, 200, false, ""));
        all.add(een(plek(51, 6, 200, "exit"), null, ""));
        List<GeoPlan.Fence> ok = Geo.accepted(all);
        assertEquals(2, ok.size());
        assertFalse(ok.contains(all.get(1)));
    }
}
