package nl.detussenpartij.tick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.os.PowerManager;
import android.app.Application;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.util.ReflectionHelpers;

import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/** Q-110: een tik in de widget wacht niet op de vorige, en wat erna moet gebeuren houdt een job wakker (AfterTap). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36, application = Application.class)
public class AfterTapTest {
    private final Executor thread = WidgetDraw.thread;
    private Application app;

    @Before
    public void setUp() throws Exception {
        WidgetDraw.thread = Runnable::run;
        AfterTap.reset();
        app = RuntimeEnvironment.getApplication();
        Prefs.setBase(app, "http://localhost:1"); // geen verbinding, en nooit een echte Tick
        Prefs.setToken(app, "sleutel-sam");
        assertTrue(Sync.saveServerList(app, tasks("t0", "t1", "t2"), "sleutel-sam", Sync.taps()));
    }

    @After
    public void tearDown() {
        until("alles klaar", () -> !busy());
        WidgetDraw.thread = thread;
    }

    private static String tasks(String... ids) throws Exception {
        JSONArray arr = new JSONArray();
        for (String id : ids) arr.put(new JSONObject().put("id", id).put("title", "Taak " + id).put("list", "Inbox"));
        return arr.toString();
    }

    private static boolean busy() {
        synchronized (AfterTap.class) {
            return ReflectionHelpers.<Integer>getStaticField(AfterTap.class, "going") > 0;
        }
    }

    private static void until(String what, BooleanSupplier done) {
        long end = System.currentTimeMillis() + 15_000;
        while (!done.getAsBoolean()) {
            assertTrue(what, System.currentTimeMillis() < end);
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }
    }

    /** Een tik in de widget, zoals het startscherm hem geeft. */
    private void tap(String id, String action, long tickedAt) {
        Robolectric.buildActivity(WidgetClickActivity.class, new Intent(app, WidgetClickActivity.class)
                .putExtra(ActionReceiver.EXTRA_ID, id).putExtra(WidgetClickActivity.EXTRA_ACTION, action)
                .putExtra(ActionReceiver.EXTRA_TICKED_AT, tickedAt)).create();
    }

    private JobInfo job() {
        return app.getSystemService(JobScheduler.class).getPendingJob(SyncJob.AFTER_TAP);
    }

    private boolean planned() {
        return app.getSystemService(JobScheduler.class).getPendingJob(SyncJob.AFTER_TAP_AGAIN) != null;
    }

    private static JobParameters params() {
        return params(SyncJob.AFTER_TAP);
    }

    private static JobParameters params(int id) {
        JobParameters p = Shadow.newInstanceOf(JobParameters.class);
        ReflectionHelpers.setField(p, "jobId", id);
        return p;
    }

    @Test(timeout = 60_000)
    public void afvinkenEnOngedaanMakenGebeurenBinnenDeTikZelf() {
        tap("t0", null, 0);
        tap("t1", null, 0);
        assertEquals("twee tikken achter elkaar, allebei meteen", 2, Prefs.pending(app).length());
        assertEquals(2, Prefs.outbox(app).length());
        tap("t0", WidgetClickActivity.ACTION_UNDO, Prefs.pending(app).optLong("t0"));
        assertFalse(Prefs.pending(app).has("t0"));
        assertTrue(Prefs.pending(app).has("t1"));
        assertEquals("geen broadcast: die wacht op de vorige", 0, shadowOf(app).getBroadcastIntents().size());
        until("klaar", () -> !busy());
        assertTrue("zonder verbinding blijft het afvinken bewaard", Outbox.doneIds(Prefs.outbox(app)).contains("t1"));
        assertTrue("en de taak verborgen", Prefs.pending(app).has("t1"));
    }

    /**
     * Android kan de app op elk moment stoppen: op schijf staat dan wat de laatste commit bewaarde. Een tik mag daarom
     * nooit half bewaard zijn (de rij weer open, maar het afvinken nog in de wachtrij: dan gaat hij later toch af).
     */
    @Test(timeout = 60_000)
    public void eenTikStaatInEenKeerOpSchijf() {
        java.util.List<String> half = new java.util.ArrayList<>();
        android.content.SharedPreferences.OnSharedPreferenceChangeListener watch = (sp, key) -> {
            boolean hidden = Prefs.pending(app).has("t0");
            boolean queued = Outbox.doneIds(Prefs.outbox(app)).contains("t0");
            if (hidden != queued) half.add(key + ": verborgen=" + hidden + ", in de wachtrij=" + queued);
        };
        android.content.SharedPreferences sp = app.getSharedPreferences("tick", android.content.Context.MODE_PRIVATE);
        sp.registerOnSharedPreferenceChangeListener(watch);
        try {
            // Rechtstreeks bewaren, zonder wat er na de tik nog loopt.
            ActionReceiver.save(app, "t0", null, 1000);
            assertEquals("afvinken", java.util.Collections.emptyList(), half);
            assertTrue(ActionReceiver.saveUndo(app, "t0", 1000, 2000));
            assertEquals("ongedaan maken", java.util.Collections.emptyList(), half);
        } finally {
            sp.unregisterOnSharedPreferenceChangeListener(watch);
        }
        assertEquals(0, Prefs.outbox(app).length());
    }

    @Test(timeout = 60_000)
    public void nogEenTikOpHetzelfdeBolletjeDoetNiets() {
        tap("t0", null, 0);
        long at = Prefs.pending(app).optLong("t0");
        tap("t0", null, 0);
        assertEquals(at, Prefs.pending(app).optLong("t0"));
        assertEquals(1, Prefs.outbox(app).length());
        tap("t0", WidgetClickActivity.ACTION_UNDO, at);
    }

    @Test(timeout = 60_000)
    public void naUitloggenDoetEenTikOpEenOudeRijNiets() {
        Api.forgetAccount(app);
        tap("t0", null, 0);
        tap("t0", WidgetClickActivity.ACTION_UNDO, System.currentTimeMillis());
        assertEquals(0, Prefs.pending(app).length());
        assertEquals(0, Prefs.outbox(app).length());
    }

    @Test(timeout = 60_000)
    public void eenLijstVanVoorDeTikWordtNietBewaard() throws Exception {
        long seen = Sync.taps();
        tap("t0", null, 0);
        tap("t0", WidgetClickActivity.ACTION_UNDO, Prefs.pending(app).optLong("t0"));
        // De server had het afvinken al, het terugzetten nog niet: in zijn lijst ontbreekt de taak.
        assertFalse(Sync.saveServerList(app, tasks("t1", "t2"), "sleutel-sam", seen));
        assertTrue(Prefs.cache(app).contains("t0"));
        assertTrue(Sync.saveServerList(app, tasks("t0", "t1"), "sleutel-sam", Sync.taps()));
    }

    @Test(timeout = 60_000)
    public void deBroadcastEindigtZodraDeJobErIsEnDeJobAlsAllesKlaarIs() {
        AtomicInteger ended = new AtomicInteger();
        long now = System.currentTimeMillis();
        AfterTap.tick(app, now - 4000, ended::incrementAndGet);
        JobInfo job = job();
        assertTrue(job.isExpedited());
        assertEquals("ook zonder netwerk", null, job.getRequiredNetwork());
        assertEquals(0, ended.get());
        assertTrue("voor als de app gestopt wordt", planned());
        SyncJob service = Robolectric.setupService(SyncJob.class);
        assertTrue(service.onStartJob(params()));
        assertEquals("nu mag de volgende broadcast komen", 1, ended.get());
        AfterTap.tick(app, now - 4000, ended::incrementAndGet);
        assertEquals("de job is er al", 2, ended.get());
        assertFalse(shadowOf(service).getIsJobFinished());
        until("klaar", () -> shadowOf(service).getIsJobFinished());
        assertFalse(busy());
        assertEquals("een keer", 2, ended.get());
        assertFalse("niet meer nodig", planned());
    }

    @Test(timeout = 60_000)
    public void zonderJobEindigtDeBroadcastAlsHetWerkKlaarIs() {
        AtomicInteger ended = new AtomicInteger();
        AfterTap.tick(app, System.currentTimeMillis() - 20_000, ended::incrementAndGet);
        until("klaar", () -> ended.get() == 1);
        assertFalse("een job die daarna komt mag meteen weg", Robolectric.setupService(SyncJob.class).onStartJob(params()));
    }

    private JobInfo flush() {
        return app.getSystemService(JobScheduler.class).getPendingJob(SyncJob.FLUSH);
    }

    private static JobParameters flushParams(JobInfo job) {
        JobParameters p = params(SyncJob.FLUSH);
        ReflectionHelpers.setField(p, "extras", job.getExtras());
        return p;
    }

    /** Q-115: met de batterijbesparing aan opent alleen een expedited job die zelf om netwerk vraagt het netwerk. */
    @Test(timeout = 60_000)
    public void lukteHetVersturenNietDanVraagtEenJobMeteenOmNetwerk() {
        tap("t0", null, 0);
        until("gepland", () -> flush() != null && flush().isExpedited());
        assertTrue("vraagt om netwerk", flush().getRequiredNetwork() != null);
        assertTrue("ook na een herstart", flush().isPersisted());
        // Een volgende tik schuift hem niet op, en maakt er geen gewone job van.
        SyncJob.flushLater(app, 60_000);
        assertTrue(flush().isExpedited());
        until("klaar", () -> !busy());
        assertTrue("ook niet het verversen erna", flush().isExpedited());
    }

    @Test(timeout = 60_000)
    public void deJobPlantZichzelfNaAfloopEnWordtOnderwegNietGestopt() throws Exception {
        long now = System.currentTimeMillis();
        assertTrue(ActionReceiver.save(app, "t0", null, now));
        assertFalse(flush().isExpedited());
        SyncJob.flushNow(app);
        JobInfo first = flush();
        SyncJob service = Robolectric.setupService(SyncJob.class);
        assertTrue(service.onStartJob(flushParams(first)));
        SyncJob.flushLater(app, 60_000);
        SyncJob.cancelFlush(app);
        assertEquals("dezelfde", first, flush());
        until("klaar", () -> shadowOf(service).getIsJobFinished());
        // Geen verbinding, ook niet de tweede keer: later opnieuw, met de wachttijd van de wachtrij.
        until("opnieuw gepland", () -> flush() != null && !flush().isExpedited());
        assertTrue(flush().getMinLatencyMillis() > 1000);
        assertTrue("het afvinken wacht nog", Outbox.doneIds(Prefs.outbox(app)).contains("t0"));
        assertEquals("twee keer geprobeerd", 2, Prefs.outbox(app).getJSONObject(0).getInt("tries"));
    }

    @Test(timeout = 60_000)
    public void eenTikTerwijlDeJobLooptGaatErnaMeteenNogEens() {
        assertTrue(ActionReceiver.save(app, "t0", null, System.currentTimeMillis()));
        SyncJob.flushNow(app);
        SyncJob service = Robolectric.setupService(SyncJob.class);
        assertTrue(service.onStartJob(flushParams(flush())));
        SyncJob.flushNow(app);
        until("klaar", () -> shadowOf(service).getIsJobFinished());
        until("weer meteen", () -> flush() != null && flush().isExpedited() && !flushing());
        app.getSystemService(JobScheduler.class).cancelAll();
    }

    /** Met de besparing aan niet wachten tot het verbinden mislukt: dat duurt soms 10 seconden. */
    @Test(timeout = 60_000)
    public void metDeBatterijbesparingAanStaatDeJobErMeteen() {
        SyncJob.openNetwork(app);
        assertTrue("zonder besparing niets extra", flush() == null);
        saver(true);
        SyncJob.openNetwork(app);
        assertTrue(flush().isExpedited() && flush().getRequiredNetwork() != null);
        // Ook als er intussen niets meer te versturen is: hij houdt het netwerk open voor het verversen.
        Sync.scheduleFlush(app);
        assertTrue(flush() != null);
    }

    /** Met de besparing aan heeft de app in rust nooit netwerk, en de telefoon wel: dan is "Geen verbinding" niet waar. */
    @Test(timeout = 60_000)
    public void geenVerbindingStaatErAlleenNaVerversenDoorDeGebruiker() {
        Sync.refresh(app);
        assertEquals("", Prefs.syncError(app));
        SyncJob.refreshOpen(app);
        assertTrue(Prefs.syncOffline(app));
        Sync.refresh(app);
        assertTrue("tot een ronde lukt", Prefs.syncOffline(app));
    }

    /** De job loopt hier niet: dan toch binnen een paar seconden de uitkomst, en geen gewone job erbij. */
    @Test(timeout = 60_000)
    public void verversenWachtNietLangOpDeJob() {
        saver(true);
        long from = System.nanoTime();
        SyncJob.refreshOpen(app);
        assertTrue(Prefs.syncOffline(app));
        assertTrue((System.nanoTime() - from) / 1e9 < 8);
        assertTrue("staat klaar voor als er weer verbinding is", flush().isExpedited());
    }

    private void saver(boolean on) {
        shadowOf(app.getSystemService(PowerManager.class)).setIsPowerSaveMode(on);
    }

    private static boolean flushing() {
        synchronized (SyncJob.class) {
            return ReflectionHelpers.<Boolean>getStaticField(SyncJob.class, "flushing");
        }
    }

    @Test(timeout = 60_000)
    public void inEenNieuwProcesMaaktDeJobHetAf() throws Exception {
        Prefs.setPending(app, new JSONObject().put("t0", System.currentTimeMillis() - 5000));
        SyncJob service = Robolectric.setupService(SyncJob.class);
        assertTrue(service.onStartJob(params(SyncJob.AFTER_TAP_AGAIN)));
        assertFalse("een van de twee is genoeg", Robolectric.setupService(SyncJob.class).onStartJob(params()));
        assertFalse(shadowOf(service).getIsJobFinished());
        until("klaar", () -> shadowOf(service).getIsJobFinished());
        assertTrue("het venster is voorbij", System.currentTimeMillis() - Prefs.pending(app).optLong("t0") > UndoPlan.UNDO_WINDOW_MS);
        assertFalse("een keer", service.onStartJob(params()));
    }

    @Test(timeout = 60_000)
    public void trektAndroidDeJobInDanKomtHijTerugZolangErIetsLoopt() {
        AfterTap.undo(app, System.currentTimeMillis());
        SyncJob service = Robolectric.setupService(SyncJob.class);
        assertTrue(service.onStartJob(params()));
        assertFalse("de andere loopt niet", service.onStopJob(params(SyncJob.AFTER_TAP_AGAIN)));
        assertTrue(service.onStopJob(params()));
        until("klaar", () -> !busy());
        assertFalse(service.onStopJob(params()));
    }
}
