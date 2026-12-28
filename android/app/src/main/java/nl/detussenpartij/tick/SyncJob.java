package nl.detussenpartij.tick;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.PersistableBundle;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Verversen op de achtergrond, zodat nieuwe of gewijzigde plekken ook zonder widget of herstart een geofence krijgen.
 * Job 1: elke 15 minuten (met netwerk), met daarna het vangnet voor aankomstmeldingen (SafetyNet). Job 2: zo snel mogelijk, bijvoorbeeld na een plek in de PWA (tick://sync).
 * Job 3: direct (expedited), na een tik op de verversknop van de widget.
 * Job 4: de wachtrij (Outbox) opnieuw versturen zodra er netwerk is en de wachttijd om is; blijft staan na een herstart.
 *   Na een tik die niet weg kon meteen en expedited: zo gaat hij ook met de batterijbesparing aan (flushNow).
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

    /** Langer dan Android onthoudt dat de naam van de server niet te vinden was (2 s, AddressCache). */
    private static final long NAME_MS = 2_500;
    /** Zo lang houdt job 4 het netwerk hooguit open voor wat er na een tik nog loopt. */
    private static final long HOLD_MS = 60_000;
    /** In de extras van job 4: meteen, ook wat nog even zou wachten. */
    private static final String NOW = "now";

    /** Loopt job 4 in dit proces? En moet hij daarna meteen nog eens? Allebei alleen binnen synchronized (SyncJob.class). */
    private static boolean flushing;
    private static boolean again;
    /** Zoveel keer loopt refreshOpen nu. */
    private static int refreshing;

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
     * De wachtrij versturen zodra er netwerk is, op zijn vroegst na delayMs. Vervangt een eerder geplande keer, behalve
     * een die meteen gaat (flushNow). Loopt job 4 nu, dan niets: opnieuw plannen zou hem stoppen, en hij plant zichzelf
     * als hij klaar is (flushed).
     */
    static synchronized void flushLater(Context c, long delayMs) {
        if (flushing || soon(c)) return;
        plan(c, flush(c).setMinimumLatency(Math.max(0, delayMs)));
    }

    /**
     * De wachtrij meteen versturen, zodra er netwerk is. Expedited en met een netwerkvoorwaarde: met de batterijbesparing
     * aan sluit Android het netwerk voor een app op de achtergrond, en sinds Android 15 opent alleen zo'n job het, voor de
     * hele app en zolang hij loopt. Weigert Android (de tijd voor zulke jobs is op), dan een gewone job: die wacht met de
     * besparing aan tot ze uit gaat, of tot de volgende tik.
     */
    static synchronized void flushNow(Context c) {
        if (flushing) {
            again = true;
            return;
        }
        if (soon(c)) return;
        PersistableBundle now = new PersistableBundle();
        now.putBoolean(NOW, true);
        if (!plan(c, flush(c).setExtras(now).setExpedited(true))) plan(c, flush(c).setExtras(now));
    }

    /**
     * Met de batterijbesparing aan: job 4 nu al, naast het werk dat om het netwerk vraagt. Sluit Android het netwerk
     * tijdens het verbinden, dan merkt de app dat pas na 10 s; gaat het intussen open, dan komt de verbinding alsnog.
     */
    static void openNetwork(Context c) {
        if (c.getSystemService(PowerManager.class).isPowerSaveMode()) flushNow(c);
    }

    /** Heeft de telefoon verbinding, maar sluit de batterijbesparing die af voor de app op de achtergrond? */
    static boolean networkClosed(Context c) {
        try {
            if (!c.getSystemService(PowerManager.class).isPowerSaveMode()) return false;
            ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
            if (cm.getActiveNetwork() != null) return false; // null als Android hem voor deze app afsluit
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities can = cm.getNetworkCapabilities(n);
                if (can != null && can.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return true;
            }
        } catch (RuntimeException e) {
            Log.w("Tick", "Netwerk nakijken mislukt", e);
        }
        return false;
    }

    /**
     * Verversen omdat de gebruiker erom vroeg. Met de batterijbesparing aan houdt job 4 het netwerk open tot dit klaar is,
     * en geen verbinding telt pas na een tweede poging (NAME_MS).
     */
    static void refreshOpen(Context c) {
        boolean saver = c.getSystemService(PowerManager.class).isPowerSaveMode();
        if (saver) {
            synchronized (SyncJob.class) {
                refreshing++;
            }
        }
        try {
            if (saver) flushNow(c);
            Sync.refresh(c, true, true);
            if (saver && Prefs.syncOffline(c)) {
                Thread.sleep(NAME_MS);
                Sync.refresh(c, true, true);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            if (saver) {
                synchronized (SyncJob.class) {
                    refreshing--;
                    SyncJob.class.notifyAll();
                }
            }
        }
    }

    /** Wacht hooguit most ms tot refreshOpen klaar is. false: het liep niet. */
    private static synchronized boolean awaitRefresh(long most) {
        if (refreshing == 0) return false;
        long end = SystemClock.elapsedRealtime() + most;
        try {
            for (long left = most; refreshing > 0 && left > 0; left = end - SystemClock.elapsedRealtime()) SyncJob.class.wait(left);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return true;
    }

    /** Staat job 4 al klaar om meteen te gaan? */
    private static boolean soon(Context c) {
        JobInfo there = c.getSystemService(JobScheduler.class).getPendingJob(FLUSH);
        return there != null && there.isExpedited();
    }

    private static JobInfo.Builder flush(Context c) {
        return new JobInfo.Builder(FLUSH, new ComponentName(c, SyncJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true);
    }

    private static boolean plan(Context c, JobInfo.Builder job) {
        try {
            return c.getSystemService(JobScheduler.class).schedule(job.build()) == JobScheduler.RESULT_SUCCESS;
        } catch (RuntimeException e) {
            Log.w("Tick", "Wachtrij-job plannen mislukt", e); // de 5-minutenverversing probeert het ook
            return false;
        }
    }

    /** Job 4 zelf: versturen, en verversen. */
    private static void flush(Context app, boolean now) {
        Log.i("Tick", "SyncJob 4: wachtrij versturen");
        if (Prefs.token(app).isEmpty()) return;
        if (now && !Sync.flush(app, true)) {
            // De ronde na de tik vond de server niet, en Android geeft dat antwoord nog even zonder te kijken.
            try {
                Thread.sleep(NAME_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            Sync.flush(app, true);
        }
        // Loopt er na een tik nog iets, dan ververst dat straks zelf (AfterTap); tot dan houdt deze job het netwerk open.
        if (now && (AfterTap.await(HOLD_MS) | awaitRefresh(HOLD_MS))) return;
        Sync.refresh(app, false, false);
    }

    /** Job 4 is klaar: plannen wat er nog ligt. */
    private static void flushed(Context app) {
        boolean more;
        synchronized (SyncJob.class) { // hierbinnen niets uit Prefs: een tik heeft dat slot al als hij hier komt
            if (!flushing) return; // Android stopte hem en plant hem zelf opnieuw
            flushing = false;
            more = again;
            again = false;
            // De job die net klaar is, kan er voor Android nog staan (soon).
            app.getSystemService(JobScheduler.class).cancel(FLUSH);
        }
        if (more && Prefs.outbox(app).length() > 0) flushNow(app);
        else Sync.scheduleFlush(app);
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
    static synchronized void cancelFlush(Context c) {
        // Loopt hij, dan is hij zo klaar en ruimt hij zichzelf op. Staat hij klaar om meteen te gaan, dan houdt hij straks het
        // netwerk open voor wat er nu nog loopt; hem weghalen zou het weer sluiten.
        if (flushing || soon(c)) return;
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
            synchronized (SyncJob.class) {
                flushing = true;
            }
            new Thread(() -> {
                try {
                    flush(app, params.getExtras().getBoolean(NOW));
                } finally {
                    jobFinished(params, false);
                    // Pas na jobFinished: een nieuwe job met hetzelfde id zou deze anders stoppen.
                    flushed(app);
                }
            }).start();
            return true;
        }
        new Thread(() -> {
            Log.i("Tick", "SyncJob " + params.getJobId() + ": verversen");
            if (!Prefs.token(app).isEmpty()) {
                if (params.getJobId() == MANUAL) refreshOpen(app);
                else Sync.refresh(app, false, true);
            }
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
        if (params.getJobId() == FLUSH) {
            synchronized (SyncJob.class) {
                flushing = false;
            }
        }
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
