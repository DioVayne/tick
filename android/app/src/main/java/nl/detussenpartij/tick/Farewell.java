package nl.detussenpartij.tick;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

/**
 * Uitloggen op deze telefoon (LogoutActivity). Hier is het meteen klaar, ook zonder verbinding: de app vergeet sleutel,
 * taken, herinneringen en plekken, en de widget vraagt om te koppelen. Voor de server blijft er een afscheid over: eerst
 * de wijzigingen die nog in de wachtrij stonden (ook een tik die nog in het ongedaan-venster zit), dan de sleutel
 * intrekken (DELETE /api/keys/self). Lukt dat nu niet, dan doet een job het zodra er verbinding is (SyncJob.FAREWELL).
 */
final class Farewell {
    /** Vergeet het account op deze telefoon en laat het afscheid achter. Zonder netwerk; mag op de hoofdthread. */
    static void begin(Context c) {
        synchronized (Prefs.class) { // hetzelfde slot als een tik in de widget: die telt nog mee, of is te laat
            String token = Prefs.token(c);
            if (!token.isEmpty()) {
                JSONArray list = Prefs.farewell(c);
                try {
                    list.put(new JSONObject().put("base", Prefs.base(c)).put("token", token).put("ops", Prefs.outbox(c)));
                } catch (Exception ignored) {
                    // put met een geldige sleutel faalt niet
                }
                Prefs.beginFarewell(c, list);
            }
        }
        SyncJob.farewell(c);
        Api.forgetAccount(c);
        Prefs.setSyncError(c, null);
        Prefs.setDeviceStatus(c, "", 0);
        TaskWidgetProvider.updateAll(c);
    }

    /** Verstuurt wat er nog ligt en trekt de sleutels in (blokkeert). true: alles is klaar. */
    static boolean run(Context c) {
        synchronized (Sync.NET) { // na een verzoek dat nog onderweg was
            JSONArray list = Prefs.farewell(c);
            for (int i = 0; i < list.length(); i++) {
                JSONObject one = list.optJSONObject(i);
                if (one != null && !finish(c, one)) continue;
                forget(c, one);
            }
            return Prefs.farewell(c).length() == 0;
        }
    }

    /** Een afscheid. false: later opnieuw. Wat de server intussen al had, geeft niets: dubbel versturen kan geen kwaad (Outbox). */
    private static boolean finish(Context c, JSONObject one) {
        JSONArray ops = one.optJSONArray("ops");
        Set<String> skip = new HashSet<>();
        JSONObject op;
        while (ops != null && (op = Outbox.next(ops, System.currentTimeMillis(), true, skip)) != null) {
            Outbox.Outcome o = send(one, "POST", Outbox.path(op, Uri.encode(op.optString("id"))),
                    TickBody.withSent(op.optString("body"), System.currentTimeMillis()));
            if (o == Outbox.Outcome.STOP) return true; // de sleutel geldt al niet meer
            Outbox.settle(ops, op.optString("k"), o, System.currentTimeMillis());
            save(c, one);
            if (o == Outbox.Outcome.OFFLINE) return false;
            if (o == Outbox.Outcome.RETRY) skip.add(op.optString("id"));
        }
        if (ops != null && ops.length() > 0) return false; // eerst alles weg: zonder sleutel kan het niet meer
        Outbox.Outcome o = send(one, "DELETE", "/api/keys/self", null);
        return o != Outbox.Outcome.OFFLINE && o != Outbox.Outcome.RETRY;
    }

    private static Outbox.Outcome send(JSONObject one, String method, String path, String json) {
        try {
            Api.Response res = Api.send(one.optString("base"), method, path, json, one.optString("token"), 10_000, 15_000);
            if (res.code >= 200 && res.code < 300 && !Api.isJson(res.body)) return Outbox.Outcome.OFFLINE; // een inlogpagina
            Outbox.Outcome o = Outbox.outcome(res.code, res.body);
            if (o != Outbox.Outcome.SENT) Log.w("Tick", "Uitloggen: " + method + " " + path + " gaf HTTP " + res.code);
            return o;
        } catch (IOException e) {
            Log.w("Tick", "Uitloggen: geen verbinding, later opnieuw", e);
            return Outbox.Outcome.OFFLINE;
        }
    }

    /** Bewaart hoe ver dit afscheid is, tussen eventuele andere. */
    private static void save(Context c, JSONObject one) {
        replace(c, one, true);
    }

    private static void forget(Context c, JSONObject one) {
        replace(c, one, false);
    }

    private static void replace(Context c, JSONObject one, boolean keep) {
        synchronized (Prefs.class) {
            JSONArray out = new JSONArray();
            JSONArray now = Prefs.farewell(c);
            for (int i = 0; i < now.length(); i++) {
                JSONObject x = now.optJSONObject(i);
                if (x == null) continue;
                boolean same = one != null && x.optString("token").equals(one.optString("token"));
                if (!same) out.put(x);
                else if (keep) out.put(one);
            }
            Prefs.setFarewell(c, out);
        }
    }

    private Farewell() {}
}
