package nl.detussenpartij.tick;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Wat er na afvinken of ongedaan maken nog moet gebeuren: versturen, de rij weghalen als het venster voorbij is, en
 * verversen. De tik zelf is dan al verwerkt en bewaard (ActionReceiver.tick en undo).
 *
 * Android geeft een app zijn broadcasts een voor een. Tot 1.15.25 hield de broadcast van een tik de app wakker tot het
 * venster voorbij was, en zo lang wachtte de volgende tik, ook die op Ongedaan maken. Nu houdt een job de app wakker
 * (SyncJob.AFTER_TAP): een voor alles wat er loopt, tot het laatste klaar is. Stopt de app onderweg, dan
 * maakt een tweede job het af, tien seconden na de tik (SyncJob.AFTER_TAP_AGAIN).
 */
final class AfterTap {
    /** Zo lang houdt een melding zijn broadcast hooguit open tot de job er is: na tien seconden grijpt Android in. */
    static final long CARRY_LIMIT_MS = 9_000;
    /** Een aangevraagde job die er na zo lang nog niet is, vragen we bij de volgende tik opnieuw aan. */
    private static final long ASK_AGAIN_MS = 10_000;
    /** Net na het venster, anders staat de rij er bij het tekenen nog. */
    private static final long MARGIN_MS = 100;

    /** Hoeveel tikken nog niet klaar zijn; met de velden hieronder alleen binnen synchronized (AfterTap.class). */
    private static int going;
    /** Moment waarop de job is aangevraagd (sinds het opstarten van de telefoon), of 0 als hij niet onderweg is. */
    private static long asked;
    private static JobService job;
    private static JobParameters params;
    /** Is hier in dit proces al iets gedaan? Zo niet, dan maakt de job af wat een gestopt proces liet liggen. */
    private static boolean used;
    /** Broadcasts die open blijven tot de job er is. */
    private static final List<Runnable> waiting = new ArrayList<>();

    /** Na afvinken op moment tapped (ms). carried (mag null zijn): de job houdt de app wakker, dus de broadcast mag eindigen. */
    static void tick(Context app, long tapped, Runnable carried) {
        follow(app, carried, () -> {
            WidgetDraw.afterHold(app, tapped);
            clear(app, tapped);
        });
    }

    /** Na ongedaan maken op moment tapped (ms). */
    static void undo(Context app, long tapped) {
        follow(app, null, () -> WidgetDraw.afterHold(app, tapped));
    }

    /** Versturen en tekenen naast elkaar: een trage server houdt een rij niet langer in beeld. Keert meteen terug. */
    private static void follow(Context app, Runnable carried, Runnable draw) {
        begin(app, carried);
        SyncJob.openNetwork(app);
        final Thread drawing = new Thread(() -> safely(draw));
        drawing.start();
        new Thread(() -> {
            try {
                safely(() -> send(app, Outbox.Push.ALL));
                drawing.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                end(app);
            }
        }).start();
    }

    /** Verstuurt de wachtrij. Geen verbinding: dan meteen job 4, want die krijgt een netwerk dat de app zelf niet heeft. */
    private static void send(Context app, Outbox.Push push) {
        if (!Sync.flush(app, push)) SyncJob.flushNow(app);
    }

