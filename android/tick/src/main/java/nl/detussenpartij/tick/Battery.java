package nl.detussenpartij.tick;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;
import nl.detussenpartij.tick.core.design.Tell;

/**
 * Batterijoptimalisatie: zonder vrijstelling stellen sommige telefoons (vooral Samsung en Xiaomi) het verversen van de
 * widget en de locatiemeldingen uit. Webmeldingen komen via de pushdienst en hebben dit niet nodig.
 * De Play-app mag de systeemvraag niet stellen (Play-beleid): daar uitleg per merk en een knop naar de app-instellingen.
 * Het blok in de instellingen tekent feature/battery (Compose); hier staat wat het doet.
 */
final class Battery {
    private Battery() {}

    /** Mag de app de systeemvraag tonen? Niet in de Play-app: die heeft REQUEST_IGNORE_BATTERY_OPTIMIZATIONS niet. */
    static boolean canPrompt() {
        return !BuildConfig.PLAY_STORE;
    }

    /** Is Tick vrijgesteld van batterijoptimalisatie? */
    static boolean unrestricted(Context c) {
        PowerManager pm = c.getSystemService(PowerManager.class);
        return pm != null && pm.isIgnoringBatteryOptimizations(c.getPackageName());
    }

    /**
     * Vraagt Android om de vrijstelling (de systeemvraag "Toestaan dat app op de achtergrond blijft draaien?"). Geeft false
     * als er niets te vragen was. Heeft de telefoon die vraag niet, dan de lijst met batterij-instellingen.
     */
    static boolean ask(Activity a) {
        if (unrestricted(a)) return false;
        if (!canPrompt()) {
            // De Play-app heeft de directe vraag niet (zie tick/src/play/AndroidManifest.xml): de app-instellingen, met uitleg.
            openAppSettings(a);
            return true;
        }
        try {
            a.startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", a.getPackageName(), null)));
        } catch (ActivityNotFoundException e) {
            try {
                a.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (ActivityNotFoundException e2) {
                Log.w("Tick", "geen batterij-instellingen op deze telefoon", e2);
                return false;
            }
        }
        return true;
    }

    /** De app-instellingen van Tick (daar staat Batterij), met een korte aanwijzing. */
    static void openAppSettings(Activity a) {
        Tell.toast(a, a.getString(R.string.nat_battery_settings_hint));
        a.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.getPackageName(), null)));
    }

    /** De naam van het merk zoals de telefoon hem noemt (eerste letter hoofdletter), of "Android". */
    static String brandName() {
        String m = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.trim();
        if (m.isEmpty()) return "Android";
        return m.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + m.substring(1);
    }

    /** De stappen voor dit merk. */
    static int steps() {
        switch (BatteryPlan.brand(Build.MANUFACTURER, Build.BRAND)) {
            case XIAOMI: return R.string.nat_battery_steps_xiaomi;
            case SAMSUNG: return R.string.nat_battery_steps_samsung;
            case ONEPLUS: return R.string.nat_battery_steps_oneplus;
            case VIVO: return R.string.nat_battery_steps_vivo;
            case HUAWEI: return R.string.nat_battery_steps_huawei;
            default: return R.string.nat_battery_steps_other;
        }
    }
}
