package nl.detussenpartij.tick;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Bundle;
import android.widget.Toast;

/**
 * tick://pair?code=…&base=…&nonce=…: de web-app geeft een eenmalige koppelcode en haar adres door (de knop "Deze
 * telefoon verbinden", vanuit de browser op de telefoon). Is het adres nieuw of anders, is de app al ingelogd, of
 * ontbreekt het koppelgeheim van de app (PairNonce), dan vraagt de app eerst of dat klopt (PairPlan). Doorzichtig: de
 * app wisselt de code op de achtergrond in voor een sleutel en opent daarna zichzelf.
 *
 * Gekopieerd uit de oude app, op de gegevenslaag van de nieuwe (LegacyTasks.pair). ZOLANG DE NIEUWE APP NAAST DE OUDE
 * STAAT, IS DIT SCHERM NIET BEREIKBAAR: het manifest geeft het geen intent-filter en exporteert het niet, zodat
 * tick://-links bij de oude app blijven. De overstap hangt het aan met één manifestregel (zie ARCHITECTURE.md,
 * "Phone calendars, voice add, the update check and Tick on this phone").
 *
 * Wat anders is dan in de oude app:
 * - de beslissing staat in PairPlan (te testen), het inwisselen in :core (TickRepository.loginWithPairCode): hetzelfde
 *   account houdt zijn taken en wat nog wacht, een ander account of een andere Tick begint schoon;
 * - na het koppelen vroeg de oude app hier om locatie, meldingen en de batterij (PairSteps). De nieuwe app doet dat in
 *   Instellingen, bij de functie die het nodig heeft; dit scherm opent daarna alleen de app.
 */
public class PairActivity extends Activity {
    private boolean busy;

    /** The language chosen in the app (Settings, Display); before Android 13 the app sets it itself. */
    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(nl.detussenpartij.tick.core.design.AppLocale.INSTANCE.wrapWaiting(base));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        final String data = getIntent().getDataString();
        final Context app = getApplicationContext();
        // Het adres staat bij de login in de gegevenslaag: niet op de hoofdthread lezen.
        new Thread(() -> {
            String current = LegacyTasks.of(app).base();
            boolean hasKey = !Prefs.token(app).isEmpty();
            PairPlan.Step step = PairPlan.decide(data, current, hasKey, Prefs.pairNonce(app), Prefs.pairNonceAt(app),
                    System.currentTimeMillis());
            runOnUiThread(() -> go(step));
        }).start();
    }

    private void go(PairPlan.Step step) {
        if (isFinishing() || isDestroyed()) return;
        switch (step.kind) {
            case INVALID:
                failed(getApplicationContext());
                finish();
                return;
            case SILENT:
                redeem(step);
                return;
            default:
                new AlertDialog.Builder(this)
                        .setTitle(title(this, step))
                        .setMessage(message(this, step))
                        .setPositiveButton(R.string.nat_pair_confirm_ok, (dlg, w) -> redeem(step))
                        .setNegativeButton(R.string.dialog_cancel, (dlg, w) -> finish())
                        .setOnCancelListener(dlg -> finish())
                        .show();
        }
    }

    /** De kop van de vraag bij deze stap. */
    static String title(Context c, PairPlan.Step step) {
        switch (step.kind) {
            case RELINK: return c.getString(R.string.nat_pair_relink_title);
            case LINK: return c.getString(R.string.nat_pair_link_title);
            default: return c.getString(R.string.nat_pair_confirm_title, step.host);
        }
    }

    /** De uitleg onder de vraag: wat er gebeurt als je ja zegt. */
    static String message(Context c, PairPlan.Step step) {
        switch (step.kind) {
            case RELINK:
            case LINK: return c.getString(R.string.nat_pair_relink_text, step.host);
            case SWITCH: return c.getString(R.string.nat_pair_confirm_switch, step.currentHost, step.host);
            default: return c.getString(R.string.nat_pair_confirm_new, step.host);
        }
    }

    /** Wisselt de code in bij het adres van de stap. Bij een andere Tick gaat de oude sleutel niet mee (:core). */
    private void redeem(PairPlan.Step step) {
        if (busy) return;
        busy = true;
        final Context app = getApplicationContext();
        new Thread(() -> {
            Paired result = LegacyPhone.pair(app, step.base, step.code);
            runOnUiThread(() -> done(result));
        }).start();
    }

    /**
     * De code is van een ander account en op deze telefoon staan nog wijzigingen die niet verstuurd zijn: eerst vragen,
     * met hoeveel er verloren gaan. Terug laat alles staan.
     */
    private void askToLose(Paired result) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.nat_lose_title)
                .setMessage(loseMessage(this, result))
                .setPositiveButton(R.string.nat_lose_ok, (dlg, w) -> anyway(result.lose))
                .setNegativeButton(R.string.dialog_cancel, (dlg, w) -> back())
                .setOnCancelListener(dlg -> back())
                .show();
    }

    static String loseMessage(Context c, Paired result) {
        return c.getString(result.sure ? R.string.nat_lose_other : R.string.nat_lose_unknown, String.valueOf(result.lose));
    }

    private void anyway(int agreed) {
        final Context app = getApplicationContext();
        new Thread(() -> {
            Paired result = LegacyPhone.pairAnyway(app, agreed);
            runOnUiThread(() -> done(result));
        }).start();
    }

    private void back() {
        final Context app = getApplicationContext();
        new Thread(() -> LegacyPhone.pairCancel(app)).start();
        Toast.makeText(app, R.string.nat_lose_kept, Toast.LENGTH_LONG).show();
        finish();
    }

    private void done(Paired result) {
        if (result.lose > 0) {
            // Weg van dit scherm zonder antwoord: dan gaat er niets verloren.
            if (isFinishing() || isDestroyed()) back();
            else askToLose(result);
            return;
        }
        if (!result.ok) {
            // Ook als je het scherm intussen verliet: de melding gaat via de app-context, dus die komt toch.
            failed(getApplicationContext());
            finish();
            return;
        }
        if (isFinishing() || isDestroyed()) return;
        startActivity(Launch.app(this));
        finish();
    }

    private static void failed(Context app) {
        Toast.makeText(app, R.string.nat_pair_failed, Toast.LENGTH_LONG).show();
    }
}
