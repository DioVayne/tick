package nl.detussenpartij.tick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * Q-107: wat het startscherm krijgt als een widget getekend wordt: de hele widget, met zijn rijen. Die kwamen eerst over
 * een eigen verbinding (TaskListService); brak die, dan bleven de rijen staan van wie er was, ook na uitloggen.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36, application = Application.class)
public class WidgetFrameTest {
    private static final int ID = 7;
    private final Executor thread = WidgetDraw.thread;
    private Application app;
    private AppWidgetManager manager;

    @Before
    public void setUp() {
        WidgetDraw.thread = Runnable::run;
        app = RuntimeEnvironment.getApplication();
        manager = AppWidgetManager.getInstance(app);
        ReflectionHelpers.callInstanceMethod(manager, "bindAppWidgetId", ClassParameter.from(int.class, ID),
                ClassParameter.from(ComponentName.class, new ComponentName(app, TaskWidgetProvider.class)));
    }

    @After
    public void tearDown() {
        WidgetDraw.thread = thread;
    }

    private static String tasks(String... titles) throws Exception {
        JSONArray arr = new JSONArray();
        for (String title : titles) {
            arr.put(new JSONObject().put("id", "t" + arr.length()).put("title", title).put("list", "Inbox").put("position", arr.length()));
        }
        return arr.toString();
    }

    private void login(String key, String... titles) throws Exception {
        Prefs.setToken(app, key);
        Prefs.setLastSync(app, System.currentTimeMillis());
        assertTrue(Sync.saveServerList(app, tasks(titles), key, Sync.taps()));
    }

    /** Tekent, en zet de widget de eerste keer in zijn houder, zoals op een startscherm: pas daar komen nieuwe rijen binnen. */
    private void draw() {
        TaskWidgetProvider.updateAll(app);
        View widget = shadowOf(manager).getViewFor(ID);
        if (widget.getParent() == null) new AppWidgetHostView(app).addView(widget);
    }

    private ListView list() {
        return shadowOf(manager).getViewFor(ID).findViewById(R.id.list);
    }

    /** De rijen die het startscherm in handen heeft, zonder de app iets te vragen. */
    private List<String> shown() {
        if (list().getAdapter() == null) return Collections.singletonList("(geen rijen meegekomen)");
        List<String> out = new ArrayList<>();
        for (int i = 0; i < list().getAdapter().getCount(); i++) {
            out.add(text(list().getAdapter().getView(i, null, new FrameLayout(app))));
        }
        return out;
    }

