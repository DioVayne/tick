package nl.detussenpartij.tick;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.View;
import android.widget.RemoteViews;
import android.widget.Toast;

/**
 * De widget met taken. Uit de oude app, met dezelfde namen en nummers (zie LegacyInvariants); anders is alleen waar hij
 * zijn gegevens haalt en wie er ververst: de taken en de stand van de sync komen uit de gegevenslaag (LegacyTasks), de
 * periodieke job is die van :core, en na elke ronde en elke wijziging op de telefoon tekent LegacyWidget de widgets
 * opnieuw. Staat de functie widget uit (Instellingen → Functies), dan toont hij één regel die dat zegt en ververst er
 * niets.
 */
public class TaskWidgetProvider extends AppWidgetProvider {
    static final String ACTION_REFRESH = BuildConfig.APPLICATION_ID + ".REFRESH";
    /** Interval van het automatisch verversen. */
    private static final long REFRESH_INTERVAL_MS = AlarmManager.INTERVAL_FIFTEEN_MINUTES / 3;
    /** Alleen de knop zet dit; het automatisch verversen blijft stil. */
    private static final String EXTRA_MANUAL = "manual";
    /** Zo lang wacht een tik op de knop op de server, ruim binnen de 10 s die een broadcast mag duren. */
    private static final long MANUAL_WAIT_MS = 6000;

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        for (int id : ids) manager.updateAppWidget(id, build(context, id));
        manager.notifyAppWidgetViewDataChanged(ids, R.id.list);
        if (!LegacyWidget.on(context)) {
            cancelRefresh(context);
            return;
        }
        scheduleRefresh(context);
        // De periodieke job plant :core zelf (SyncJobs), zodra er een login is.
        syncInBackground(context);
    }

    /**
     * De widget is groter of kleiner gemaakt: opnieuw opbouwen, want de maat kiest (bij Automatisch) tussen Compact en
     * Ruim (WidgetLook.isRoomy).
     */
    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id, Bundle options) {
        manager.updateAppWidget(id, build(context, id));
        manager.notifyAppWidgetViewDataChanged(new int[] {id}, R.id.list);
    }

    @Override
    public void onEnabled(Context context) {
        if (LegacyWidget.on(context)) scheduleRefresh(context);
    }

    @Override
    public void onDeleted(Context context, int[] ids) {
        for (int id : ids) Prefs.forgetWidget(context, id);
    }

    @Override
    public void onDisabled(Context context) {
        cancelRefresh(context);
    }

    private static void cancelRefresh(Context context) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        am.cancel(refreshIntent(context));
    }

    /**
     * Ververst elke 5 minuten, maar zuinig: een niet-wakkermakende, onnauwkeurige alarm.
     * Die wekt de telefoon nooit zelf; hij gaat af wanneer het toestel toch al wakker is
     * (scherm aan, ontgrendeld) en wordt in Doze vanzelf uitgesteld. Na een herstart of app-update zet
     * BootReceiver (repair) het opnieuw; onUpdate doet dat ook, maar komt na een update niet altijd.
     */
    private static void scheduleRefresh(Context context) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME,
                SystemClock.elapsedRealtime() + REFRESH_INTERVAL_MS, REFRESH_INTERVAL_MS, refreshIntent(context));
    }

    private static PendingIntent refreshIntent(Context c) {
        return PendingIntent.getBroadcast(c, 3,
                new Intent(c, TaskWidgetProvider.class).setAction(ACTION_REFRESH), PendingIntent.FLAG_IMMUTABLE);
    }

    /** De knop: dezelfde actie, maar met EXTRA_MANUAL (eigen request code, anders deelt hij de PendingIntent met het alarm). */
    private static PendingIntent manualRefreshIntent(Context c) {
        return PendingIntent.getBroadcast(c, 4, manualRefresh(c), PendingIntent.FLAG_IMMUTABLE);
    }

    /** Verversen zoals na een tik op de knop; ook voor "opnieuw proberen" in de melding bovenaan (WidgetClickActivity). */
    static Intent manualRefresh(Context c) {
        return new Intent(c, TaskWidgetProvider.class).setAction(ACTION_REFRESH).putExtra(EXTRA_MANUAL, true);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        // Ook in een proces dat de widget zelf startte: vanaf nu volgt het de gegevenslaag (wijzigingen op de telefoon).
        LegacyWidget.watch(context);
        if (!ACTION_REFRESH.equals(intent.getAction())) return;
        if (!LegacyWidget.on(context)) {
            // Uit: het alarm van een eerdere keer gaat weg en de widgets zeggen dat ze uit staan.
            cancelRefresh(context);
            updateAll(context);
            return;
        }
        if (intent.getBooleanExtra(EXTRA_MANUAL, false)) {
            // Binnen de tik verversen, met een toast als teken dat het bezig is en daarna "Bijgewerkt ✓" of de fout.
            // Geen draaiend rondje in de widget: Android 16 houdt widget-updates van een app op de achtergrond tegen
            // ("update deferred"), dus de update die het rondje weer weghaalt kwam niet aan en het bleef draaien.
            // Duurt het te lang, dan loopt de ronde door in de gegevenslaag en toont de draad de uitkomst zelf zodra hij
            // klaar is (manualRefreshFinished). De oude app gaf het dan over aan een eigen job; die is er niet meer.
            final Context app = context.getApplicationContext();
            Toast busy = Toast.makeText(app, R.string.nat_widget_refreshing, Toast.LENGTH_SHORT);
            busy.show();
            final Object lock = new Object();
            final String[] outcome = {null};
            final boolean[] late = {false};
            Thread sync = new Thread(() -> {
                try {
                    LegacyTasks data = LegacyTasks.of(app);
                    data.refresh();
                    String text = refreshOutcome(app, data);
                    boolean show;
                    synchronized (lock) {
                        outcome[0] = text;
                        show = late[0];
                    }
                    if (show) {
                        updateAll(app);
                        manualRefreshFinished(app, text);
                    }
                } catch (Throwable t) {
                    // Een fout in deze draad mag de app nooit laten crashen.
                    Log.w("Tick", "Verversen mislukt", t);
                }
            });
            try {
                sync.start();
                sync.join(MANUAL_WAIT_MS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } finally {
                updateAll(context);
            }
            String text;
            synchronized (lock) {
                text = outcome[0];
                if (text == null) late[0] = true;
            }
            if (text != null) {
                busy.cancel();
                Toast.makeText(app, text, Toast.LENGTH_SHORT).show();
            }
        } else {
            updateAll(context);
            syncInBackground(context);
        }
    }

    /**
     * Wat de toast na een handmatige verversing zegt: "Bijgewerkt ✓" of de fout, ook als er niets veranderd is.
     * Geen statusregel in de widget: Android 16 houdt widget-updates van een app op de achtergrond tegen
     * ("update deferred") en niet elke launcher haalt die later op, dus zo'n regel kon blijven hangen. Een toast
     * toont het systeem zelf. Blokkeert (gegevenslaag).
     */
    static String refreshOutcome(Context app, LegacyTasks data) {
        LegacyTasks.Widget now = data.widget(System.currentTimeMillis());
        if (!now.paired) return app.getString(R.string.nat_sync_failed, app.getString(R.string.nat_error_no_key));
        String error = TaskListService.Factory.syncError(app, now);
        return error.isEmpty() ? app.getString(R.string.nat_widget_refreshed) : error;
    }

    /** Tijd van de laatste geslaagde verversing: vandaag alleen de tijd, anders met datum. */
    static String syncTime(Context c, long ms) {
        if (ms <= 0) return "";
        java.util.Date when = new java.util.Date(ms);
        String time = android.text.format.DateFormat.getTimeFormat(c).format(when);
        if (android.text.format.DateUtils.isToday(ms)) return time;
        return android.text.format.DateFormat.format("d MMM", when) + " " + time;
    }

    /** De tik duurde te lang: de uitkomst komt dan later, als toast. */
    static void manualRefreshFinished(Context app, String text) {
        // Wachten tot de toast is doorgegeven: daarna kan Android de app meteen weer bevriezen.
        java.util.concurrent.CountDownLatch shown = new java.util.concurrent.CountDownLatch(1);
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                android.widget.Toast.makeText(app, text, android.widget.Toast.LENGTH_SHORT).show();
            } finally {
                shown.countDown();
            }
        });
        try {
            shown.await(2, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    /** Haalt de lijst van de server op, zonder de hoofdthread te blokkeren. */
    private void syncInBackground(Context context) {
        final Context app = context.getApplicationContext();
        final PendingResult result = goAsync();
        new Thread(() -> {
            try {
                // Na de ronde tekent LegacyWidget de widgets opnieuw (SyncHooks.afterSync), ook als hij mislukte.
                LegacyTasks.of(app).sync();
            } catch (Throwable t) {
                Log.w("Tick", "Verversen mislukt", t);
            } finally {
                result.finish();
            }
        }).start();
    }

    /** Bouwt alle widgets opnieuw op vanuit de opgeslagen lijst (direct, zonder netwerk). */
    static void updateAll(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, TaskWidgetProvider.class));
        for (int id : ids) {
            // Eén widget die niet op te bouwen is, mag de andere niet tegenhouden.
            try {
                manager.updateAppWidget(id, build(context, id));
            } catch (RuntimeException e) {
                Log.w("Tick", "Widget " + id + " opbouwen mislukt", e);
            }
        }
        manager.notifyAppWidgetViewDataChanged(ids, R.id.list);
    }

    /**
     * Na een app-update of herstart (BootReceiver): alle widgets opnieuw opbouwen met verse tikacties en lijstkoppeling,
     * en het verversalarm opnieuw zetten. Android roept onUpdate na een update niet altijd aan (AfterRestart). Ook als de
     * functie widget aangaat. Zonder widgets, of met de functie uit, komt er geen alarm.
     */
    static void repair(Context context) {
        boolean any = false;
        try {
            updateAll(context);
            any = AppWidgetManager.getInstance(context)
                    .getAppWidgetIds(new ComponentName(context, TaskWidgetProvider.class)).length > 0;
        } catch (RuntimeException e) {
            Log.w("Tick", "Widgets herstellen mislukt", e);
        }
        if (any && LegacyWidget.on(context)) scheduleRefresh(context);
        else cancelRefresh(context);
    }

    /** De functie widget ging uit: geen alarm meer, en de widgets tonen dat ze uit staan. */
    static void switchedOff(Context context) {
        cancelRefresh(context);
        try {
            updateAll(context);
        } catch (RuntimeException e) {
            Log.w("Tick", "Widgets bijwerken mislukt", e);
        }
    }

    /** De kop van een widget: de lijstnaam, "Vandaag" of (bij Alles) de naam van de app. */
    static String title(Context c, String view) {
        if (view == null || view.isEmpty()) return c.getString(R.string.app_name);
        if (WidgetFilter.TODAY.equals(view)) return c.getString(R.string.today_title);
        return view;
    }

    private static RemoteViews build(Context c, int widgetId) {
        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.widget_tasks);
        String view = Prefs.widgetView(c, widgetId);
        rv.setTextViewText(R.id.header_title, title(c, view));
        WidgetLook look = WidgetRows.lookOf(c, widgetId);
        rv.setTextViewTextSize(R.id.header_title, TypedValue.COMPLEX_UNIT_SP, look.headerSp());
        // Getint onder de kaartjes (Ruim), vlak met lijntjes (Compact).
        rv.setInt(R.id.widget_root, "setBackgroundResource", WidgetRows.background(look));

        Intent svc = new Intent(c, TaskListService.class);
        svc.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        svc.setData(Uri.parse(svc.toUri(Intent.URI_INTENT_SCHEME)));
        rv.setRemoteAdapter(R.id.list, svc);
        // Een melding (geen verbinding, koppelen, leeg, ...) staat als eerste regel in de lijst; zie TaskListService.statusRow.

        // Sjabloon voor klikken op een rij; id en actie (afvinken/openen) komen via de fill-in intent van elke rij.
        rv.setPendingIntentTemplate(R.id.list, PendingIntent.getActivity(c, 0,
                new Intent(c, WidgetClickActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE));

        // De titel opent Tick: een widget met één lijst of Vandaag op dat scherm (Launch.list, de schil leest de extra),
        // de widget met alle taken de app waar hij was.
        boolean on = LegacyWidget.on(c);
        Intent open = view.isEmpty() || !on ? Launch.app(c) : Launch.list(c, view);
        rv.setOnClickPendingIntent(R.id.header_title, PendingIntent.getActivity(c, 2000 + widgetId, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        // Uit (de functie widget): geen knoppen; de lijst toont één regel die het zegt (TaskListService).
        rv.setViewVisibility(R.id.btn_add, on ? View.VISIBLE : View.GONE);
        rv.setViewVisibility(R.id.btn_refresh, on ? View.VISIBLE : View.GONE);
        if (!on) return rv;
        // Snel toevoegen in de lijst van deze widget (of met een herinnering vandaag); eigen request code per widget,
        // anders delen de widgets één PendingIntent met de extra's van de laatste. Staat snel toevoegen uit (de functie
        // quickadd), dan opent de plus de app op dit scherm.
        Intent add = Features.on(c, Features.QUICKADD)
                ? new Intent(c, QuickAddActivity.class).putExtra(QuickAddActivity.EXTRA_VIEW, view)
                : Launch.list(c, view);
        rv.setOnClickPendingIntent(R.id.btn_add, PendingIntent.getActivity(c, 1000 + widgetId, add,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        rv.setContentDescription(R.id.btn_add, c.getString(R.string.ui_new_task)); // taal van de app, zie WidgetRows.bindWords
        rv.setOnClickPendingIntent(R.id.btn_refresh, manualRefreshIntent(c));
        // De tijd van de laatste verversing staat niet meer in beeld (alleen als hij oud is, zie WidgetStatus), maar
        // een schermlezer hoort hem bij de knop.
        long last = Prefs.lastSync(c);
        rv.setContentDescription(R.id.btn_refresh, last > 0
                ? c.getString(R.string.nat_refresh_synced, syncTime(c, last)) : c.getString(R.string.nat_refresh));
        return rv;
    }
}
