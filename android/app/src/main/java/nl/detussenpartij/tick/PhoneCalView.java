package nl.detussenpartij.tick;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Set;

/**
 * Q-64: het blok "Agenda's van deze telefoon" in "Tick op deze telefoon". Een knop vraagt de toestemming "Agenda"
 * (alleen lezen); daarna een vinkje per agenda op de telefoon. Een vinkje stuurt meteen; daarna stuurt elke sync
 * (ongeveer elk kwartier en bij openen) de afspraken opnieuw. Het lezen en sturen zit in PhoneCal.
 */
final class PhoneCalView {
    /** Vraagcode voor de toestemming (naast die van MainActivity: 1, 2, 3). */
    static final int REQ = 4;

    private final Activity a;
    private final Button enable;
    private final LinearLayout list;
    private final TextView status;
    /** De kop van het blok: daarheen springt MainActivity bij tick://settings?show=phonecal (Q-67). */
    final TextView title;

    private PhoneCalView(Activity a, TextView title, Button enable, LinearLayout list, TextView status) {
        this.a = a;
        this.title = title;
        this.enable = enable;
        this.list = list;
        this.status = status;
    }

    static PhoneCalView addTo(Activity a, LinearLayout root) {
        float d = a.getResources().getDisplayMetrics().density;
        TextView title = new TextView(a);
        title.setText(R.string.phonecal_title);
        title.setTextSize(18);
        title.setPadding(0, (int) (12 * d), 0, (int) (4 * d));
        root.addView(title);

        TextView help = new TextView(a);
        help.setText(R.string.phonecal_help);
        root.addView(help);

        Button enable = new Button(a);
        enable.setText(R.string.phonecal_button);
        root.addView(enable);

        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list);

        TextView status = new TextView(a);
        status.setPadding(0, (int) (4 * d), 0, (int) (12 * d));
        root.addView(status);

        PhoneCalView v = new PhoneCalView(a, title, enable, list, status);
        enable.setOnClickListener(x -> v.ask());
        return v;
    }

    private void ask() {
        if (PhoneCal.permitted(a)) { refresh(); return; }
        a.requestPermissions(new String[] {Manifest.permission.READ_CALENDAR}, REQ);
    }

    /** Uit MainActivity.onRequestPermissionsResult. */
    void onPermission(int code) {
        if (code != REQ) return;
        if (!PhoneCal.permitted(a) && !a.shouldShowRequestPermissionRationale(Manifest.permission.READ_CALENDAR)) {
            // Eerder geweigerd: Android vraagt het niet nog eens, dus naar de instellingen van de app.
            Toast.makeText(a, R.string.phonecal_settings_hint, Toast.LENGTH_LONG).show();
            a.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.getPackageName(), null)));
        }
        if (PhoneCal.permitted(a)) Prefs.setPhoneCalsError(a, ""); // weer toegestaan: de oude melding klopt niet meer
        refresh();
    }

    /** Lijst en status opnieuw tekenen (bij openen en na elke wijziging). */
    void refresh() {
        boolean ok = PhoneCal.permitted(a);
        enable.setVisibility(ok ? View.GONE : View.VISIBLE);
        list.removeAllViews();
        Set<String> selected = PhoneCalPlan.split(Prefs.phoneCals(a));
        if (ok) {
            List<PhoneCal.Info> cals = Collections.emptyList();
            int empty = R.string.phonecal_none;
            try {
                cals = PhoneCal.calendars(a);
            } catch (IOException e) {
                empty = R.string.phonecal_error_read;
            }
            if (cals.isEmpty()) {
                TextView none = new TextView(a);
                none.setText(empty);
                list.addView(none);
            }
            for (PhoneCal.Info i : cals) {
                CheckBox cb = new CheckBox(a);
                String name = i.name.isEmpty() ? a.getString(R.string.phonecal_unnamed) : i.name;
                cb.setText(i.account.isEmpty() || i.account.equals(i.name) ? name : a.getString(R.string.phonecal_item, name, i.account));
                cb.setChecked(selected.contains(i.id));
                cb.setOnCheckedChangeListener((btn, checked) -> toggle(btn, i.id, checked));
                list.addView(cb);
            }
        }
        status.setText(statusText(a, ok, selected));
    }

    private void toggle(android.widget.CompoundButton btn, String id, boolean checked) {
        Set<String> selected = PhoneCalPlan.split(Prefs.phoneCals(a));
        if (checked && !selected.contains(id) && selected.size() >= PhoneCalPlan.MAX_CALENDARS) {
            Toast.makeText(a, a.getString(R.string.phonecal_too_many, PhoneCalPlan.MAX_CALENDARS), Toast.LENGTH_LONG).show();
            btn.setChecked(false);
            return;
        }
        if (checked) selected.add(id); else selected.remove(id);
        PhoneCal.select(a, selected);
        if (Prefs.token(a).isEmpty()) { refresh(); return; }
        status.setText(R.string.phonecal_sending);
        Context app = a.getApplicationContext();
        new Thread(() -> {
            PhoneCal.sync(app);
            a.runOnUiThread(() -> { if (!a.isFinishing()) refresh(); });
        }).start();
    }

    private static String statusText(Activity a, boolean permitted, Set<String> selected) {
        if (!permitted) return selected.isEmpty() ? "" : a.getString(R.string.phonecal_error_permission);
        if (selected.isEmpty()) return a.getString(R.string.phonecal_status_off);
        if (Prefs.token(a).isEmpty()) return a.getString(R.string.phonecal_status_not_linked);
        String err = Prefs.phoneCalsError(a);
        if (!err.isEmpty()) return err;
        if (Prefs.phoneCalsDirty(a)) return a.getString(R.string.phonecal_sending);
        long sent = Prefs.phoneCalsSent(a);
        if (sent == 0) return a.getString(R.string.phonecal_status_waiting);
        Date when = new Date(sent);
        String time = (DateFormat.is24HourFormat(a) ? new java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault())
                : new java.text.SimpleDateFormat("EEE h:mm a", java.util.Locale.getDefault())).format(when);
        return a.getResources().getQuantityString(R.plurals.phonecal_status_on, selected.size(), selected.size(), time);
    }
}
