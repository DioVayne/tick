package nl.detussenpartij.tick;

import android.content.Context;
import android.os.Looper;
import android.util.Log;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Het tekenen van de widgets, op één eigen draad. De rijen gaan mee met de widget (TaskWidgetProvider.build), dus een
 * tekening is te veel werk voor de hoofdthread. Eén tekening tegelijk, en wie erom vraagt krijgt er een die daarna pas
 * begint: het laatste wat het startscherm krijgt, is wat de telefoon het laatst heeft. Na uitloggen is dat dus de melding
 * dat Tick niet gekoppeld is, ook als er net nog een tekening met de taken bezig was.
 */
final class WidgetDraw {
    /** Zo lang wacht een achtergronddraad op zijn tekening (een broadcast of job: daarna kan Android de app bevriezen). */
    private static final long WAIT_MS = 3000;
    /**
     * Android's eigen startscherm houdt na een tik in een widget nieuwe tekeningen een seconde vast (het verwacht dat er
     * een scherm opengaat) en toont de vastgehouden tekening soms pas bij de volgende.
     */
    private static final long HOLD_MS = 1100;

    /** Waar het tekenen gebeurt; een test zet er een eigen in. */
    static volatile Executor thread = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tick-widget-draw");
        t.setDaemon(true);
        return t;
    });

    private static final Object LOCK = new Object();
    private static CountDownLatch asked;

    private WidgetDraw() {}

    /** Vraagt om een tekening van alle widgets en keert meteen terug. Tien keer vragen tekent een of twee keer. */
    static CountDownLatch ask(Context context) {
        final Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        final CountDownLatch drawn;
        synchronized (LOCK) {
            if (asked != null) return asked;
            asked = drawn = new CountDownLatch(1);
        }
        thread.execute(() -> {
            // Een nieuwe vraag is vanaf hier een nieuwe tekening: deze kan al gelezen hebben wat nu verandert.
            synchronized (LOCK) {
                asked = null;
            }
            try {
                TaskWidgetProvider.drawAll(app);
            } catch (Throwable t) {
                Log.w("Tick", "Widgets tekenen mislukt", t);
            } finally {
                drawn.countDown();
            }
        });
        return drawn;
    }

    /** Als ask, en op een achtergronddraad wachten tot het klaar is. De hoofdthread wacht nooit. */
    static void now(Context context) {
        CountDownLatch drawn = ask(context);
        if (Looper.myLooper() == Looper.getMainLooper()) return;
        try {
            drawn.await(WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Na een tik in de widget op moment tapped (ms): nog eens tekenen zodra het startscherm niets meer vasthoudt. Blokkeert. */
    static void afterHold(Context context, long tapped) {
        try {
            long wait = tapped + HOLD_MS - System.currentTimeMillis();
            if (wait > 0) Thread.sleep(Math.min(wait, HOLD_MS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        now(context);
    }
}
