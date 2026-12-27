package nl.detussenpartij.tick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.Intent;
import android.net.Uri;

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

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Q-111: "Alleen hier uitloggen" in de app logt ook de widget en de meldingen van deze telefoon uit. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36, application = Application.class)
public class FarewellTest {
    private static final String NOWHERE = "http://localhost:1"; // geen verbinding, en nooit een echte Tick
    private Application app;
    private ServerSocket server;
    private final List<String> seen = new CopyOnWriteArrayList<>();
    private volatile String answer = "200 {\"ok\":true}";

    @Before
    public void setUp() throws Exception {
        app = RuntimeEnvironment.getApplication();
        server = new ServerSocket(0, 50, InetAddress.getByName("localhost"));
        Thread t = new Thread(this::serve);
        t.setDaemon(true);
        t.start();
        Prefs.setBase(app, "http://localhost:" + server.getLocalPort());
        Prefs.setToken(app, "sleutel-sam");
        Prefs.setUserId(app, "u-sam");
        Prefs.setCache(app, new JSONArray().put(new JSONObject().put("id", "t0").put("title", "Melk")).toString());
    }

    @After
    public void tearDown() throws Exception {
        server.close();
    }

    /** Een Tick van een paar regels: onthoudt "METHODE pad sleutel" en geeft answer. */
    private void serve() {
        while (!server.isClosed()) {
            try (Socket s = server.accept()) {
                BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                String[] first = in.readLine().split(" ");
                String key = "";
                int length = 0;
                for (String h; !(h = in.readLine()).isEmpty(); ) {
                    if (h.toLowerCase().startsWith("authorization:")) key = h.substring(h.lastIndexOf(' ') + 1);
                    if (h.toLowerCase().startsWith("content-length:")) length = Integer.parseInt(h.substring(15).trim());
                }
                for (int i = 0; i < length; i++) in.read();
                seen.add(first[0] + " " + first[1] + " " + key);
                String body = answer.substring(4);
                s.getOutputStream().write(("HTTP/1.1 " + answer.substring(0, 3) + " x\r\nContent-Type: application/json\r\nContent-Length: "
                        + body.length() + "\r\nConnection: close\r\n\r\n" + body).getBytes(StandardCharsets.UTF_8));
                s.getOutputStream().flush();
            } catch (IOException | RuntimeException e) {
                // gestopt, of een half verzoek
            }
        }
    }

    private void open(String link) {
        Robolectric.buildActivity(LogoutActivity.class, new Intent(Intent.ACTION_VIEW, Uri.parse(link))).create();
    }

    private JobInfo job() {
        return app.getSystemService(JobScheduler.class).getPendingJob(SyncJob.FAREWELL);
    }

    private void loggedOutHere() {
        assertEquals("", Prefs.token(app));
        assertEquals("", Prefs.userId(app));
        assertEquals("[]", Prefs.cache(app));
        assertEquals(0, Prefs.outbox(app).length());
        assertEquals(0, Prefs.pending(app).length());
    }

    @Test
    public void linkZonderHetGeheimDoetNiets() {
        open("tick://logout"); // er is nog niet eens een geheim
        open("tick://logout?secret=");
        String secret = Prefs.logoutSecretForLaunch(app);
        assertEquals("hetzelfde tot je uitlogt", secret, Prefs.logoutSecretForLaunch(app));
        for (String link : Arrays.asList("tick://logout", "tick://logout?secret=", "tick://logout?secret=x" + secret,
                "tick://logout?nonce=" + secret, "tick://pair?secret=" + secret, "https://logout?secret=" + secret)) open(link);
        assertEquals("sleutel-sam", Prefs.token(app));
        assertTrue(Prefs.cache(app).contains("Melk"));
        assertEquals(0, Prefs.farewell(app).length());
        assertEquals(Collections.emptyList(), seen);
    }

    @Test
    public void metHetGeheimIsDeTelefoonMeteenUitgelogd() {
        String secret = Prefs.logoutSecretForLaunch(app);
        open("tick://logout?secret=" + secret);
        loggedOutHere();
        assertEquals("een keer te gebruiken", "", Prefs.logoutSecret(app));
        assertTrue(Farewell.run(app)); // wacht op de draad van het scherm, of doet het zelf
        assertEquals(Collections.singletonList("DELETE /api/keys/self sleutel-sam"), seen);
    }

    @Test
    public void eerstDeLaatsteTikkenDanPasDeSleutel() {
        ActionReceiver.save(app, "t0", null, System.currentTimeMillis()); // nog in het ongedaan-venster
        Farewell.begin(app);
        loggedOutHere();
        ActionReceiver.save(app, "t0", null, System.currentTimeMillis());
        assertEquals("na uitloggen doet een tik niets", 0, Prefs.outbox(app).length());
        assertTrue(Farewell.run(app));
        assertEquals(Arrays.asList("POST /api/tasks/t0/done sleutel-sam", "DELETE /api/keys/self sleutel-sam"), seen);
        assertEquals(0, Prefs.farewell(app).length());
    }

    @Test
    public void zonderVerbindingHierUitEnLaterDeRest() {
        String base = Prefs.base(app);
        Prefs.setBase(app, NOWHERE);
        ActionReceiver.save(app, "t0", null, System.currentTimeMillis());
        Farewell.begin(app);
        loggedOutHere();
        assertFalse(Farewell.run(app));
        JobInfo job = job();
        assertNotNull(job);
        assertTrue("ook na een herstart", job.isPersisted());
        assertNotNull("pas met netwerk", job.getRequiredNetwork());
        // Intussen logt iemand anders in op deze telefoon: diens sleutel en wachtrij blijven erbuiten.
        Prefs.setToken(app, "sleutel-alex");
        assertFalse(Farewell.run(app));
        assertEquals("sleutel-alex", Prefs.token(app));
        assertEquals(0, Prefs.outbox(app).length());
        Prefs.setFarewell(app, withBase(Prefs.farewell(app), base));
        assertTrue(Farewell.run(app));
        assertEquals(Arrays.asList("POST /api/tasks/t0/done sleutel-sam", "DELETE /api/keys/self sleutel-sam"), seen);
        assertEquals("sleutel-alex", Prefs.token(app));
    }

    private static JSONArray withBase(JSONArray list, String base) {
        try {
            list.getJSONObject(0).put("base", base);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        return list;
    }

    @Test
    public void eenServerfoutHoudtSleutelEnTikkenVast() {
        ActionReceiver.save(app, "t0", null, System.currentTimeMillis());
        Farewell.begin(app);
        answer = "503 {}";
        assertFalse(Farewell.run(app));
        assertEquals("de sleutel gaat pas na de tik", Collections.singletonList("POST /api/tasks/t0/done sleutel-sam"), seen);
        assertEquals(1, Prefs.farewell(app).length());
        answer = "200 {}";
        assertTrue(Farewell.run(app));
        assertEquals(3, seen.size());
    }

    @Test
    public void eenSleutelDieAlWegIsIsKlaar() {
        ActionReceiver.save(app, "t0", null, System.currentTimeMillis());
        Farewell.begin(app);
        answer = "401 {\"key\":\"err.unauthorized\"}";
        assertTrue(Farewell.run(app));
        assertEquals(1, seen.size());
    }

    @Test
    public void nietGekoppeldLaatNietsAchter() {
        Api.forgetAccount(app);
        Farewell.begin(app);
        assertEquals(0, Prefs.farewell(app).length());
        assertTrue(Farewell.run(app));
        assertEquals(Collections.emptyList(), seen);
    }
}
