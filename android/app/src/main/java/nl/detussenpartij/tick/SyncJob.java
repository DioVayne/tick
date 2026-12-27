package nl.detussenpartij.tick;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.os.PersistableBundle;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Verversen op de achtergrond, zodat nieuwe of gewijzigde plekken ook zonder widget of herstart een geofence krijgen.
 * Job 1: elke 15 minuten (met netwerk), met daarna het vangnet voor aankomstmeldingen (SafetyNet). Job 2: zo snel mogelijk, bijvoorbeeld na een plek in de PWA (tick://sync).
 * Job 3: direct (expedited), na een tik op de verversknop van de widget.
 * Job 4: de wachtrij (Outbox) opnieuw versturen zodra er netwerk is en de wachttijd om is; blijft staan na een herstart.
 * Job 5: direct (expedited), houdt de app wakker na afvinken of ongedaan maken in de widget of een melding (AfterTap).
 * Job 7: na uitloggen op deze telefoon: de laatste wijzigingen versturen en de sleutel intrekken (Farewell).
 * Job 6: tien seconden na die tik; maakt het af als de app onderweg gestopt is.
 */
public class SyncJob extends JobService {
    static final int PERIODIC = 1;
    static final int SOON = 2;
    static final int MANUAL = 3;
    static final int FLUSH = 4;
    static final int AFTER_TAP = 5;
    static final int AFTER_TAP_AGAIN = 6;
    static final int FAREWELL = 7;
    /** Zoveel keer opnieuw (elke 10 s) als de server de wijziging uit de PWA nog niet heeft: samen ongeveer een minuut. */
    private static final int MAX_ATTEMPTS = 5;

    /** Plant het periodieke verversen, alleen als het er nog niet staat. Blijft staan na een herstart. */
    static void schedulePeriodic(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js.getPendingJob(PERIODIC) != null) return;
        js.schedule(new JobInfo.Builder(PERIODIC, new ComponentName(c, SyncJob.class))
                .setPeriodic(15 * 60 * 1000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build());
    }

    /**
     * Eén keer verversen zodra er netwerk is. Met een taak en zijn vorige updated_at (since) kijkt de job daarna of
     * de wijziging al op de server staat, en probeert hij het anders na 10 seconden opnieuw.
     */
    static void syncSoon(Context c, String taskId, String since, int attempt) {
        PersistableBundle extras = new PersistableBundle();
        extras.putString("task", taskId == null ? "" : taskId);
        extras.putString("since", since == null ? "" : since);
        extras.putInt("attempt", attempt);
        c.getSystemService(JobScheduler.class).schedule(new JobInfo.Builder(SOON, new ComponentName(c, SyncJob.class))
                .setMinimumLatency(attempt == 0 ? 0 : 10_000)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setExtras(extras)
                .build());
    }

    /**
     * Nu verversen omdat de gebruiker erom vroeg. Expedited, zodat hij meteen loopt en de app niet bevriest; zonder
     * netwerkvoorwaarde, zodat je offline direct "geen verbinding" ziet. Lukt plannen niet (quotum), dan job 2.
     */
    static void syncNow(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        int r;
        try {
            r = js.schedule(new JobInfo.Builder(MANUAL, new ComponentName(c, SyncJob.class)).setExpedited(true).build());
        } catch (RuntimeException e) {
            r = JobScheduler.RESULT_FAILURE;
        }
        if (r != JobScheduler.RESULT_SUCCESS) syncSoon(c, null, null, 0);
    }

    /**
     * De wachtrij versturen zodra er netwerk is, op zijn vroegst na delayMs. Vervangt een eerder geplande keer. Niet
     * aanroepen vanuit job 4 zelf (dat zou hem stoppen); die plant zichzelf opnieuw na jobFinished.
     */
    static void flushLater(Context c, long delayMs) {
        try {
            c.getSystemService(JobScheduler.class).schedule(new JobInfo.Builder(FLUSH, new ComponentName(c, SyncJob.class))
                    .setMinimumLatency(Math.max(0, delayMs))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build());
        } catch (RuntimeException e) {
            Log.w("Tick", "Wachtrij-job plannen mislukt", e); // de 5-minutenverversing probeert het ook
        }
    }

    /**
     * De app wakker houden na een tik (AfterTap). Zonder netwerkvoorwaarde: de rij moet ook zonder verbinding weg.
     * false: Android weigert.
     */
    static boolean afterTap(Context c) {
        try {
            return c.getSystemService(JobScheduler.class).schedule(new JobInfo.Builder(AFTER_TAP, new ComponentName(c, SyncJob.class))
                    .setExpedited(true)
                    .build()) == JobScheduler.RESULT_SUCCESS;
        } catch (RuntimeException e) {
            Log.w("Tick", "Job na een tik plannen mislukt", e); // het werk loopt gewoon, en job 4 vangt de wachtrij op
            return false;
        }
    }

    /**
     * Voor als de app na een tik gestopt wordt. Job 5 staat dan wel weer klaar, maar Android 16 start hem pas als er
     * iets anders gebeurt (gemeten: na 40 s nog niet). Een job met een tijd gaat wel vanzelf af.
     */
    static void afterTapAgain(Context c) {
        try {
            c.getSystemService(JobScheduler.class).schedule(new JobInfo.Builder(AFTER_TAP_AGAIN, new ComponentName(c, SyncJob.class))
                    .setMinimumLatency(10_000)
                    .setOverrideDeadline(10_000)
                    .build());
        } catch (RuntimeException e) {
            Log.w("Tick", "Job na een tik plannen mislukt", e);
        }
    }

    static void cancelAfterTapAgain(Context c) {
        c.getSystemService(JobScheduler.class).cancel(AFTER_TAP_AGAIN);
    }

    /** Het afscheid (Farewell) zodra er netwerk is, ook na een herstart; mislukt het, dan met steeds langere pauzes. */
    static void farewell(Context c) {
        try {
            c.getSystemService(JobScheduler.class).schedule(new JobInfo.Builder(FAREWELL, new ComponentName(c, SyncJob.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build());
        } catch (RuntimeException e) {
            Log.w("Tick", "Uitlog-job plannen mislukt", e); // de periodieke job doet het ook (onStartJob)
        }
    }

    static void cancelFarewell(Context c) {
        c.getSystemService(JobScheduler.class).cancel(FAREWELL);
    }

    /** De wachtrij is leeg: de geplande keer is niet meer nodig. */
    static void cancelFlush(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js.getPendingJob(FLUSH) != null) js.cancel(FLUSH);
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        if (afterTap(params)) return AfterTap.started(this, params);
        final Context app = getApplicationContext();
        if (params.getJobId() == FAREWELL) {
            new Thread(() -> jobFinished(params, !Farewell.run(app))).start();
            return true;
        }
        if (params.getJobId() == FLUSH) {
            new Thread(() -> {
                Log.i("Tick", "SyncJob 4: wachtrij versturen");
                if (!Prefs.token(app).isEmpty()) Sync.refresh(app, false, false);
                jobFinished(params, false);
                // Pas na jobFinished: een nieuwe job met hetzelfde id zou deze anders stoppen.
                Sync.scheduleFlush(app);
            }).start();
            return true;
        }
        new Thread(() -> {
            Log.i("Tick", "SyncJob " + params.getJobId() + ": verversen");
            if (!Prefs.token(app).isEmpty()) Sync.refresh(app, params.getJobId() == MANUAL, true);
            if (params.getJobId() == PERIODIC) Farewell.run(app);
            // Het vangnet voor aankomstmeldingen die Android niet gaf (zie SafetyNet); alleen in de periodieke job.
            if (params.getJobId() == PERIODIC && !Prefs.token(app).isEmpty()) SafetyNet.check(app);
            Updates.checkIfDue(app);
            if (params.getJobId() == MANUAL) {
                TaskWidgetProvider.manualRefreshFinished(app);
                jobFinished(params, false);
                return;
            }
            PersistableBundle extras = params.getExtras();
            String task = extras.getString("task", "");
            String since = extras.getString("since", "");
            int attempt = extras.getInt("attempt", 0);
            // Eerst afmelden: een nieuwe job met hetzelfde id zou deze (nog lopende) anders stoppen.
            jobFinished(params, false);
            if (params.getJobId() == SOON && !task.isEmpty() && !Prefs.token(app).isEmpty()
                    && since.equals(updatedAt(app, task)) && attempt < MAX_ATTEMPTS) {
                Log.i("Tick", "SyncJob: taak nog niet gewijzigd op de server, poging " + (attempt + 1));
                syncSoon(app, task, since, attempt + 1);
            }
        }).start();
        return true;
    }

    private static boolean afterTap(JobParameters params) {
        return params.getJobId() == AFTER_TAP || params.getJobId() == AFTER_TAP_AGAIN;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        if (afterTap(params)) return AfterTap.stopped(params);
        return true; // bijvoorbeeld netwerk weg: later opnieuw
    }

    /** updated_at van de taak in de laatst opgehaalde lijst, of "" als hij er niet (meer) in staat. */
    private static String updatedAt(Context c, String id) {
        try {
            JSONArray arr = new JSONArray(Prefs.cache(c));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject t = arr.optJSONObject(i);
                if (t != null && id.equals(t.optString("id"))) return t.optString("updated_at");
            }
        } catch (Exception ignored) {
            // lege of kapotte cache: behandelen als "niet gevonden"
        }
        return "";
    }
}
