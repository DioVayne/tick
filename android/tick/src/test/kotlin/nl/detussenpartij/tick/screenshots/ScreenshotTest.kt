package nl.detussenpartij.tick.screenshots

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.design.TickPalettes
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.tasklist.LocalRowPeek
import nl.detussenpartij.tick.core.tasklist.LocalWorkDispatcher
import nl.detussenpartij.tick.core.tasklist.RowPeek
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.core.account.LoginOffers
import nl.detussenpartij.tick.feature.account.LoginDraft
import nl.detussenpartij.tick.feature.account.LoginPreview
import nl.detussenpartij.tick.feature.account.LoginScreen
import nl.detussenpartij.tick.feature.account.LoginStep
import nl.detussenpartij.tick.feature.account.Message
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.TickLocals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/**
 * Draws the app's screens to PNG files, so the look can be reviewed without a phone: the real shell and feature
 * screens on the real data layer, filled from a made-up Tick ([SampleTick]). Not an assertion on pixels: the files are
 * for people to look at.
 *
 * Run with `./gradlew :tick:testDebugUnitTest -Pscreenshots`; the files land in `<build folder>/tick/screenshots`,
 * named `<screen>-<language>-<light|dark>[-font150].png`. A new screen gets a test here that calls [shot].
 *
 * With `-PlargeText` as well every screen is drawn with the largest text instead, and what does not fit is listed
 * ([LargeText]).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class ScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))

    private val today = Screen.Destination(Dest.TODAY)
    private fun tasks(view: TaskView = TaskView.All) = Screen.Destination(Dest.TASKS, view.arg)
    private val settings = Screen.Destination(Dest.SETTINGS)
    private fun add(view: TaskView) = Screen.Destination(Dest.ADD, view.arg)

    // ---------- logging in ----------

    @Test fun `login, the address of the Tick`() {
        for ((lang, night) in listOf("nl" to false, "en" to true)) {
            shot("login-address", lang, night, SampleTick(loggedIn = false)) { LoginScreen(fixedBase = "") }
        }
        shot("login-address-error", "en", false, SampleTick(loggedIn = false)) {
            LoginScreen("", LoginPreview(LoginStep.Address, address = "example.com", error = Message(R.string.nat_address_not_tick, listOf("example.com"))))
        }
    }

    /** The Google Play app: it starts on its own Tick, and leads to any other. */
    @Test fun `login, a build that starts on an address`() {
        val start = "https://app.ticktodo.nl"
        val all = LoginOffers(known = true, signup = true, forgot = true, demo = true)
        for (lang in listOf("en", "nl")) for (night in listOf(false, true)) {
            shot("login-start", lang, night, SampleTick(loggedIn = false, lastBase = start)) { LoginScreen("", LoginPreview(LoginStep.Password, offers = all), startBase = start) }
            shot("login-start-other", lang, night, SampleTick(loggedIn = false, lastBase = start)) { LoginScreen("", LoginPreview(LoginStep.Address, address = "tick.example.com"), startBase = start) }
        }
    }

    @Test fun `login, a wrong password`() {
        for ((lang, night) in listOf("nl" to false, "en" to false, "en" to true)) wrongPassword(lang, night)
    }

    private fun wrongPassword(lang: String, night: Boolean, fontScale: Float = 1f) {
        LoginDraft.secret = "not-the-password"
        try {
            shot("login-password-error", lang, night, SampleTick(loggedIn = false), fontScale) {
                LoginScreen(SampleTick.BASE, LoginPreview(LoginStep.Password, email = "sam@example.com", error = Message(R.string.err_login_failed)))
            }
        } finally {
            LoginDraft.secret = ""
        }
    }

    /** A public Tick: forgot password and making an account open in the app, the demo in the browser (and says so). */
    @Test fun `login, what the Tick offers someone without an account`() {
        val all = LoginOffers(known = true, signup = true, forgot = true, demo = true)
        for (lang in listOf("en", "nl")) for (night in listOf(false, true)) {
            shot("login-offers", lang, night, SampleTick(loggedIn = false)) { LoginScreen(SampleTick.BASE, LoginPreview(LoginStep.Password, email = "sam@example.com", offers = all)) }
        }
        shot("login-offers", "nl", false, SampleTick(loggedIn = false), fontScale = 1.5f) { LoginScreen(SampleTick.BASE, LoginPreview(LoginStep.Password, email = "sam@example.com", offers = all)) }
        // A Tick of your own offers none of it.
        shot("login-offers-none", "nl", false, SampleTick(loggedIn = false)) { LoginScreen(SampleTick.BASE, LoginPreview(LoginStep.Password, email = "sam@example.com", offers = LoginOffers(known = true))) }
        // The administrator has no email address yet.
        val empty = LoginOffers(known = true, emptyEmail = true)
        for ((lang, night) in listOf("nl" to false, "en" to true)) shot("login-empty-email", lang, night, SampleTick(loggedIn = false)) { LoginScreen(SampleTick.BASE, LoginPreview(LoginStep.Password, offers = empty)) }
        shot("login-empty-email", "nl", false, SampleTick(loggedIn = false), fontScale = 1.5f) { LoginScreen(SampleTick.BASE, LoginPreview(LoginStep.Password, offers = empty)) }
    }

    @Test fun `login, back from asking a new password`() {
        val offers = LoginOffers(known = true, signup = true, forgot = true)
        for ((lang, night) in listOf("nl" to false, "en" to true)) {
            shot("login-forgot-note", lang, night, SampleTick(loggedIn = false)) {
                LoginScreen(SampleTick.BASE, LoginPreview(LoginStep.Password, email = "sam@example.com", offers = offers, note = Message(R.string.nat_forgot_note)))
            }
        }
        shot("login-signup-note", "nl", false, SampleTick(loggedIn = false), fontScale = 1.5f) {
            LoginScreen(SampleTick.BASE, LoginPreview(LoginStep.Password, email = "sam@example.com", offers = offers, note = Message(R.string.nat_signup_login)))
        }
    }

    // ---------- the task screens ----------

    @Test fun `Today`() = everyLook { lang, night -> shell("today", lang, night, today) }

    @Test fun `all tasks, with subtasks, a pinned, an overdue and a repeating task`() = everyLook { lang, night -> shell("tasks", lang, night, tasks()) }

    @Test fun `one list, opened from Today`() {
        shell("list", "nl", false, today, tasks(TaskView.OneList("Thuis")))
        shell("list", "en", true, today, tasks(TaskView.OneList("Home")))
    }

    @Test fun `Completed`() {
        shell("completed", "nl", false, tasks(TaskView.Done))
        shell("completed", "en", true, tasks(TaskView.Done))
    }

    @Test fun `the drawer`() {
        shell("drawer", "nl", false, today, drawer = DrawerValue.Open)
        shell("drawer", "en", true, tasks(), drawer = DrawerValue.Open)
    }

    @Test fun `the sheet for a new task`() {
        shell("add-today", "nl", false, today, add(TaskView.Today))
        shell("add-today", "en", true, today, add(TaskView.Today))
        shell("add-list", "en", false, tasks(TaskView.OneList("Home")), add(TaskView.OneList("Home")))
    }

    @Test fun `just ticked, with Undo`() {
        // A plain task and one with subtasks in the tray, a subtask and a repeating task ticked in place.
        val ticked: (SampleTick) -> Unit = { tick -> listOf("parcel", "shopping", "room", "plants").forEach { tick.tick(it) } }
        shell("undo", "nl", false, tasks(), then = ticked)
        shell("undo", "en", true, tasks(), then = ticked)
        shell("undo-today", "en", false, today) { tick -> listOf("call", "vitamins").forEach { tick.tick(it) } }
    }

    @Test fun `no tasks`() {
        shell("empty-today", "nl", false, today, sample = { SampleTick(it, empty = true) })
        shell("empty-tasks", "en", true, tasks(), sample = { SampleTick(it, empty = true) })
        shell("empty-completed", "en", false, tasks(TaskView.Done), sample = { SampleTick(it, empty = true) })
    }

    @Test fun `without a connection, with a change waiting`() {
        shell("offline", "en", false, today, sample = { lang -> SampleTick(lang).also { it.server.offline = true } }) { it.tick("call") }
    }

    // ---------- Settings ----------

    @Test fun `Settings`() = everyLook { lang, night -> shell("settings", lang, night, today, settings) }

    @Test fun `Settings with a change the server did not take`() {
        shell("settings-refused", "en", false, today, settings, sample = { lang -> SampleTick(lang).also { it.server.refuse = true; it.tick("parcel") } })
        shell("refused-mark", "nl", false, tasks(), sample = { lang -> SampleTick(lang).also { it.server.refuse = true; it.tick("parcel") } })
    }

    // ---------- large text ----------

    @Test fun `large text, one and a half times`() {
        shell("today", "nl", false, today, fontScale = 1.5f)
        shell("tasks", "en", false, tasks(), fontScale = 1.5f)
        shell("add-today", "en", false, today, add(TaskView.Today), fontScale = 1.5f)
        shell("settings", "nl", true, today, settings, fontScale = 1.5f)
        wrongPassword("nl", false, fontScale = 1.5f)
    }

    // ---------- how a screenshot is made ----------

    internal fun everyLook(draw: (lang: String, night: Boolean) -> Unit) {
        for (lang in listOf("en", "nl")) for (night in listOf(false, true)) draw(lang, night)
    }

    /**
     * The shell on the screens of [stack] (the last one on top), on a sample Tick in the language of the screenshot.
     *
     * @param width the width of the window in dp: from 600 the app has its wide layout.
     * @param height its height: more than a phone has, to see a long list in one picture.
     * @param peek rows drawn as in the middle of a swipe or a drag.
     * @param over drawn over the shell: a screen in a state that only a tap reaches (a question of a menu).
     */
    internal fun shell(
        name: String,
        lang: String,
        night: Boolean,
        vararg stack: Screen.Destination,
        drawer: DrawerValue = DrawerValue.Closed,
        fontScale: Float = 1f,
        width: Int = 411,
        height: Int = 891,
        sample: (lang: String) -> SampleTick = { SampleTick(it) },
        peek: RowPeek? = null,
        over: (@Composable () -> Unit)? = null,
        then: (SampleTick) -> Unit = {},
    ) {
        val tick = sample(lang)
        shot(name, lang, night, tick, fontScale, width, height, then = { then(tick) }) {
            val backStack = remember { BackStack(stack.first()).also { s -> stack.drop(1).forEach { s.push(it) } } }
            CompositionLocalProvider(LocalRowPeek provides peek) {
                Shell(tick.features, backStack, remember { DrawerState(drawer) })
            }
            over?.invoke()
        }
    }

    /**
     * [content] in a phone-sized window (411 × 891 dp unless said otherwise), in the Tick theme and with what the shell provides around
     * it, drawn once everything that arrives a moment later has arrived (the flows of the data layer), and after [then].
     * Nothing moves: sheets and marks stand in their final place, and the clock stands still at [NOW].
     *
     * The screen is composed by a recomposer of this test, on this thread, with frames the test sends itself. Compose's
     * own (one loop for the whole process, on the main thread's queue) stops after the first test in Robolectric,
     * which empties that queue between tests; Compose's test rule does the same, and is not a dependency here.
     */
    internal fun shot(
        name: String,
        lang: String,
        night: Boolean,
        tick: SampleTick,
        fontScale: Float = 1f,
        width: Int = 411,
        height: Int = 891,
        then: () -> Unit = {},
        content: @Composable () -> Unit,
    ) {
        // The whole set once more with the largest text (`-PlargeText`): see [LargeText].
        val large = LargeText.on
        val dir = LargeText.dir(dir)
        val fontScale = LargeText.fontScale(fontScale)
        if (large) tick.look.change { it.copy(textSize = LargeText.size) }
        RuntimeEnvironment.setQualifiers("+$lang-w${width}dp-h${height}dp-${if (night) "night" else "notnight"}-420dpi")
        RuntimeEnvironment.setFontScale(fontScale)
        seeNews(tick)
        val frames = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + frames)
        val recomposer = Recomposer(scope.coroutineContext)
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        var frame = 0L
        // Lets the screen come to rest: changed state, a frame, and what the main thread still has to do.
        fun settle() = repeat(15) {
            Snapshot.sendApplyNotifications()
            frame += 16_000_000
            frames.sendFrame(frame)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            Thread.sleep(2)
        }
        try {
            val activity = controller.get()
            activity.setContent(recomposer) {
                // The look of the sample Tick, as the app's own root applies it: a test sets a colour theme or a text size there.
                val look by tick.look.look.collectAsState()
                TickTheme(look.mode, TickPalettes.byId(look.palette), look.textSize, look.density) {
                    CompositionLocalProvider(LocalMotion provides false, LocalClock provides { NOW }, LocalWorkDispatcher provides Dispatchers.Unconfined) {
                        TickLocals(tick.features, tick.repo, tick.actions, tick.look, tick.listActions) {
                            Box(Modifier.fillMaxSize().background(TickTheme.colors.bg)) { content() }
                        }
                    }
                }
            }
            settle()
            then()
            settle()
            val font = if (fontScale == 1f || large) "" else "-font${(fontScale * 100).toInt()}"
            val file = "$name-$lang-${if (night) "dark" else "light"}$font.png"
            activity.window.decorView.captureRoboImage(File(dir, file))
            if (large) LargeText.report(File(dir, LargeText.REPORT), file, activity.window.decorView)
        } finally {
            controller.pause().stop().destroy()
            recomposer.cancel()
            scope.cancel()
            RuntimeEnvironment.setFontScale(1f)
        }
    }
}
