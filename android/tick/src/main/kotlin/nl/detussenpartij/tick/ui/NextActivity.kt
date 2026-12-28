package nl.detussenpartij.tick.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import nl.detussenpartij.tick.core.design.AppLocale
import nl.detussenpartij.tick.core.design.ThemeMode
import nl.detussenpartij.tick.core.perf.StartTimer
import nl.detussenpartij.tick.feature.account.BuildAddress

/**
 * The app's one activity: a window for the Compose [AppRoot]. ("Next" only while the app lives next to the current
 * one; the activity names of the current app are kept free for the switch-over.)
 *
 * It must come up at once: no splash work and nothing that waits for the disk or the network before the first frame.
 * The first screen says when its list is drawn (`ReportDrawn` in the screen); that reaches the system as
 * `reportFullyDrawn()` and the [StartTimer] for the About block in Settings.
 */
class NextActivity : ComponentActivity() {
    private val big by lazy { BigState(applicationContext) }

    /** Before Android 13 the screen gets the language of the app here; from 13 on the phone gives it. */
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLocale.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(big.restore(savedInstanceState))
        measureStart()
        holdFirstFrame(application as TickApp)
        // A tap on the widget, an app shortcut or a notification names a screen or a task (OpenRequests); a rotation
        // does not ask again.
        if (savedInstanceState == null) OpenRequests.accept(intent)
        val app = application as TickApp
        setContent {
            val look by app.look.look.collectAsState()
            val mode = look.mode
            // Before Android 13: another language was chosen, so the screen is made again in it (the open screens
            // and what was typed are kept, as with a rotation).
            LaunchedEffect(look.language) { if (!AppLocale.fits(this@NextActivity)) recreate() }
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
            AppRoot(app.features, app.data.repository, app.actions, app.look, fixedBase = BuildAddress.fixed, lists = app.listActions, crashes = app.crashes)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        big.save(outState)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) big.end()
    }

    /** A tap on the widget, an app shortcut or a notification while the app was open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        OpenRequests.accept(intent)
    }

    /**
     * No frame is drawn before the look the user chose is known: the app never shows itself in the standard colours
     * or the phone's language first. The same goes for the features that are on (AppRoot draws nothing before that).
     * Both are read on a background thread from the moment the process starts, so as a rule they are there before this
     * screen is; this waits at most [HOLD_MS].
     */
    private fun holdFirstFrame(app: TickApp) {
        val content = findViewById<View>(android.R.id.content)
        val since = SystemClock.elapsedRealtime()
        content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            private var again = false
            override fun onPreDraw(): Boolean {
                if (!(app.look.loaded.value && app.features.loaded.value) && SystemClock.elapsedRealtime() - since < HOLD_MS) return false
                // Before Android 13: this screen was made before the language was known, and it is another one.
                if (!AppLocale.fits(this@NextActivity)) {
                    if (!again) recreate()
                    again = true
                    return false
                }
                content.viewTreeObserver.removeOnPreDrawListener(this)
                // This is the first frame. Not every screen says when it is drawn, and Android can bring the app back
                // on any of them (Settings, the Calendar): then the background work starts a moment later by itself.
                content.postDelayed(::startWork, WORK_MS)
                return true
            }
        })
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
            startWork()
        }
    }

    /** The first screen is up: now the features may start their background work. Only the first call does something. */
    private fun startWork() = (application as TickApp).features.startBackground()

    private companion object {
        /** The longest the first frame waits for the stored look, in ms. */
        const val HOLD_MS = 400L

        /**
         * How long after the first frame the background work starts when no screen said it is drawn, in ms: long enough
         * to leave the start of the app alone while a list is still being read.
         */
        const val WORK_MS = 1_500L
    }
}
