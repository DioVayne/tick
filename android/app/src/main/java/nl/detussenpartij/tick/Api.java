package nl.detussenpartij.tick;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.function.BooleanSupplier;

final class Api {
    /** Korte time-outs voor een broadcast (geofence), die maar beperkt mag doorlopen. */
    static final int SHORT_TIMEOUT_MS = 3_000;

    /** Roept de Tick-API aan met de opgeslagen sleutel. Gooit een IOException bij een fout of niet-2xx. */
    static String call(Context c, String method, String path, String json) throws IOException {
        return call(c, method, path, json, 10_000, 15_000);
    }

    /** Een HTTP-fout: de boodschap is "HTTP 404" (Outbox.httpCode, Sync.errorText); body zegt of hij van Tick kwam. */
    static final class HttpException extends IOException {
        final String body;
        /** Zo lang (ms) vroeg de server te wachten (Retry-After), of 0. */
        final long retryAfter;

        HttpException(int code, String body, long retryAfter) {
            super("HTTP " + code);
            this.body = body;
            this.retryAfter = retryAfter;
        }
    }

    /**
     * Zelfde, met eigen time-outs voor verbinden en lezen (ms). Bij een 401 van Tick zelf vergeet de app de sleutel. Een
     * 2xx die niet van Tick is (een inlogpagina van een wifi-netwerk of proxy) telt als geen antwoord.
     */
    static String call(Context c, String method, String path, String json, int connectMs, int readMs) throws IOException {
        String token = Prefs.token(c);
        if (token.isEmpty()) throw new IOException(c.getString(R.string.error_no_key));
        Response res = send(Prefs.base(c), method, path, json, token, connectMs, readMs);
        // Alleen als het nog dezelfde sleutel is: een koppeling die intussen klaar is, mag niet gewist worden.
        if (revoked(Prefs.base(c), res, connectMs, readMs) && token.equals(Prefs.token(c))) {
            // De sleutel is ingetrokken of verwijderd: vergeten, zodat de widget "niet gekoppeld" toont en de PWA
            // bij de volgende start opnieuw koppelt (pair=1).
            forgetAccount(c);
            TaskWidgetProvider.updateAll(c);
            Prefs.setSyncError(c, c.getString(R.string.error_no_key));
        }
        if (res.code < 200 || res.code >= 300) throw new HttpException(res.code, res.body, res.retryAfter);
        if (!isJson(res.body)) throw new IOException("answer is not from Tick");
        return res.body;
    }

    /**
     * Stuurt bytes (bijvoorbeeld een opname) met dit content-type en geeft status en antwoord terug, ook bij een fout,
     * zodat de app de foutsleutel van de server kan lezen. Een 401 van Tick vergeet de sleutel, net als call. Gooit een
     * IOException alleen als er geen antwoord van Tick kwam (geen verbinding, time-out, een inlogpagina ertussen). Blokkeert: niet op de hoofdthread.
     */
    static Response upload(Context c, String path, String contentType, byte[] data, int connectMs, int readMs) throws IOException {
        String token = Prefs.token(c);
        if (token.isEmpty()) throw new IOException(c.getString(R.string.error_no_key));
        Response res = send(Prefs.base(c), "POST", path, data, contentType, token, connectMs, readMs);
        if (revoked(Prefs.base(c), res, connectMs, readMs) && token.equals(Prefs.token(c))) {
            forgetAccount(c);
            TaskWidgetProvider.updateAll(c);
            Prefs.setSyncError(c, c.getString(R.string.error_no_key));
        }
        if (res.code >= 200 && res.code < 300 && !isJson(res.body)) throw new IOException("answer is not from Tick");
        return res;
    }

    /** Vergeet sleutel, gebruiker en hun gegevens (cache, wachtrijen, geofences, locatiemeldingen, onderweg). Blokkeert niet lang, maar niet op de hoofdthread als het kan. */
    static void forgetAccount(Context c) {
        Prefs.setToken(c, "");
        Prefs.wipeAccountData(c);
        Prefs.setUserId(c, "");
        Notify.cancelPlaces(c);
        Geo.apply(c, new JSONArray(), true);
        Road.stop(c);
    }

    private static boolean revoked(String base, Response res, int connectMs, int readMs) {
        return shouldForget(res.code, res.body, () -> {
            try {
                return isTick(base, connectMs, readMs);
            } catch (IOException e) {
                return false;
            }
        });
    }

    /**
     * Alleen een 401 van Tick zelf betekent dat de sleutel niet meer geldt; 403 en 5xx niet, en ook niet een 401 van iets
     * ertussen (Cloudflare, een proxy): vergeten wist ook de wachtrij. Een oudere Tick stuurt geen foutsleutel; lijkt het
     * antwoord op het zijne, dan beslist of /api/hello er zonder inloggen door komt (reachesTick).
     */
    static boolean shouldForget(int httpCode, String body, BooleanSupplier reachesTick) {
        if (httpCode != 401) return false;
        if (saysTick(body)) return true;
        return (body.trim().equals("Unauthorized") || saysOldTick(body)) && reachesTick.getAsBoolean();
    }

    /** Is deze fout van Tick? Dan heeft hij een sleutel die met "err." begint (errorBody in src/errors.ts). */
    static boolean saysTick(String body) {
        return VoicePlan.errorKey(body).startsWith("err.");
    }

