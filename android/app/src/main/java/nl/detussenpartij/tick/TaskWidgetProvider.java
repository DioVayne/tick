package nl.detussenpartij.tick;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.widget.RemoteViews;
import android.widget.Toast;

import java.util.function.Consumer;

public class TaskWidgetProvider extends AppWidgetProvider {
    static final String ACTION_REFRESH = BuildConfig.APPLICATION_ID + ".REFRESH";
    /** Interval van het automatisch verversen. */
    private static final long REFRESH_INTERVAL_MS = AlarmManager.INTERVAL_FIFTEEN_MINUTES / 3;
    /** Alleen de knop zet dit; het automatisch verversen blijft stil. */
    private static final String EXTRA_MANUAL = "manual";
    /** Zo lang wacht een tik op de knop op de server (naast de hoofdthread), ruim binnen de 10 s die een broadcast mag duren. */
    private static final long MANUAL_WAIT_MS = 6000;

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        updateAll(context);
        scheduleRefresh(context);
        SyncJob.schedulePeriodic(context);
        syncInBackground(context);
    }

    /**
     * De widget is groter of kleiner gemaakt: opnieuw opbouwen, want de maat kiest (bij Automatisch) tussen Compact en
     * Ruim (WidgetLook.isRoomy).
     */
    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id, Bundle options) {
        final Context app = context.getApplicationContext();
        final PendingResult result = goAsync();
        new Thread(() -> {
            try {
                updateAll(app);
            } finally {
                if (result != null) result.finish();
            }
        }).start();
    }

    @Override
    public void onEnabled(Context context) {
        scheduleRefresh(context);
    }

    @Override
    public void onDeleted(Context context, int[] ids) {
        for (int id : ids) Prefs.forgetWidget(context, id);
    }

    @Override
    public void onDisabled(Context context) {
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
        if (!ACTION_REFRESH.equals(intent.getAction())) return;
        if (intent.getBooleanExtra(EXTRA_MANUAL, false)) {
            // Binnen de tik verversen, met een toast als teken dat het bezig is en daarna "Bijgewerkt ✓" of de fout.
            // Geen draaiend rondje in de widget: Android 16 houdt widget-updates van een app op de achtergrond tegen
            // ("update deferred"), dus de update die het rondje weer weghaalt kwam niet aan en het bleef draaien.
            // Duurt het te lang, dan neemt een expedited job het over (een draad uit goAsync() kan bevriezen); die toont
            // de uitkomst zelf (manualRefreshFinished).
            final Context app = context.getApplicationContext();
            Toast busy = Toast.makeText(app, R.string.widget_refreshing, Toast.LENGTH_SHORT);
            busy.show();
            final PendingResult result = goAsync();
            final long tapped = System.currentTimeMillis();
            awaitOffMain(() -> Sync.refresh(app, true, true), MANUAL_WAIT_MS, inTime -> {
                updateAll(app);
                if (inTime) {
                    busy.cancel();
                    manualRefreshFinished(app);
                } else {
                    SyncJob.syncNow(app);
                }
                WidgetDraw.afterHold(app, tapped);
            }, result::finish);
        } else {
            updateAll(context);
            syncInBackground(context);
        }
    }

    /**
     * Na de handmatige verversing (in SyncJob): een toast met "Bijgewerkt ✓" of de fout, ook als er niets veranderd is.
     * Geen statusregel in de widget: Android 16 houdt widget-updates van een app op de achtergrond tegen
     * ("update deferred") en niet elke launcher haalt die later op, dus zo'n regel kon blijven hangen. Een toast
     * toont het systeem zelf.
     */
    /** Tijd van de laatste geslaagde verversing: vandaag alleen de tijd, anders met datum. */
    static String syncTime(Context c, long ms) {
        if (ms <= 0) return "";
        java.util.Date when = new java.util.Date(ms);
        String time = android.text.format.DateFormat.getTimeFormat(c).format(when);
        if (android.text.format.DateUtils.isToday(ms)) return time;
        return android.text.format.DateFormat.format("d MMM", when) + " " + time;
    }

    /** De uitkomst als toast, vanaf een achtergronddraad: na de tik zelf, of via SyncJob 3 als die te lang duurde. */
    static void manualRefreshFinished(Context app) {
        String error = Prefs.syncError(app);
        String text = error.isEmpty() ? app.getString(R.string.widget_refreshed) : error;
        // Wachten tot de toast is doorgegeven: na jobFinished kan Android de app meteen weer bevriezen.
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

    /**
     * Draait sync en wacht daar hooguit waitMs op, zonder de aanroeper (de hoofdthread) vast te houden. Daarna done, met
     * of sync op tijd klaar was, en altijd finish (het einde van de broadcast). Een fout mag de app nooit laten crashen.
     */
    static void awaitOffMain(Runnable sync, long waitMs, Consumer<Boolean> done, Runnable finish) {
        new Thread(() -> {
            try {
                Thread work = new Thread(() -> {
                    try {
                        sync.run();
                    } catch (Throwable t) {
                        Log.w("Tick", "Verversen mislukt", t);
                    }
                });
                work.start();
                work.join(waitMs);
                done.accept(!work.isAlive());
            } catch (Throwable t) {
                Log.w("Tick", "Verversen afronden mislukt", t);
            } finally {
                finish.run();
            }
        }).start();
    }

    /** Haalt de lijst van de server op, zonder de hoofdthread te blokkeren. */
    private void syncInBackground(Context context) {
        final Context app = context.getApplicationContext();
        final PendingResult result = goAsync();
        new Thread(() -> {
            try {
                Sync.refresh(app);
            } finally {
                result.finish();
            }
        }).start();
    }

    /**
     * Bouwt alle widgets opnieuw op vanuit de opgeslagen lijst (zonder netwerk), op de tekendraad (WidgetDraw). Op de
     * hoofdthread keert dit meteen terug; daarbuiten als de widgets getekend zijn.
     */
    static void updateAll(Context context) {
        WidgetDraw.now(context);
    }

    /** Het tekenen zelf; alleen voor WidgetDraw. */
    static void drawAll(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, TaskWidgetProvider.class));
        int budget = WidgetSize.budget(ids.length);
        for (int id : ids) {
            // Neemt het systeem een widget niet aan, dan met minder rijen en ten slotte zonder: oude rijen blijven niet
            // staan. En één widget die niet op te bouwen is, mag de andere niet tegenhouden.
            for (int room : new int[] {budget, budget / 4, 0}) {
                try {
                    manager.updateAppWidget(id, build(context, id, room));
                    break;
                } catch (RuntimeException e) {
                    Log.w("Tick", "Widget " + id + " opbouwen mislukt (" + room + ")", e);
                }
            }
        }
    }

    /**
     * Na een app-update of herstart (BootReceiver): alle widgets opnieuw opbouwen met verse tikacties en rijen,
     * en het verversalarm opnieuw zetten. Android roept onUpdate na een update niet altijd aan (AfterRestart).
     */
    static void repair(Context context) {
        try {
            updateAll(context);
        } catch (RuntimeException e) {
            Log.w("Tick", "Widgets herstellen mislukt", e);
        }
        scheduleRefresh(context);
    }

    /** De kop van een widget: de lijstnaam, "Vandaag" of (bij Alles) de naam van de app. */
    static String title(Context c, String view) {
        if (view == null || view.isEmpty()) return c.getString(R.string.app_name);
        if (WidgetFilter.TODAY.equals(view)) return c.getString(R.string.widget_view_today);
        return view;
    }

    /** Opent Tick in de app (TWA), niet in de standaardbrowser; bij een widget met één lijst op die lijst. */
    static Intent open(Context c, String view) {
        boolean oneList = view != null && !view.isEmpty() && !WidgetFilter.TODAY.equals(view);
        return oneList ? Launch.list(c, view)
                : new Intent(c, TickLauncherActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    /** De hele widget, met zijn rijen erbij: die samen hooguit ongeveer budget bytes (WidgetSize). */
    private static RemoteViews build(Context c, int widgetId, int budget) {
        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.widget_tasks);
        TaskListService.Factory rows = new TaskListService.Factory(c, widgetId);
        rows.onDataSetChanged();
        String view = Prefs.widgetView(c, widgetId);
        // Niet gekoppeld: ook niet de naam van een lijst van wie er was.
        rv.setTextViewText(R.id.header_title, title(c, Prefs.token(c).isEmpty() ? "" : view));
        WidgetLook look = WidgetRows.lookOf(c, widgetId);
        rv.setTextViewTextSize(R.id.header_title, TypedValue.COMPLEX_UNIT_SP, look.headerSp());
        // Getint onder de kaartjes (Ruim), vlak met lijntjes (Compact).
        rv.setInt(R.id.widget_root, "setBackgroundResource", WidgetRows.background(look));

        // De rijen gaan mee (zie TaskListService): het startscherm hoeft er niets voor op te halen.
        rv.setRemoteAdapter(R.id.list, rows.items(budget));
        // Een melding (geen verbinding, koppelen, leeg, ...) staat als eerste regel in de lijst; zie TaskListService.statusRow.

        // Sjabloon voor klikken op een rij; id en actie (afvinken/openen) komen via de fill-in intent van elke rij.
        rv.setPendingIntentTemplate(R.id.list, PendingIntent.getActivity(c, 0,
                new Intent(c, WidgetClickActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE));

        rv.setOnClickPendingIntent(R.id.header_title, PendingIntent.getActivity(c, 2000 + widgetId, open(c, view),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        // Snel toevoegen in de lijst van deze widget (of met een herinnering vandaag); eigen request code per widget,
        // anders delen de widgets één PendingIntent met de extra's van de laatste.
        Intent add = new Intent(c, QuickAddActivity.class).putExtra(QuickAddActivity.EXTRA_VIEW, view);
        rv.setOnClickPendingIntent(R.id.btn_add, PendingIntent.getActivity(c, 1000 + widgetId, add,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        rv.setOnClickPendingIntent(R.id.btn_refresh, manualRefreshIntent(c));
        // De tijd van de laatste verversing staat niet meer in beeld (alleen als hij oud is, zie WidgetStatus), maar
        // een schermlezer hoort hem bij de knop.
        long last = Prefs.lastSync(c);
        rv.setContentDescription(R.id.btn_refresh, last > 0
                ? c.getString(R.string.refresh_synced, syncTime(c, last)) : c.getString(R.string.refresh));
        return rv;
    }
}
