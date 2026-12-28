package nl.detussenpartij.tick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.concurrent.Executor;

/** Q-116: zolang Ongedaan maken nog op de server wacht, zet een lijst van de server de taak niet op de volgende keer. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36, application = Application.class)
public class WaitingUndoTest {
    private static final String KEY = "sleutel-sam";
    private static final String MONDAY = "2026-12-28T08:00:00.000Z";
    private static final String TUESDAY = "2026-12-29T08:00:00.000Z";
    private final Executor thread = WidgetDraw.thread;
    private Application app;

    @Before
    public void setUp() throws Exception {
        WidgetDraw.thread = Runnable::run;
        app = RuntimeEnvironment.getApplication();
        Prefs.setBase(app, "http://localhost:1"); // geen verbinding, en nooit een echte Tick
        Prefs.setToken(app, KEY);
        server(task("voor", null), task("pil", MONDAY), task("na", null));
    }

    @After
    public void tearDown() {
        WidgetDraw.thread = thread;
    }

    private static JSONObject task(String id, String repeatAt) throws Exception {
        JSONObject t = new JSONObject().put("id", id).put("title", "Taak " + id).put("list", "Inbox");
        if (repeatAt != null) t.put("remind_at", repeatAt).put("repeat", new JSONObject().put("rule", "FREQ=DAILY").put("at", repeatAt));
        return t;
    }

    /** Een verversing die lukt: dit is de lijst van de server. */
    private void server(JSONObject... tasks) throws Exception {
        JSONArray arr = new JSONArray();
        for (JSONObject t : tasks) arr.put(t);
        assertTrue(Sync.saveServerList(app, arr.toString(), KEY, Sync.taps()));
    }

    /** Alles in de wachtrij is aangekomen. */
    private void sent() {
        Prefs.setOutbox(app, new JSONArray());
    }

    private JSONObject shown(String id) throws Exception {
        return NotifyDecision.find(new JSONArray(Prefs.cache(app)), id);
    }

    private String order() throws Exception {
        StringBuilder s = new StringBuilder();
        JSONArray arr = new JSONArray(Prefs.cache(app));
        for (int i = 0; i < arr.length(); i++) s.append(arr.getJSONObject(i).getString("id")).append(' ');
        return s.toString().trim();
    }

    /** De keer die de laatste afvinktik in de wachtrij noemt. */
    private String ticked() throws Exception {
        JSONArray ops = Prefs.outbox(app);
        JSONObject last = ops.getJSONObject(ops.length() - 1);
        assertEquals(Outbox.DONE, last.getString("op"));
        return new JSONObject(last.getString("body")).optString("occurrence");
    }

    @Test
    public void eenLijstMetDeVolgendeKeerTeltNietZolangOngedaanMakenWacht() throws Exception {
        long now = System.currentTimeMillis();
        assertTrue(ActionReceiver.save(app, "pil", null, now - 3000));
        sent();
        assertTrue(ActionReceiver.saveUndo(app, "pil", now - 3000, now - 1000));
        server(task("voor", null), task("pil", TUESDAY), task("na", null)); // het ongedaan maken kreeg een 503
        assertEquals(MONDAY, TickBody.occurrence(shown("pil")));
        assertEquals(MONDAY, Sync.remindAt(shown("pil")));
        assertTrue(ActionReceiver.save(app, "pil", null, now));
        assertEquals("de nieuwe tik gaat over de keer die er staat", MONDAY, ticked());
    }

    @Test
    public void ookAlsDeWidgetDeVolgendeKeerAlHad() throws Exception {
        long now = System.currentTimeMillis();
        assertTrue(ActionReceiver.save(app, "pil", null, now - 9000));
        sent();
        Prefs.setPending(app, new JSONObject()); // het venster is voorbij en de verversing daarna was er al
        server(task("voor", null), task("pil", TUESDAY), task("na", null));
        assertEquals(TUESDAY, TickBody.occurrence(shown("pil")));
        assertTrue(ActionReceiver.saveUndo(app, "pil", now - 9000, now));
        assertEquals("meteen", MONDAY, TickBody.occurrence(shown("pil")));
        server(task("voor", null), task("pil", TUESDAY), task("na", null));
        assertTrue(ActionReceiver.save(app, "pil", null, now + 1));
        assertEquals(MONDAY, ticked());
    }

    @Test
    public void eenGewoneTaakBlijftStaanWaarHijStond() throws Exception {
        long now = System.currentTimeMillis();
        assertTrue(ActionReceiver.save(app, "voor", null, now - 9000));
        sent();
        Prefs.setPending(app, new JSONObject());
        server(task("pil", MONDAY), task("na", null));
        assertNull(shown("voor"));
        assertTrue(ActionReceiver.saveUndo(app, "voor", now - 9000, now));
        assertNotNull("meteen terug", shown("voor"));
        server(task("pil", MONDAY), task("na", null));
        assertEquals("voor pil na", order());
    }

    @Test
    public void isHetOngedaanMakenAangekomenDanTeltDeServerWeer() throws Exception {
        long now = System.currentTimeMillis();
        assertTrue(ActionReceiver.save(app, "pil", null, now - 3000));
        sent();
        assertTrue(ActionReceiver.saveUndo(app, "pil", now - 3000, now - 1000));
        sent();
        server(task("pil", TUESDAY)); // iemand anders vinkte hem daarna af
        assertEquals(TUESDAY, TickBody.occurrence(shown("pil")));
        assertEquals("pil", order());
    }

    @Test
    public void eenWachtrijVanEenVorigeVersieBlijftWerken() throws Exception {
        long now = System.currentTimeMillis();
        JSONArray ops = new JSONArray();
        Outbox.add(ops, Outbox.op(Outbox.REOPEN, "pil", TickBody.reopen(now - 3000, now - 1000), now - 3000, now - 1000, "Taak pil", null));
        Outbox.add(ops, Outbox.op(Outbox.REOPEN, "weg", TickBody.reopen(now - 3000, now - 1000), now - 3000, now - 1000, "", null));
        Prefs.setOutbox(app, ops);
        server(task("pil", TUESDAY), task("na", null));
        assertEquals(MONDAY, TickBody.occurrence(shown("pil")));
        assertNull("van een onbekende taak komt niets terug", shown("weg"));
        assertEquals(2, Prefs.outbox(app).length());
    }

    @Test
    public void naUitloggenBlijftErNietsVanDeTikOver() throws Exception {
        long now = System.currentTimeMillis();
        assertTrue(ActionReceiver.save(app, "pil", null, now - 9000));
        Api.forgetAccount(app);
        Prefs.setToken(app, "sleutel-alex");
        assertTrue(Sync.saveServerList(app, "[]", "sleutel-alex", Sync.taps()));
        ActionReceiver.saveUndo(app, "pil", now - 9000, now);
        assertEquals("[]", Prefs.cache(app));
        assertFalse(app.getSharedPreferences("tick", 0).getAll().toString().contains("Taak pil"));
    }
}
