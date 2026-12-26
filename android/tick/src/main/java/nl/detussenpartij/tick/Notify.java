package nl.detussenpartij.tick;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import nl.detussenpartij.tick.core.account.SessionMark;
import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;

/** Meldingen op het toestel; nu alleen voor locatiereminders. */
final class Notify {
    static final String CHANNEL = "locatie";

    /** Maakt het kanaal "locatie" aan (mag vaker), zodat het al in te stellen is voordat er een melding is. */
    static NotificationChannel ensureChannel(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, c.getString(R.string.nat_loc_channel), NotificationManager.IMPORTANCE_HIGH));
        return nm.getNotificationChannel(CHANNEL);
    }

    /** Of het kanaal "locatie" door de gebruiker uitgezet is. */
    static boolean channelBlocked(Context c) {
        NotificationChannel ch = ensureChannel(c);
        return ch == null || ch.getImportance() == NotificationManager.IMPORTANCE_NONE;
    }

    /** Extra in de melding: GeoPlan.key van de plek, voor het wegvegen (ook na doneFailed). */
    private static final String EXTRA_KEY = "tick_key";
    /** Extra in de melding: de keer (repeat.at) waar een herhalende taak op stond toen de melding kwam. */
    private static final String EXTRA_OCCURRENCE = "tick_occurrence";

    /**
     * Melding voor een taak bij aankomst of vertrek. Tik opent de app (met het id van de taak erbij), "Afvinken" rondt hem af,
     * wegvegen zet de herinnering weer klaar voor de volgende keer. key: GeoPlan.key van de plek.
     * occurrence: NotifyDecision.occurrence, zodat "Afvinken" in een oude melding niet de volgende keer afvinkt.
     * Geeft false als meldingen (of het kanaal "locatie") uit staan en er dus niets te zien is, en ook als het account
     * van deze taak intussen van de telefoon is (SessionMark): dan komt er geen melding meer van.
     */
    static boolean location(Context c, String id, String key, String occurrence, String title, String text) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (channelBlocked(c) || !nm.areNotificationsEnabled()) return false;
        try {
            Notification notification = build(c, id, key, occurrence, title, text);
            return SessionMark.guarded(() -> nm.notify(id.hashCode(), notification));
        } catch (SecurityException e) {
            return false; // geen toestemming voor meldingen (meer)
        }
    }

    private static Notification build(Context c, String id, String key, String occurrence, String title, String text) {
        int code = id.hashCode();
        // Eigen data-URI per taak, zodat de PendingIntents van verschillende taken elkaar niet overschrijven.
        Uri data = Uri.parse("tick://taak/" + Uri.encode(id));
        // Openen: het startscherm van de app, met het id van de taak erbij (EXTRA_ID) voor als de app daar de taak
        // mee wil openen. (In de oude app: via WidgetClickActivity naar de taak in de TWA.)
        PendingIntent open = PendingIntent.getActivity(c, code,
                openApp(c).setData(data).putExtra(ActionReceiver.EXTRA_ID, id),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent done = PendingIntent.getBroadcast(c, code,
                new Intent(c, ActionReceiver.class).setAction(ActionReceiver.ACTION_DONE).setData(data)
                        .putExtra(ActionReceiver.EXTRA_ID, id)
                        .putExtra(ActionReceiver.EXTRA_FROM_NOTIFICATION, true)
                        .putExtra(ActionReceiver.EXTRA_OCCURRENCE, occurrence),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        // Wegvegen (niet tikken of afvinken): de herinnering komt de volgende keer terug. Eigen request-code, zodat hij
        // de intent van "Afvinken" niet overschrijft. Zonder key (oude melding) geen actie.
        PendingIntent dismissed = key == null ? null : PendingIntent.getBroadcast(c, code ^ 0x5EED,
                new Intent(c, ActionReceiver.class).setAction(ActionReceiver.ACTION_DISMISSED).setData(data)
                        .putExtra(ActionReceiver.EXTRA_ID, id)
                        .putExtra(ActionReceiver.EXTRA_KEY, key),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Bundle extras = new Bundle();
        if (key != null) extras.putString(EXTRA_KEY, key);
        if (occurrence != null) extras.putString(EXTRA_OCCURRENCE, occurrence);

        return new Notification.Builder(c, CHANNEL)
                .addExtras(extras)
                .setDeleteIntent(dismissed)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true) // een bijgewerkte melding (afvinken mislukt) trilt niet opnieuw
                .addAction(new Notification.Action.Builder(Icon.createWithResource(c, R.drawable.ic_check_done),
                        c.getString(R.string.nat_loc_done), done).build())
                .build();
    }

    /**
     * De intent die de app opent: het startscherm van dit pakket, bij naam (dus zonder dat de app tick://-links hoeft
     * te claimen; de data-URI maakt alleen de PendingIntents per taak verschillend).
     */
    static Intent openApp(Context c) {
        Intent launch = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
        if (launch == null) launch = new Intent(Intent.ACTION_MAIN).setPackage(c.getPackageName());
        return launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    static void cancel(Context c, String id) {
        c.getSystemService(NotificationManager.class).cancel(id.hashCode());
    }

    /**
     * Haalt locatiemeldingen weg die niet meer kloppen (NotifyDecision.oldAlert): de taak is elders afgevinkt,
     * verwijderd, doorgeschoven of verplaatst. Weghalen telt niet als wegvegen. Blokkeert (gegevenslaag).
     */
    static void sweep(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        List<StatusBarNotification> alerts = new ArrayList<>();
        for (StatusBarNotification sbn : nm.getActiveNotifications()) if (isPlace(sbn)) alerts.add(sbn);
        if (alerts.isEmpty()) return;
        // Eerst de meldingen, dan de taken: zo is de lijst nooit ouder dan de melding.
        String cache = LegacyTasks.of(c).cacheOrNull();
        if (cache == null) return;
        try {
            JSONArray tasks = new JSONArray(cache);
            for (StatusBarNotification sbn : alerts) {
                Bundle extras = sbn.getNotification().extras;
                if (NotifyDecision.oldAlert(tasks, sbn.getId(), extras.getString(EXTRA_KEY), extras.getString(EXTRA_OCCURRENCE))) {
                    // Intussen iemand anders: dan kan er onder dit id een melding van die persoon staan.
                    SessionMark.guarded(() -> nm.cancel(sbn.getTag(), sbn.getId()));
                }
            }
        } catch (JSONException e) {
            Log.w("Tick", "Oude locatiemeldingen opruimen mislukt", e);
        }
    }

    /** Een locatiemelding van een taak (de proefmelding van PlaceCheck heeft hetzelfde kanaal, maar geen key). */
    private static boolean isPlace(StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        return CHANNEL.equals(n.getChannelId()) && n.extras.getString(EXTRA_KEY) != null;
    }

    private Notify() {}
}
