package nl.detussenpartij.tick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

public class ApiTest {
    private static final String TICK = "{\"error\":\"Log in\",\"key\":\"err.unauthorized\",\"vars\":{}}";

    @Test public void alleenEen401VanTickWist() {
        assertTrue(Api.shouldForget(401, TICK, () -> false));
        assertFalse(Api.shouldForget(500, TICK, () -> true));
        assertFalse(Api.shouldForget(403, TICK, () -> true));
    }

    @Test public void een401VanIetsErtussenWistNiet() {
        for (String body : new String[] {"", "<html>401</html>", "{\"message\":\"no\"}", "{\"error\":\"no\",\"key\":\"x\"}"}) {
            assertFalse(body, Api.shouldForget(401, body, () -> true));
        }
    }

    @Test public void eenOudereTickZonderSleutelWistAlsHijZelfAntwoordt() {
        for (String body : new String[] {"Unauthorized", "{\"error\":\"Log eerst in\"}"}) {
            assertTrue(body, Api.shouldForget(401, body, () -> true));
            assertFalse(body, Api.shouldForget(401, body, () -> false));
        }
    }

    @Test public void eenWebpaginaIsGeenAntwoordVanTick() {
        assertTrue(Api.isJson(" {\"ok\":true}"));
        assertTrue(Api.isJson("[]"));
        assertFalse(Api.isJson("<!doctype html><title>Wifi</title>"));
        assertFalse(Api.isJson(""));
    }

    /** Een echte server op deze computer: omleidingen niet volgen, en het antwoord bij een 401 op een POST lezen. */
    @Test public void omleidingWordtNietGevolgdEnEen401IsTeLezen() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            Thread t = new Thread(() -> {
                try {
                    while (true) answer(server.accept());
                } catch (Exception closed) {
                    // de test is klaar
                }
            });
            t.setDaemon(true);
            t.start();
            String base = "http://127.0.0.1:" + server.getLocalPort();
            assertEquals(302, Api.send(base, "POST", "/naar-login", "{}", "k", 2000, 2000).code);
            Api.Response no = Api.send(base, "POST", "/api/tasks", "{}", "k", 2000, 2000);
            assertEquals(401, no.code);
            assertEquals(TICK, no.body);
        }
    }

    private static void answer(Socket s) throws Exception {
        try (Socket socket = s) {
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), "UTF-8"));
            String path = in.readLine().split(" ")[1];
            int length = 0;
            for (String h; !(h = in.readLine()).isEmpty(); ) {
                if (h.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) length = Integer.parseInt(h.substring(15).trim());
            }
            for (int i = 0; i < length; i++) in.read();
            String status = path.equals("/login") ? "200 OK" : path.equals("/naar-login") ? "302 Found\r\nLocation: /login" : "401 Unauthorized";
            String body = path.equals("/login") ? "{}" : TICK;
            socket.getOutputStream().write(("HTTP/1.1 " + status + "\r\nContent-Length: " + body.length()
                    + "\r\nConnection: close\r\n\r\n" + body).getBytes("UTF-8"));
        }
    }
}
