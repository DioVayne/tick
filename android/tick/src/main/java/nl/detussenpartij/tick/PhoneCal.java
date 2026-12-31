package nl.detussenpartij.tick;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.CalendarContract;
import android.util.Log;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Q-64, "Agenda's van deze telefoon": leest de agenda's die op de telefoon staan (Google, Samsung, Outlook-app, ...)
 * en stuurt de afspraken van de aangevinkte agenda's voor de komende 6 weken naar Tick (PUT /api/calendar/phone).
 * Alleen lezen (READ_CALENDAR): Tick schrijft nooit in de agenda van de telefoon. Rekenwerk in PhoneCalPlan.
 *
 * Gekopieerd uit de oude app. Daar draaide sync() aan het eind van elke Sync.refresh; hier na elke gelukte ronde van
 * de sync van :core (LegacyPhone, SyncHooks.afterSync) en meteen na een vinkje. De rem is dezelfde
 * (PhoneCalPlan.due): hooguit eens per 14 minuten, behalve als de vinkjes veranderd zijn. Wat anders is:
 * - versturen gaat via de gegevenslaag (LegacyTasks.call) in plaats van Api.call;
 * - de functie heeft een schakelaar (Instellingen, Functies; Features.PHONECAL). Uit wordt er niets gelezen of
 *   verstuurd, en hoort de server één keer dat hij de agenda's van deze telefoon moet vergeten (forget). De vinkjes
 *   blijven op de telefoon staan en gaan bij weer aanzetten opnieuw mee;
 * - op een Tick zonder agenda's (calendarFeeds uit) wordt niets verstuurd: de server heeft het adres dan niet.
 */
final class PhoneCal {
    private static final Object LOCK = new Object();

    /** Eén agenda op de telefoon, voor de lijst met vinkjes. */
    static final class Info {
        final String id;
        final String name;
        final String account;

        Info(String id, String name, String account) {
            this.id = id;
            this.name = name;
            this.account = account;
        }
    }

