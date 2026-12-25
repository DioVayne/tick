package nl.detussenpartij.tick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Q-99: de knop Verversen in de widget houdt de hoofdthread niet vast. */
public class ManualRefreshTest {
    private static void slaap(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    @Test
    public void trageServerHoudtDeAanroeperNietTegen() throws Exception {
        CountDownLatch finished = new CountDownLatch(1);
        AtomicReference<Boolean> inTime = new AtomicReference<>();
        long start = System.nanoTime();
        TaskWidgetProvider.awaitOffMain(() -> slaap(5000), 600, inTime::set, finished::countDown);
        long ms = (System.nanoTime() - start) / 1_000_000;
        assertTrue("aanroeper wachtte " + ms + " ms", ms < 400);
        // Binnen de grens klaar, ook al loopt het verversen nog.
        assertTrue(finished.await(3, TimeUnit.SECONDS));
        assertFalse(inTime.get());
    }

    @Test
    public void snelleServerMeldtDatHetKlaarIs() throws Exception {
        CountDownLatch finished = new CountDownLatch(1);
        AtomicReference<Boolean> inTime = new AtomicReference<>();
        TaskWidgetProvider.awaitOffMain(() -> {}, 3000, inTime::set, finished::countDown);
        assertTrue(finished.await(2, TimeUnit.SECONDS));
        assertEquals(true, inTime.get());
    }

    @Test
    public void eenFoutLaatDeBroadcastNietOpen() throws Exception {
        CountDownLatch finished = new CountDownLatch(1);
        TaskWidgetProvider.awaitOffMain(() -> {}, 1000, ok -> { throw new IllegalStateException("toast"); }, finished::countDown);
        assertTrue(finished.await(2, TimeUnit.SECONDS));
    }
}
