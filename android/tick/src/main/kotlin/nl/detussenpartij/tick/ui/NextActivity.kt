package nl.detussenpartij.tick.ui

import android.os.Bundle
import android.os.SystemClock
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.perf.StartTimer

/**
 * The app's one activity: a window for the Compose [Shell]. ("Next" only while the app lives next to the current
 * one; the activity names of the current app are kept free for the switch-over.)
 *
 * It must come up at once: no splash work and nothing that waits for the disk or the network before the first frame.
 * The first screen says when its list is drawn (`ReportDrawn` in the screen); that reaches the system as
 * `reportFullyDrawn()` and the [StartTimer] for the About screen.
 */
class NextActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        measureStart()
        val features = (application as TickApp).features
        setContent {
            TickTheme {
                Shell(features)
            }
        }
    }

    private fun measureStart() {
        val decor = window.decorView
        decor.viewTreeObserver.addOnDrawListener(object : ViewTreeObserver.OnDrawListener {
            private var seen = false
            override fun onDraw() {
                if (seen) return
                seen = true
                StartTimer.firstFrameDrawn(SystemClock.elapsedRealtime())
                // A draw listener may not be removed while it is being called.
                decor.post { decor.viewTreeObserver.removeOnDrawListener(this) }
            }
        })
        fullyDrawnReporter.addOnReportDrawnListener {
            StartTimer.fullyDrawn(SystemClock.elapsedRealtime())
            // The first screen is up: now the features may start their background work.
            (application as TickApp).features.startBackground()
        }
    }
}