    static boolean permitted(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * De agenda's op de telefoon (gesorteerd op account en naam). Een mislukte of halve lezing geeft een IOException en
     * nooit een (te) korte lijst: sync zou de rest anders als verwijderd doorgeven.
     */
    static List<Info> calendars(Context c) throws IOException {
        String[] proj = {CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, CalendarContract.Calendars.ACCOUNT_NAME};
        try (Cursor cur = c.getContentResolver().query(CalendarContract.Calendars.CONTENT_URI, proj, null, null,
                CalendarContract.Calendars.ACCOUNT_NAME + ", " + CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)) {
            return infos(cur);
        } catch (RuntimeException e) {
            throw new ReadException(e);
        }
    }

    /** De agenda van de telefoon was niet (helemaal) te lezen. */
    static final class ReadException extends IOException {
        ReadException(Throwable cause) {
            super("Agenda van de telefoon lezen mislukt", cause);
        }
    }

    static List<Info> infos(Cursor cur) throws ReadException {
        if (cur == null) throw new ReadException(null);
        List<Info> out = new ArrayList<>();
        int rows = 0;
        for (; cur.moveToNext(); rows++) {
            out.add(new Info(String.valueOf(cur.getLong(0)), nz(cur.getString(1)), nz(cur.getString(2))));
        }
        complete(cur, rows);
        return out;
    }

    /** Valt de agenda-app weg tijdens het lezen, dan zegt moveToNext gewoon false: dan zijn er te weinig rijen. */
    private static void complete(Cursor cur, int rows) throws ReadException {
        if (rows != cur.getCount()) throw new ReadException(null);
    }

    /** Vinkjes zetten: bewaren als "veranderd", zodat de volgende sync (ook als die nu mislukt) de lijst doorgeeft. */
    static void select(Context c, Set<String> ids) {
        Prefs.setPhoneCals(c, PhoneCalPlan.join(ids), true);
    }

    /** Blokkeert (netwerk): niet op de hoofdthread. Slikt alle fouten, zodat de gewone sync niet breekt. */
    static void sync(Context c) {
        send(c, false);
    }

    /**
     * Als sync, en zegt welke agenda's (nummers op de telefoon) Tick volgens dit antwoord van deze telefoon heeft. Null:
     * er is nu niets gestuurd, of er kwam geen goed antwoord. always: ook als er net nog gestuurd is, voor wie het zeker
     * moet weten (PhoneCalLinks haalt pas daarna een andere agenda weg).
     */
    static Set<String> send(Context c, boolean always) {
        synchronized (LOCK) {
            final String key = Prefs.token(c);
            if (key.isEmpty()) return null;
            LegacyTasks tick = LegacyTasks.of(c);
            // Geen agenda's op deze Tick (of het antwoord van de server is er nog niet): het adres bestaat dan niet.
            if (!tick.serverFlag(Features.CALENDARS)) return null;
            if (!Features.on(c, Features.PHONECAL)) {
                forget(c, tick);
                return null;
            }
            Set<String> selected = PhoneCalPlan.split(Prefs.phoneCals(c));
            // Net weer aangezet: de server is alles vergeten, dus de hele lijst gaat opnieuw mee.
            boolean dirty = Prefs.phoneCalsDirty(c) || Prefs.phoneCalsOffSent(c);
            // Na de overstap weet de app nog niet welke agenda's in Tick van hemzelf zijn: het antwoord zegt dat, dus een keer
            // meteen sturen.
            boolean unknown = !selected.isEmpty() && Prefs.phoneCalsOwn(c) == null;
            if (!always && !unknown && !PhoneCalPlan.due(selected, dirty, Prefs.phoneCalsSent(c), System.currentTimeMillis())) return null;
            if (!permitted(c)) {
                Prefs.setPhoneCalsError(c, c.getString(R.string.nat_phonecal_error_permission));
                return null;
            }
            try {
                Map<String, String> names = new HashMap<>();
                // Alles uitgevinkt: dan hoeft er niets gelezen te worden.
                if (!selected.isEmpty()) for (Info i : calendars(c)) names.put(i.id, i.name);
                List<PhoneCalPlan.Cal> cals = new ArrayList<>();
                Map<String, PhoneCalPlan.Cal> byId = new HashMap<>();
                for (String id : selected) {
                    // Een agenda die van de telefoon verdwenen is (account weg) gaat niet meer mee.
                    if (!names.containsKey(id)) continue;
                    PhoneCalPlan.Cal cal = new PhoneCalPlan.Cal(id, names.get(id));
                    cals.add(cal);
                    byId.put(id, cal);
                }
                if (!cals.isEmpty()) readEvents(c.getContentResolver(), byId);
                String body = PhoneCalPlan.body(DeviceStatus.deviceName(Build.MANUFACTURER, Build.MODEL), dirty || cals.size() < selected.size(), cals);
                LegacyTasks.Answer res = tick.call("PUT", "/api/calendar/phone", body);
                if (res.status == LegacyTasks.Answer.NO_ACCOUNT) return null;
                if (!res.getOk()) {
                    Prefs.setPhoneCalsError(c, c.getString(R.string.nat_phonecal_error_send, reason(c, res.status)));
                    return null;
                }
                Set<String> known = PhoneCalPlan.known(res.body);
                Set<String> keep = PhoneCalPlan.keep(selected, known);
                // Tegelijk een nieuw vinkje gezet, of opnieuw ingelogd (de server kent ze onder de oude sleutel)? Dan niet
                // overschrijven; de volgende ronde stuurt dat.
                if (key.equals(Prefs.token(c)) && Prefs.phoneCals(c).equals(PhoneCalPlan.join(selected))) Prefs.setPhoneCals(c, PhoneCalPlan.join(keep), false);
                Prefs.setPhoneCalsOffSent(c, false);
                Prefs.setPhoneCalsSent(c, System.currentTimeMillis());
                // Na het moment: LinkPlan ziet daaraan dat een lijst van de server ouder is dan dit antwoord.
                if (key.equals(Prefs.token(c))) Prefs.setPhoneCalsOwn(c, PhoneCalPlan.own(res.body));
                return key.equals(Prefs.token(c)) ? known : null;
            } catch (ReadException e) {
                // Niets gestuurd: Tick houdt wat hij had, en de vinkjes blijven staan.
                Log.w("Tick", "Agenda's van de telefoon lezen mislukt", e);
                Prefs.setPhoneCalsError(c, c.getString(R.string.nat_phonecal_error_read));
            } catch (Exception e) {
                Log.w("Tick", "Agenda's van de telefoon sturen mislukt", e);
                Prefs.setPhoneCalsError(c, c.getString(R.string.nat_phonecal_error_send, reason(c, 500)));
            }
            return null;
        }
    }

    /**
     * De functie staat uit: de server één keer laten weten dat hij de agenda's van deze telefoon moet vergeten (een
     * lege lijst met select, zoals de oude app stuurde als je alles uitvinkte). Alleen als er iets aangevinkt was;
     * lukt het niet, dan bij een volgende ronde opnieuw. Er wordt niets uit de agenda gelezen.
     */
    private static void forget(Context c, LegacyTasks tick) {
        if (Prefs.phoneCalsOffSent(c) || PhoneCalPlan.split(Prefs.phoneCals(c)).isEmpty()) return;
        try {
            String body = PhoneCalPlan.body(DeviceStatus.deviceName(Build.MANUFACTURER, Build.MODEL), true, new ArrayList<>());
            if (tick.call("PUT", "/api/calendar/phone", body).getOk()) Prefs.setPhoneCalsOffSent(c, true);
        } catch (Exception e) {
            Log.w("Tick", "Agenda's van de telefoon afmelden mislukt", e);
        }
    }

    /** Waarom sturen niet lukte, in woorden (Sync.errorText in de oude app): geen verbinding of een fout van de server. */
    private static String reason(Context c, int status) {
        return status == LegacyTasks.Answer.OFFLINE ? c.getString(R.string.nat_error_offline)
                : c.getString(R.string.nat_error_server, String.valueOf(status));
    }

    /**
     * Alle agenda's van de telefoon met wat de app ervan zou sturen, ook de agenda's die niet zijn aangevinkt: om op de
     * telefoon te vergelijken met wat al in Tick staat (PhoneCalLinks). Er gaat niets van naar de server.
     */
    static List<PhoneCalPlan.Cal> all(Context c) throws Exception {
        List<PhoneCalPlan.Cal> out = new ArrayList<>();
        Map<String, PhoneCalPlan.Cal> byId = new HashMap<>();
        for (Info i : calendars(c)) {
            PhoneCalPlan.Cal cal = new PhoneCalPlan.Cal(i.id, i.name);
            out.add(cal);
            byId.put(i.id, cal);
        }
        if (!out.isEmpty()) readEvents(c.getContentResolver(), byId);
        return out;
    }

    /** De afspraken (herhalingen uitgeschreven, via Instances) van de gekozen agenda's in het venster. */
    private static void readEvents(ContentResolver cr, Map<String, PhoneCalPlan.Cal> byId) throws Exception {
        long now = System.currentTimeMillis();
        Uri.Builder b = CalendarContract.Instances.CONTENT_URI.buildUpon();
        ContentUris.appendId(b, now - PhoneCalPlan.BEFORE_MS);
        ContentUris.appendId(b, now + PhoneCalPlan.AFTER_MS);
        String[] proj = {
                CalendarContract.Instances.CALENDAR_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.AVAILABILITY,
                CalendarContract.Instances.STATUS, CalendarContract.Instances.SELF_ATTENDEE_STATUS,
        };
        StringBuilder in = new StringBuilder();
        List<String> args = new ArrayList<>();
        for (String id : byId.keySet()) {
            in.append(in.length() == 0 ? "?" : ",?");
            args.add(id);
        }
        try (Cursor cur = cr.query(b.build(), proj, CalendarContract.Instances.CALENDAR_ID + " IN (" + in + ")",
                args.toArray(new String[0]), CalendarContract.Instances.BEGIN)) {
            events(cur, byId);
        } catch (RuntimeException e) {
            throw new ReadException(e);
        }
    }

    static void events(Cursor cur, Map<String, PhoneCalPlan.Cal> byId) throws Exception {
        if (cur == null) throw new ReadException(null);
        int rows = 0;
        for (; cur.moveToNext(); rows++) {
            PhoneCalPlan.Cal cal = byId.get(String.valueOf(cur.getLong(0)));
            if (cal == null || cal.events.size() >= PhoneCalPlan.MAX_EVENTS) continue;
            if (PhoneCalPlan.skip(cur.isNull(6) ? 0 : cur.getInt(6), cur.isNull(7) ? 0 : cur.getInt(7))) continue;
            cal.events.add(PhoneCalPlan.event(cur.getString(1), cur.getLong(2), cur.getLong(3), cur.getInt(4) == 1,
                    cur.isNull(5) ? 0 : cur.getInt(5)));
        }
        complete(cur, rows);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private PhoneCal() {}
}
