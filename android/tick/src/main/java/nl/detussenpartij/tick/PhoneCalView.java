package nl.detussenpartij.tick;

import android.content.Context;
import android.text.format.DateFormat;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Set;

/**
 * Q-64: het blok "Agenda's van deze telefoon". In de oude app tekende deze klasse het blok zelf in "Tick op deze
 * telefoon" (MainActivity), met Android-views; hier tekent Compose het als blok in Instellingen
 * (feature/phonecal/PhoneCalSettings.kt) en staat in deze klasse wat het blok toont en doet, met dezelfde regels:
 * de knop die om toestemming vraagt (alleen lezen), dan de agenda's van de telefoon met een vinkje, en eronder hoe het
 * staat. Een vinkje bewaart en stuurt meteen (PhoneCal).
 *
 * Wat anders is dan in de oude app: de regel "Deze telefoon is nog niet gekoppeld" is weg (Instellingen bestaat alleen
 * als je bent ingelogd), en het meervoud van de statusregel zijn twee teksten (public/i18n.js kent geen meervoud).
 */
final class PhoneCalView {
    /**
     * Vraagcode voor de toestemming in de oude app (naast die van MainActivity: 1, 2, 3). Compose vraagt via een
     * ActivityResult-launcher, die zijn eigen codes kiest; de code blijft hier staan voor wie het scherm bij de
     * overstap weer met requestPermissions wil laten vragen.
     */
    static final int REQ = 4;

    /** Eén agenda in de lijst: zijn nummer op de telefoon, zijn naam, het account eronder ("" als dat niets toevoegt), en of hij aanstaat. */
    static final class Row {
        final String id;
        final String name;
        final String account;
        final boolean checked;

        Row(String id, String name, String account, boolean checked) {
            this.id = id;
            this.name = name;
            this.account = account;
            this.checked = checked;
        }
    }

    /**
     * Wat het blok toont: mag Tick de agenda lezen, de agenda's (leeg zonder toestemming) en de statusregel. unread: de
     * agenda's waren net niet te lezen, dus "geen agenda's" zou niet waar zijn.
     */
    static final class State {
        final boolean permitted;
        final boolean unread;
        final List<Row> rows;
        final String status;

        State(boolean permitted, boolean unread, List<Row> rows, String status) {
            this.permitted = permitted;
            this.unread = unread;
            this.rows = rows;
            this.status = status;
        }
    }

    private PhoneCalView() {}

    /** Leest de agenda's van de telefoon en wat bewaard is: niet op de hoofdthread. */
    static State state(Context c) {
        boolean ok = PhoneCal.permitted(c);
        Set<String> selected = PhoneCalPlan.split(Prefs.phoneCals(c));
        List<Row> rows = new ArrayList<>();
        boolean unread = false;
        if (ok) {
            try {
                for (PhoneCal.Info i : PhoneCal.calendars(c)) rows.add(row(c, i.id, i.name, i.account, selected.contains(i.id)));
            } catch (IOException e) {
                unread = true;
            }
        }
        // Geen agenda's op de telefoon en niets aangevinkt: "vink een agenda aan" slaat dan nergens op.
        String status = ok && rows.isEmpty() && selected.isEmpty() ? "" : statusText(c, ok, selected);
        return new State(ok, unread, rows, unread ? c.getString(R.string.nat_phonecal_error_read) : status);
    }

    /** "Werk" met "sam@example.com" eronder; een account dat hetzelfde is als de naam staat er niet nog eens. */
    static Row row(Context c, String id, String name, String account, boolean checked) {
        return new Row(id, name.isEmpty() ? c.getString(R.string.nat_phonecal_unnamed) : name, account.equals(name) ? "" : account, checked);
    }

    /**
     * Een vinkje zetten of weghalen: bewaart de keuze als "veranderd" (PhoneCal.select). False als het niet mag:
     * er zijn al PhoneCalPlan.MAX_CALENDARS agenda's aangevinkt; er is dan niets veranderd.
     */
    static boolean toggle(Context c, String id, boolean checked) {
        Set<String> selected = PhoneCalPlan.split(Prefs.phoneCals(c));
        if (checked && !selected.contains(id) && selected.size() >= PhoneCalPlan.MAX_CALENDARS) return false;
        if (checked) selected.add(id); else selected.remove(id);
        PhoneCal.select(c, selected);
        return true;
    }

    /** Na het antwoord op de toestemmingsvraag: weer toegestaan, dan klopt de oude foutmelding niet meer. */
    static void permissionAnswered(Context c) {
        if (PhoneCal.permitted(c)) Prefs.setPhoneCalsError(c, "");
    }

    static String statusText(Context c, boolean permitted, Set<String> selected) {
        if (!permitted) return selected.isEmpty() ? "" : c.getString(R.string.nat_phonecal_error_permission);
        if (selected.isEmpty()) return c.getString(R.string.nat_phonecal_status_off);
        String err = Prefs.phoneCalsError(c);
        if (!err.isEmpty()) return err;
        if (Prefs.phoneCalsDirty(c)) return c.getString(R.string.nat_phonecal_sending);
        long sent = Prefs.phoneCalsSent(c);
        if (sent == 0) return c.getString(R.string.nat_phonecal_status_waiting);
        return c.getString(selected.size() == 1 ? R.string.nat_phonecal_status_on_one : R.string.nat_phonecal_status_on_many,
                String.valueOf(selected.size()), whenText(c, sent));
    }

    /** "wo 11:02", zoals de telefoon de tijd schrijft. */
    static String whenText(Context c, long ms) {
        return (DateFormat.is24HourFormat(c) ? new java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault())
                : new java.text.SimpleDateFormat("EEE h:mm a", java.util.Locale.getDefault())).format(new Date(ms));
    }
}
