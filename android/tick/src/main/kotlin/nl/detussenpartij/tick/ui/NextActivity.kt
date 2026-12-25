package nl.detussenpartij.tick.ui

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.core.design.ThemeMode
import nl.detussenpartij.tick.core.perf.StartTimer

/**
 * The app's one activity: a window for the Compose [AppRoot]. ("Next" only while the app lives next to the current
 * one; the activity names of the current app are kept free for the switch-over.)
 *
 * It must come up at once: no splash work and nothing that waits for the disk or the network before the first frame.
 * The first screen says when its list is drawn (`ReportDrawn` in the screen); that reaches the system as
 * `reportFullyDrawn()` and the [StartTimer] for the About block in Settings.
 */
class NextActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        measureStart()
        // A tap on the widget, an app shortcut or a notification names a screen or a task (OpenRequests); a rotation
        // does not ask again.
        if (savedInstanceState == null) OpenRequests.accept(intent)
        val app = application as TickApp
        setContent {
            val mode by app.look.mode.collectAsState()
            val dark = when (mode) {
                ThemeMode.Auto -> isSystemInDarkTheme()
                ThemeMode.Light -> false
                ThemeMode.Dark -> true
            }
            // The clock and the battery in the status bar must be readable on the theme the user chose, which is not
            // always the phone's.
            LaunchedEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            AppRoot(app.features, app.data.repository, app.actions, app.look, fixedBase = BuildConfig.TICK_BASE, lists = app.listActions)
        }
    }

    /** A tap on the widget, an app shortcut or a notification while the app was open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        OpenRequests.accept(intent)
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
