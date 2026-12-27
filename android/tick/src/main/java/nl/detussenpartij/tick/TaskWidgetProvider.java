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
import android.view.View;
import android.widget.RemoteViews;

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

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        if (!LegacyWidget.on(context)) {
            cancelRefresh(context);
            draw(context, false);
            return;
        }
        scheduleRefresh(context);
        // De periodieke job plant :core zelf (SyncJobs), zodra er een login is.
        draw(context, true);
    }

    /**
     * De widget is groter of kleiner gemaakt: opnieuw opbouwen, want de maat kiest (bij Automatisch) tussen Compact en
     * Ruim (WidgetLook.isRoomy).
     */
    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id, Bundle options) {
        draw(context, false);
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

    /** Wat de knop stuurt. */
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
            draw(context, false);
            return;
        }
        if (intent.getBooleanExtra(EXTRA_MANUAL, false)) {
            refreshByUser(context, ending(goAsync()));
        } else {
            draw(context, true);
        }
    }

    /**
     * Verversen omdat iemand erom vroeg (de knop, of "opnieuw proberen" in de melding bovenaan): met een toast als teken
     * dat het bezig is en daarna de uitkomst. Op de hoofdthread; keert meteen terug (WidgetRefresh). end: als een
     * broadcast mag eindigen.
     */
    static void refreshByUser(Context context, Runnable end) {
        WidgetRefresh.byUser(context.getApplicationContext(), end);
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

    /**
     * Tekent de widgets met wat de telefoon heeft en haalt (sync) de lijst van de server op, zonder de hoofdthread te
     * blokkeren. De broadcast blijft open tot het klaar is; daarom hooguit één keer per broadcast.
     */
    private void draw(Context context, boolean sync) {
        WidgetRefresh.quietly(context.getApplicationContext(), sync, ending(goAsync()));
    }

    /** Sluit de broadcast af. Zonder result (onReceive rechtstreeks aangeroepen, niet door Android) valt er niets te sluiten. */
    private static Runnable ending(PendingResult result) {
        return () -> {
            if (result != null) result.finish();
        };
    }

    /**
     * Bouwt alle widgets opnieuw op met wat de telefoon heeft (geen netwerk), op de tekendraad (WidgetDraw). Op de
     * hoofdthread keert dit meteen terug; daarbuiten als de widgets getekend zijn.
     */
    static void updateAll(Context context) {
        WidgetDraw.now(context);
    }

    /** Het tekenen zelf. Alleen voor WidgetDraw: leest de database. */
    static void drawAll(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, TaskWidgetProvider.class));
        if (ids.length == 0) return;
        // Heet de lijst van een widget intussen anders, dan nu ook de titel en de plus.
        if (LegacyWidget.on(context)) {
            try {
                LegacyWidget.follow(context);
            } catch (RuntimeException e) {
                Log.w("Tick", "Widget kan de lijst niet volgen", e);
            }
        }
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

    /** De hele widget, met zijn rijen erbij: samen hooguit ongeveer budget bytes. */
    private static RemoteViews build(Context c, int widgetId, int budget) {
        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.widget_tasks);
        boolean on = LegacyWidget.on(c);
        TaskListService.Factory rows = new TaskListService.Factory(c, widgetId);
        rows.onDataSetChanged();
        String view = Prefs.widgetView(c, widgetId);
        // Niemand ingelogd: ook niet de naam van een lijst van wie er was.
        rv.setTextViewText(R.id.header_title, title(c, rows.paired() ? view : ""));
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

        // De titel opent Tick: een widget met één lijst of Vandaag op dat scherm (Launch.list, de schil leest de extra),
        // de widget met alle taken de app waar hij was.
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
