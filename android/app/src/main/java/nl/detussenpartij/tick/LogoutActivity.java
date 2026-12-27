package nl.detussenpartij.tick;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

/**
 * Onzichtbaar doel van tick://logout?secret=… (LogoutLink): de PWA in de app heeft de websessie beëindigd, nu ook de
 * widget en de meldingen van deze telefoon. Zonder het geheim gebeurt er niets. Daarna opent Tick opnieuw, met een vers
 * koppelgeheim: na het inloggen koppelt de telefoon weer zoals bij de eerste keer.
 */
public class LogoutActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        final Context app = getApplicationContext();
        if (LogoutLink.allowed(getIntent().getDataString(), Prefs.logoutSecret(app))) {
            Farewell.begin(app);
            // CLEAR_TASK: anders komt alleen het oude venster naar voren, met het gebruikte geheim en zonder koppelgeheim.
            startActivity(new Intent(this, TickLauncherActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            new Thread(() -> {
                boolean done = Farewell.run(app);
                if (done) SyncJob.cancelFarewell(app);
                else new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(app, R.string.logout_later, Toast.LENGTH_LONG).show());
            }).start();
        } else {
            Log.w("Tick", "Uitloglink zonder het geheim van deze app: genegeerd");
        }
        finishAndRemoveTask();
    }
}
