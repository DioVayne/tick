package nl.detussenpartij.tick.core.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class StartTimerTest {
    @Before fun reset() = StartTimer.reset()

    @Test fun `nothing measured, nothing shown`() {
        assertNull(StartTimer.toFirstFrameMs)
        StartTimer.firstFrameDrawn(1_300)
        assertNull("without the process start there is nothing to count from", StartTimer.toFirstFrameMs)
    }

    @Test fun `process start to first frame to fully drawn`() {
        StartTimer.processStarted(1_000)
        assertNull(StartTimer.toFirstFrameMs)
        StartTimer.firstFrameDrawn(1_180)
        StartTimer.fullyDrawn(1_240)
        assertEquals(180L, StartTimer.toFirstFrameMs)
        assertEquals(240L, StartTimer.toFullyDrawnMs)
    }

    @Test fun `only the first start of the process counts`() {
        StartTimer.processStarted(1_000)
        StartTimer.firstFrameDrawn(1_180)
        StartTimer.fullyDrawn(1_240)
        // The activity is opened again later in the same process.
        StartTimer.processStarted(1_000)
        StartTimer.firstFrameDrawn(90_000)
        StartTimer.fullyDrawn(90_100)
        assertEquals(180L, StartTimer.toFirstFrameMs)
        assertEquals(240L, StartTimer.toFullyDrawnMs)
    }
}