    private static String text(View v) {
        if (v.getVisibility() != View.VISIBLE) return "";
        if (v instanceof TextView) return ((TextView) v).getText().toString();
        if (v instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
                String t = text(((ViewGroup) v).getChildAt(i));
                if (!t.isEmpty()) return t;
            }
        }
        return "";
    }

    @Test
    public void deRijenKomenMetDeWidgetMee() throws Exception {
        login("sleutel-sam", "Planten water geven", "Alex bellen");
        draw();
        assertEquals(Arrays.asList("Planten water geven", "Alex bellen"), shown());
    }

    @Test
    public void naUitloggenStaatErAlleenDeMeldingOmTeKoppelen() throws Exception {
        login("sleutel-sam", "Planten water geven");
        Prefs.setWidgetView(app, ID, "Boodschappen");
        draw();
        Api.forgetAccount(app);
        draw();
        assertEquals(Collections.singletonList(app.getString(R.string.status_pair)), shown());
        TextView title = shadowOf(manager).getViewFor(ID).findViewById(R.id.header_title);
        assertEquals("ook geen lijstnaam van wie er was", app.getString(R.string.app_name), title.getText().toString());
    }

    @Test
    public void zonderSleutelNooitTakenOokAlsZeNogOpDeTelefoonStaan() throws Exception {
        login("sleutel-sam", "Planten water geven");
        Prefs.setToken(app, "");
        draw();
        assertEquals(Collections.singletonList(app.getString(R.string.status_pair)), shown());
    }

    @Test
    public void deVolgendeZietAlleenZijnEigenTaken() throws Exception {
        login("sleutel-sam", "Planten water geven", "Alex bellen");
        draw();
        Api.forgetAccount(app);
        login("sleutel-sanne", "Trein boeken");
        draw();
        assertEquals(Collections.singletonList("Trein boeken"), shown());
    }

    @Test
    public void eenVerversingVanWieErWasBewaartNietsMeer() throws Exception {
        login("sleutel-sam", "Planten water geven");
        Api.forgetAccount(app);
        assertFalse(Sync.saveServerList(app, tasks("Planten water geven"), "sleutel-sam", Sync.taps()));
        login("sleutel-sanne", "Trein boeken");
        assertFalse(Sync.saveServerList(app, tasks("Planten water geven"), "sleutel-sam", Sync.taps()));
        draw();
        assertEquals(Collections.singletonList("Trein boeken"), shown());
    }

    @Test
    public void nietsTeDoenGeeftEenMelding() throws Exception {
        login("sleutel-sam");
        draw();
        assertEquals(Collections.singletonList(app.getString(R.string.widget_empty)), shown());
    }

    @Test
    public void deLijstBlijftDezelfdeAlsEenRijVerandert() throws Exception {
        login("sleutel-sam", "Planten water geven", "Alex bellen");
        draw();
        Object before = list().getAdapter();
        Prefs.setPending(app, new JSONObject().put("t0", System.currentTimeMillis()));
        draw();
        assertTrue("de plek in de lijst blijft", before == list().getAdapter());
        assertEquals(2, shown().size());
    }

    /** Q-117: kwam er een melding boven de rijen, dan zakten ze en miste een tik op Ongedaan maken de knop. */
    @Test
    public void deRijenBlijvenOpHunPlekZolangOngedaanMakenErStaat() throws Exception {
        String waiting = app.getResources().getQuantityString(R.plurals.outbox_waiting, 1, 1);
        login("sleutel-sam", "Planten water geven", "Alex bellen");
        draw();
        long tapped = System.currentTimeMillis();
        assertTrue(ActionReceiver.save(app, "t0", null, tapped));
        JSONArray ops = Prefs.outbox(app); // het versturen mislukte: geen verbinding
        Outbox.settle(ops, ops.getJSONObject(0).getString("k"), Outbox.Outcome.OFFLINE, tapped);
        Prefs.setOutbox(app, ops);
        Prefs.setSyncError(app, "Geen verbinding", true);
        draw();
        assertEquals(Arrays.asList("Planten water geven", "Alex bellen"), shown());
        // Zes seconden later wel.
        JSONObject line = Prefs.pendingLine(app).put("at", tapped - 7000).put("from", tapped - 7000);
        app.getSharedPreferences("tick", 0).edit().putString("pendingLine", line.toString()).commit();
        draw();
        assertEquals(Arrays.asList(waiting, "Planten water geven", "Alex bellen"), shown());
        // Weer een tik, en intussen is er verbinding: de melding gaat ook niet weg onder je vinger.
        assertTrue(ActionReceiver.save(app, "t1", null, System.currentTimeMillis()));
        Prefs.setOutbox(app, new JSONArray());
        Prefs.setSyncError(app, null);
        draw();
        assertEquals(waiting, shown().get(0));
        // Uitloggen telt wel meteen, en er blijft niets van over.
        Api.forgetAccount(app);
        draw();
        assertEquals(Collections.singletonList(app.getString(R.string.status_pair)), shown());
        login("sleutel-sanne", "Trein boeken");
        draw();
        assertEquals(Collections.singletonList("Trein boeken"), shown());
    }

    @Test
    public void heelVeelTakenPassenErNietAllemaalInEnDatStaatEr() throws Exception {
        int many = 400;
        String[] titles = new String[many];
        for (int i = 0; i < many; i++) titles[i] = i + " " + String.join("", Collections.nCopies(30, "heel lange titel "));
        login("sleutel-sam", titles);
        draw();
        List<String> rows = shown();
        assertTrue(rows.size() + " rijen", rows.size() > 30 && rows.size() <= TaskListService.Factory.MAX_ROWS + 1);
        assertEquals(app.getString(R.string.widget_more, many - (rows.size() - 1)), rows.get(rows.size() - 1));
    }

    @Test
    public void lezenEnTekenenGaanNietDoorElkaar() throws Exception {
        List<Runnable> work = new ArrayList<>();
        WidgetDraw.thread = work::add;
        WidgetDraw.ask(app);
        WidgetDraw.ask(app);
        assertEquals("twee vragen, een tekening", 1, work.size());
        work.get(0).run();
        WidgetDraw.ask(app);
        assertEquals("na het begin een nieuwe", 2, work.size());
        work.get(1).run();
    }

    @Test
    public void eenLangeTitelWordtNietMiddenInEenEmojiGeknipt() throws Exception {
        String a = String.join("", Collections.nCopies(WidgetRows.TITLE_MAX - 1, "a"));
        assertEquals(a + "…", WidgetRows.title(new JSONObject().put("title", a + "😀b")));
        assertEquals(a + "b", WidgetRows.title(new JSONObject().put("title", a + "b")));
    }
}