    /** Wacht hooguit most ms tot alles na de tikken klaar is, ook het verversen. false: er liep niets. */
    static synchronized boolean await(long most) {
        if (going == 0) return false;
        long end = System.nanoTime() / 1_000_000 + most;
        try {
            for (long left = most; going > 0 && left > 0; left = end - System.nanoTime() / 1_000_000) AfterTap.class.wait(left);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return true;
    }

    /** Wacht tot het venster van een tik op moment tapped voorbij is en tekent de widget zonder die rij. */
    private static void clear(Context app, long tapped) {
        long most = UndoPlan.UNDO_WINDOW_MS + MARGIN_MS;
        long wait = tapped + most - System.currentTimeMillis();
        try {
            if (wait > 0) Thread.sleep(Math.min(wait, most)); // een teruggezette klok laat dit niet langer duren
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        TaskWidgetProvider.updateAll(app);
    }

    private static void begin(Context app, Runnable carried) {
        boolean here;
        synchronized (AfterTap.class) {
            going++;
            used = true;
            here = job != null;
            if (!here) {
                if (carried != null) waiting.add(carried);
                long now = SystemClock.elapsedRealtime();
                if (asked == 0 || now - asked > ASK_AGAIN_MS) asked = SyncJob.afterTap(app) ? now : 0;
            }
            // Vooruit schuiven bij elke tik; niet als hij zelf nu loopt, want opnieuw plannen stopt hem.
            if (!here || params.getJobId() != SyncJob.AFTER_TAP_AGAIN) SyncJob.afterTapAgain(app);
        }
        if (carried == null) return;
        if (here) carried.run();
        else new Handler(Looper.getMainLooper()).postDelayed(() -> release(carried), CARRY_LIMIT_MS);
    }

    /** Laat een broadcast eindigen, als dat nog niet gebeurd is. */
    private static void release(Runnable carried) {
        synchronized (AfterTap.class) {
            if (!waiting.remove(carried)) return;
        }
        carried.run();
    }

    /**
     * Een tik is klaar. De laatste ververst: dan komt de lijst van de server een keer, na alle vensters. Kwam er tijdens
     * dat verversen een tik bij, dan is die lijst niet bewaard (Sync.saveServerList) en ververst hij nog eens.
     */
    private static void end(Context app) {
        while (true) {
            synchronized (AfterTap.class) {
                if (going > 1) {
                    going--;
                    return;
                }
            }
            long seen = Sync.taps();
            safely(() -> Sync.refresh(app));
            List<Runnable> free;
            synchronized (AfterTap.class) {
                if (going == 1 && Sync.taps() != seen) continue;
                if (--going > 0) return;
                AfterTap.class.notifyAll(); // await
                // Loopt hij zelf, dan is hij hieronder klaar.
                if (job == null || params.getJobId() != SyncJob.AFTER_TAP_AGAIN) SyncJob.cancelAfterTapAgain(app);
                free = new ArrayList<>(waiting);
                waiting.clear();
                if (job != null) job.jobFinished(params, false);
                job = null;
                params = null;
            }
            for (Runnable r : free) r.run();
            return;
        }
    }

    /** Een van de twee jobs is er. false: hij is niet nodig, want er loopt niets of de andere is er al. */
    static boolean started(JobService service, JobParameters with) {
        final Context app = service.getApplicationContext();
        List<Runnable> free;
        synchronized (AfterTap.class) {
            if (job != null) return false;
            asked = 0;
            boolean resume = !used;
            used = true;
            if (going == 0 && !resume) return false;
            job = service;
            params = with;
            free = new ArrayList<>(waiting);
            waiting.clear();
            if (resume) {
                going++;
                new Thread(() -> {
                    Log.i("Tick", "Afmaken na een gestopte app");
                    safely(() -> send(app, Outbox.Push.OFFLINE));
                    safely(() -> clear(app, latest(Prefs.pending(app))));
                    end(app);
                }).start();
            }
        }
        for (Runnable r : free) r.run();
        return true;
    }

    /** Android wil de job terug. Het werk loopt door zolang de app leeft; true: kom terug voor wat er dan nog ligt. */
    static synchronized boolean stopped(JobParameters which) {
        if (job == null || params.getJobId() != which.getJobId()) return false;
        job = null;
        params = null;
        return going > 0;
    }

    /** De laatste afvinktik (ms), of 0. */
    private static long latest(JSONObject pending) {
        long last = 0;
        for (Iterator<String> ids = pending.keys(); ids.hasNext(); ) last = Math.max(last, pending.optLong(ids.next()));
        return last;
    }

    /** Een fout hier mag de app nooit stoppen: de tik is al bewaard. */
    private static void safely(Runnable work) {
        try {
            work.run();
        } catch (Throwable t) {
            Log.w("Tick", "Bijwerken na een tik mislukt", t);
        }
    }

    /** Voor tests: als in een nieuw proces. */
    static synchronized void reset() {
        going = 0;
        asked = 0;
        job = null;
        params = null;
        used = false;
        waiting.clear();
    }

    private AfterTap() {}
}