    /** Een fout zoals een Tick van voor 9 november 2026 hem stuurt: {"error": tekst}, zonder sleutel. Een ander kan dat ook. */
    static boolean saysOldTick(String body) {
        try {
            JSONObject o = new JSONObject(body);
            return o.opt("error") instanceof String && !o.has("key");
        } catch (Exception e) {
            return false;
        }
    }

    /** De API antwoordt altijd met een JSON-object of -lijst; een webpagina komt van iets ertussen. */
    static boolean isJson(String body) {
        String s = body.trim();
        return s.startsWith("{") || s.startsWith("[");
    }

    /** Uitkomst van het koppelen: de sleutel en de user_id van wie hem heeft ("" als het antwoord er geen had). */
    static final class Redeemed {
        final String key;
        final String userId;

        Redeemed(String key, String userId) {
            this.key = key;
            this.userId = userId;
        }
    }

    /**
     * Wisselt een koppelcode in voor een sleutel (POST /api/pair/redeem, zonder Authorization). Een niet-lege oldKey
     * gaat mee als old_key, zodat de server die intrekt; geef hem alleen mee als base dezelfde Tick is als waar hij vandaan komt. Blokkeert: niet op de hoofdthread. Gooit een IOException bij
     * een fout, of als de code ongeldig, verlopen of al gebruikt is (400).
     */
    static Redeemed redeem(String base, String code, String name, String oldKey) throws IOException {
        String body;
        try {
            JSONObject req = new JSONObject().put("code", code);
            if (name != null) req.put("name", name);
            if (oldKey != null && !oldKey.isEmpty()) req.put("old_key", oldKey);
            body = req.toString();
        } catch (JSONException e) {
            throw new IOException(e);
        }
        Response res = send(base, "POST", "/api/pair/redeem", body, null, 10_000, 15_000);
        if (res.code < 200 || res.code >= 300) throw new IOException("HTTP " + res.code);
        String key;
        String userId;
        try {
            JSONObject o = new JSONObject(res.body);
            key = o.getString("key").trim();
            userId = o.optString("user_id", "").trim();
        } catch (JSONException e) {
            throw new IOException(e);
        }
        if (key.isEmpty()) throw new IOException("HTTP " + res.code);
        return new Redeemed(key, userId);
    }

    /** Een antwoord met status, ook bij een fout (zie upload). */
    static final class Response {
        final int code;
        final String body;
        /** Retry-After in ms, of 0. */
        final long retryAfter;

        Response(int code, String body, long retryAfter) {
            this.code = code;
            this.body = body;
            this.retryAfter = retryAfter;
        }
    }

    /** Retry-After: seconden of een datum; 0 als hij er niet is, onleesbaar is of al voorbij is. */
    static long retryAfter(String header, long date, long now) {
        if (header == null) return 0;
        try {
            return Math.max(0, Long.parseLong(header.trim())) * 1000;
        } catch (NumberFormatException e) {
            return Math.max(0, date - now);
        }
    }

    /**
     * Is dit adres een Tick? GET /api/hello geeft zonder inloggen {"app":"tick"}. Blokkeert: niet op de hoofdthread.
     * Gooit een IOException als het adres niet bereikbaar is.
     */
    static boolean isTick(String base) throws IOException {
        return isTick(base, 10_000, 15_000);
    }

    private static boolean isTick(String base, int connectMs, int readMs) throws IOException {
        Response res = send(base, "GET", "/api/hello", null, null, connectMs, readMs);
        if (res.code != 200) return false;
        try {
            return "tick".equals(new JSONObject(res.body).optString("app"));
        } catch (JSONException e) {
            return false;
        }
    }

    /** Eén verzoek naar Tick; zonder token (null) gaat het zonder Authorization. */
    static Response send(String base, String method, String path, String json, String token, int connectMs, int readMs) throws IOException {
        byte[] data = json == null ? null : json.getBytes(StandardCharsets.UTF_8);
        return send(base, method, path, data, "application/json", token, connectMs, readMs);
    }

    private static Response send(String base, String method, String path, byte[] data, String contentType, String token, int connectMs, int readMs) throws IOException {
        if (base == null || base.isEmpty()) throw new IOException("no Tick address");
        HttpURLConnection con = (HttpURLConnection) new URL(base + path).openConnection();
        try {
            con.setRequestMethod(method);
            con.setConnectTimeout(connectMs);
            con.setReadTimeout(readMs);
            // Een omleiding (naar een inlogpagina) is geen antwoord van Tick, en een POST zou zijn inhoud verliezen.
            con.setInstanceFollowRedirects(false);
            if (token != null) con.setRequestProperty("Authorization", "Bearer " + token);
            con.setRequestProperty("Accept", "application/json");
            if (data != null) {
                // Niet streamen (setFixedLengthStreamingMode): dan geeft Android het antwoord bij een 401 niet af.
                con.setDoOutput(true);
                con.setRequestProperty("Content-Type", contentType);
                try (OutputStream os = con.getOutputStream()) {
                    os.write(data);
                }
            }
            int code = con.getResponseCode();
            long wait = retryAfter(con.getHeaderField("Retry-After"), con.getHeaderFieldDate("Retry-After", 0), System.currentTimeMillis());
            return new Response(code, read(code >= 400 ? con.getErrorStream() : con.getInputStream()), wait);
        } finally {
            con.disconnect();
        }
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream is = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        }
    }

    private Api() {}
}
