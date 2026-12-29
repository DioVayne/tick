package nl.detussenpartij.tick.ui

import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickPalettes
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.taskedit.ComposerDrafts
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.tasklist.LocalWorkDispatcher
import nl.detussenpartij.tick.screenshots.LargeText
import nl.detussenpartij.tick.screenshots.NOW
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.screenshots.seeNews
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.time.Duration
import kotlin.math.roundToInt

/**
 * The app on a screen of a test: the made-up Tick of [SampleTick] with the app's own locals around [content], a clock
 * that stands still at [NOW], nothing moving and every change on the calling thread. [act] taps and looks at the
 * screen by what its elements say, as a screen reader finds them.
 *
 * @param width the width of the window in dp, and [height] its height: from 600, or lying on its side, the app has its wide layout.
 * @param features the features of the app; a test can add one of its own.
 * @param drafts a task that was being made is there already; without it nobody was making one.
 * @param dialogs also look and tap in the windows over the screen (a dialog); without it only the screen itself.
 *
 * The screen is composed by a recomposer of this test, with frames the test sends itself (see ScreenshotTest).
 */
internal fun appStage(
    tick: SampleTick,
    lang: String = "en",
    night: Boolean = false,
    fontScale: Float = 1f,
    width: Int = 411,
    features: FeatureRegistry = tick.features,
    dialogs: Boolean = false,
    height: Int = 891,
    drafts: Boolean = false,
    content: @Composable () -> Unit,
    act: AppStage.() -> Unit,
) {
    RuntimeEnvironment.setQualifiers("+$lang-w${width}dp-h${height}dp-${if (night) "night" else "notnight"}-420dpi")
    // The screenshots once more with the largest text (`-PlargeText`, see LargeText).
    RuntimeEnvironment.setFontScale(LargeText.fontScale(fontScale))
    if (LargeText.on) tick.look.change { it.copy(textSize = LargeText.size) }
    seeNews(tick)
    Tell.note.value?.let(Tell::done)
    if (!drafts) ComposerDrafts.clear()
    OpenRequests.task.value?.let { OpenRequests.opened(it) }
    OpenRequests.request.value?.let { OpenRequests.done(it) }
    val frames = BroadcastFrameClock()
    val time = StageTime()
    val scope = CoroutineScope(SupervisorJob() + time + frames)
    // As in the app: an answer that comes from another thread goes on on the main thread.
    val edits = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val recomposer = Recomposer(scope.coroutineContext)
    scope.launch { recomposer.runRecomposeAndApplyChanges() }
    StageHost.recomposer = recomposer
    StageHost.content = {
        // The look of the sample Tick, as the app's own root applies it.
        val look by tick.look.look.collectAsState()
        TickTheme(look.mode, TickPalettes.byId(look.palette), look.textSize, look.density) {
            CompositionLocalProvider(
                LocalMotion provides false,
                LocalClock provides { NOW },
                LocalWorkDispatcher provides Dispatchers.Unconfined,
                LocalEditScope provides edits,
            ) {
                TickLocals(features, tick.repo, tick.actions, tick.look) {
                    Box(Modifier.fillMaxSize().background(TickTheme.colors.bg)) { content() }
                }
            }
        }
    }
    val controller = Robolectric.buildActivity(StageHost::class.java).setup()
    try {
        AppStage(controller, frames, dialogs, lang, time).apply {
            settle()
            act()
        }
    } finally {
        controller.pause().stop().destroy()
        recomposer.cancel()
        scope.cancel()
        edits.cancel()
        StageHost.content = {}
        RuntimeEnvironment.setFontScale(1f)
        ComposerDrafts.clear()
    }
}

/** What the last toast says when [text] is said (`Tell`): the whole of it, or the last piece when it is longer than a toast. */
internal fun lastToast(text: String): String = Tell.pieces(RuntimeEnvironment.getApplication(), text).last()

/** What the app said last: the block in the app itself, or a toast when no screen of it was in front. As [lastToast]: its last piece. */
internal fun saidLast(): String? = Tell.note.value?.let { lastToast(it.text) } ?: ShadowToast.getTextOfLatestToast()

/** As if nothing was said yet. */
internal fun nothingSaid() {
    ShadowToast.reset()
    Tell.note.value?.let(Tell::done)
}

/** The activity of a test. It draws the screen again when it is made again: the phone was turned ([AppStage.turn]). */
internal class StageHost : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent(recomposer) { content() }
    }

    companion object {
        lateinit var recomposer: Recomposer
        var content: @Composable () -> Unit = {}
    }
}

/** The screen of one test. */
internal class AppStage(
    private val controller: ActivityController<out ComponentActivity>,
    private val frames: BroadcastFrameClock,
    private val dialogs: Boolean = false,
    private val lang: String = "en",
    private val time: StageTime? = null,
) {
    val activity: ComponentActivity get() = controller.get()
    private var frame = 0L

    /**
     * Lets the screen come to rest: changed state, a frame, what the main thread still has to do, and the layout
     * (nothing draws here, and it is drawing that lays a changed screen out).
     */
    fun settle() = repeat(12) { oneFrame() }

    /** What [look] sees after each of the next [count] frames: for what may not move on the way. */
    fun <T> frames(count: Int = 40, look: () -> T): List<T> = List(count) {
        oneFrame()
        look()
    }

    private fun oneFrame() {
        Snapshot.sendApplyNotifications()
        frame += 16_000_000
        frames.sendFrame(frame)
        time?.frame()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        roots().forEach { it.measureAndLayoutForTest() }
        Thread.sleep(1)
    }

    /** Waits [ms] of real time (a title is saved when typing has rested that long), then lets the screen come to rest. */
    fun rest(ms: Long) {
        Thread.sleep(ms)
        time?.waited(ms)
        settle()
    }

    /**
     * The phone is turned: the window is [width] dp wide from now on (and [height] high, for a tablet), and the activity is made again with what it saved
     * of the old one, as Android does.
     */
    fun turn(width: Int, height: Int = if (width > 600) 411 else 891) {
        RuntimeEnvironment.setQualifiers("+$lang-w${width}dp-h${height}dp-${if (width > height) "land" else "port"}-420dpi")
        controller.recreate()
        settle()
    }

    /** The phone changes to the dark or the light look: as Android does, the activity is made again. */
    fun look(night: Boolean) {
        RuntimeEnvironment.setQualifiers(if (night) "+night" else "+notnight")
        controller.recreate()
        settle()
    }

    /** Another window comes over the app while [then] runs; after it the app is back. */
    fun covered(settled: Boolean = true, then: () -> Unit) {
        controller.pause().stop()
        then()
        // As Android does it; after only a start, the next stop would not reach the app.
        controller.restart().resume()
        if (settled) settle()
    }

    /** Lets the screen go on until [ok]: for an answer that comes from another thread (`SampleTick.slow`). */
    fun until(what: String, ok: () -> Boolean) {
        repeat(200) {
            settle()
            if (ok()) return
        }
        error("$what did not happen; on the screen: ${all()}")
    }

    private fun roots(view: View): List<RootForTest> =
        (if (view is RootForTest) listOf(view) else emptyList()) + ((view as? ViewGroup)?.let { group -> (0 until group.childCount).flatMap { roots(group.getChildAt(it)) } } ?: emptyList())

    /** The screen itself, and with [dialogs] every window of the app over it. */
    private fun roots(): List<RootForTest> =
        (if (dialogs) (WindowInspector.getGlobalWindowViews() + activity.window.decorView).distinct() else listOf(activity.window.decorView)).flatMap(::roots)

    private fun nodes(): List<SemanticsNode> = roots().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }

    /** Is the switch that says [name] on? */
    fun isOn(name: String): Boolean =
        (named(name).firstOrNull { it.config.getOrNull(SemanticsProperties.ToggleableState) != null } ?: error("no switch that says \"$name\"; on the screen: ${all()}"))
            .config[SemanticsProperties.ToggleableState] == ToggleableState.On

    /** Is the element that says [name] the chosen one of its group? */
    fun isSelected(name: String): Boolean = named(name).any { it.config.getOrNull(SemanticsProperties.Selected) == true }

    private fun SemanticsNode.says(): List<String> =
        config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            listOfNotNull(config.getOrNull(SemanticsProperties.EditableText)?.text)

    private fun named(name: String): List<SemanticsNode> = nodes().filter { name in it.says() }

    private fun SemanticsNode.clickable(): Boolean = config.getOrNull(SemanticsActions.OnClick) != null && config.getOrNull(SemanticsProperties.Disabled) == null

    /** Everything the screen says, for the message of a failed test. */
    fun all(): List<String> = nodes().flatMap { it.says() }

    /** Is there an element that says [name]? */
    fun has(name: String): Boolean = named(name).isNotEmpty()

    /** Is what the element that says [name] opens unfolded, as a screen reader says? Null: there is nothing to unfold. */
    fun unfolded(name: String): Boolean? = named(name).firstNotNullOfOrNull { node ->
        if (node.config.getOrNull(SemanticsActions.Collapse) != null) true else if (node.config.getOrNull(SemanticsActions.Expand) != null) false else null
    }

    /** Is the element that says [name] announced as a heading? */
    fun isHeading(name: String): Boolean = named(name).any { it.config.getOrNull(SemanticsProperties.Heading) != null }

    /** Is the choice that says [name] the one that is chosen? Null: it is not a choice (no element says so). */
    fun selected(name: String): Boolean? = named(name).firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.Selected) }

    /** Is the switch that says [name] on? Null: it is not a switch. */
    fun switchedOn(name: String): Boolean? = named(name).firstNotNullOfOrNull { node ->
        node.config.getOrNull(SemanticsProperties.ToggleableState)?.takeIf { node.config.getOrNull(SemanticsProperties.Role) == Role.Switch }?.let { it == ToggleableState.On }
    }

    /** The smallest side, in dp, of what can be tapped that says [name]: a finger needs 48. */
    fun touchSize(name: String): Float {
        val node = named(name).filter { it.clickable() }.minByOrNull { it.says().size } ?: error("nothing to tap that says \"$name\"; on the screen: ${all()}")
        val density = activity.resources.displayMetrics.density
        return minOf(node.size.width, node.size.height) / density
    }

    /** As [touchSize], with the room around it that a finger may use too: for a button that is drawn smaller than that. */
    fun fingerRoom(name: String): Float {
        val node = named(name).filter { it.clickable() }.minByOrNull { it.says().size } ?: error("nothing to tap that says \"$name\"; on the screen: ${all()}")
        return node.touchBoundsInRoot.minDimension / activity.resources.displayMetrics.density
    }

    /** What a screen reader says of the sheets, questions and panels that are open, the one on top last (not the menu, which waits beside the screen). */
    fun panes(): List<String> = nodes().filter { it.boundsInWindow.width > 0f }.mapNotNull { it.config.getOrNull(SemanticsProperties.PaneTitle) }

    /** Does a screen reader say [name] by itself when it comes on the screen? */
    fun isSaid(name: String): Boolean = named(name).any { it.config.getOrNull(SemanticsProperties.LiveRegion) != null }

    /** All that stands in a part of the screen a screen reader says by itself: also of a button in it. */
    fun said(): List<String> {
        fun all(node: SemanticsNode): List<String> = node.says() + node.children.flatMap(::all)
        return roots().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }.filter { it.config.getOrNull(SemanticsProperties.LiveRegion) != null }.flatMap(::all)
    }

    /** Can the element that says [name] be tapped? */
    fun canClick(name: String): Boolean = named(name).any { it.clickable() }

    /** As [canClick], but only what is in view: not a row of the closed menu that says the same. */
    fun canTap(name: String): Boolean = named(name).any { it.clickable() && it.boundsInWindow.width > 0f }

    /** How many elements on the screen can be tapped and say [name]. */
    fun tappable(name: String): Int = named(name).count { it.clickable() && it.boundsInWindow.width > 0f }

    /** Is something that says [name] in view: not scrolled away, and not in the closed menu? */
    fun inView(name: String): Boolean = named(name).any { it.boundsInWindow.width > 0f && it.boundsInWindow.height > 0f }

    /** Is what can be tapped that says [name] announced as a button? */
    fun isButton(name: String): Boolean = named(name).any { it.clickable() && it.config.getOrNull(SemanticsProperties.Role) == Role.Button }

    /**
     * Where in the window the element that says [name] stands, in dp: what can be tapped, or with [heading] the
     * heading with that name (the title of a screen, which a row of the menu may say too).
     */
    fun place(name: String, heading: Boolean = false): Rect {
        val found = named(name).filter { if (heading) it.config.getOrNull(SemanticsProperties.Heading) != null else it.clickable() }
        val node = found.minByOrNull { it.says().size } ?: error("no ${if (heading) "heading" else "button"} that says \"$name\"; on the screen: ${all()}")
        val density = activity.resources.displayMetrics.density
        return node.boundsInWindow.let { Rect(it.left / density, it.top / density, it.right / density, it.bottom / density) }
    }

    /**
     * The pixels of what can be tapped that says [name], as it is drawn now, row by row. The test class needs
     * `@GraphicsMode(GraphicsMode.Mode.NATIVE)`: without it nothing is drawn.
     */
    fun pixels(name: String): IntArray {
        settle()
        val found = named(name)
        val node = found.filter { it.clickable() }.ifEmpty { found }.minByOrNull { it.says().size } ?: error("nothing that says \"$name\"; on the screen: ${all()}")
        val file = File.createTempFile("tick-stage", ".png")
        try {
            activity.window.decorView.captureRoboImage(file)
            val screen = BitmapFactory.decodeFile(file.path) ?: error("the screen could not be drawn")
            val at = node.boundsInWindow
            val width = at.width.roundToInt()
            val height = at.height.roundToInt()
            return IntArray(width * height).also { screen.getPixels(it, 0, width, at.left.roundToInt(), at.top.roundToInt(), width, height) }
        } finally {
            file.delete()
        }
    }

    /**
     * Taps the element that says [name]. With [last] the one that was drawn last: the button of a sheet, not the
     * button with the same name under it. With [quiet] no frame is drawn yet. Without [menu] not a row of the closed
     * menu, which stands left of the window and has names of its own (Help, Settings).
     */
    fun click(name: String, last: Boolean = false, quiet: Boolean = false, menu: Boolean = true) {
        // The element that says the least is the one meant: a button in a row, not the row around it.
        val found = named(name).filter { it.clickable() && (menu || it.positionInWindow.x >= 0f) }
        val node = (if (last) found.lastOrNull() else found.minByOrNull { it.says().size }) ?: error("nothing to tap that says \"$name\"; on the screen: ${all()}")
        checkNotNull(node.config[SemanticsActions.OnClick].action).invoke()
        if (!quiet) settle()
    }

    /** Two quick taps on the element that says [name]: the second one before the screen had time to change. */
    fun clickTwice(name: String) {
        val node = named(name).filter { it.clickable() }.minByOrNull { it.says().size } ?: error("nothing to tap that says \"$name\"; on the screen: ${all()}")
        val tap = checkNotNull(node.config[SemanticsActions.OnClick].action)
        tap()
        tap()
        settle()
    }

    /** The key of the keyboard that sends the field that says [name], twice, as [clickTwice]. */
    fun sendTwice(name: String) {
        val key = checkNotNull(field(name).config[SemanticsActions.OnImeAction].action)
        key()
        key()
        settle()
    }

    private fun field(name: String): SemanticsNode =
        named(name).firstOrNull { it.config.getOrNull(SemanticsActions.SetText) != null } ?: error("no field that says \"$name\"; on the screen: ${all()}")

    /** Types [text] into the field that says [name], in the place of what was there. */
    fun type(name: String, text: String) {
        val node = field(name)
        node.config.getOrNull(SemanticsActions.RequestFocus)?.action?.invoke()
        checkNotNull(node.config[SemanticsActions.SetText].action).invoke(AnnotatedString(text))
        settle()
    }

    /** Where the cursor stands in the field that says [name]. */
    fun cursor(name: String): Int? = field(name).config.getOrNull(SemanticsProperties.TextSelectionRange)?.end

    /** What the field that says [name] holds. */
    fun text(name: String): String = field(name).config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()

    /** The keyboard's own button (Done, Next) in the field that says [name]. */
    fun enter(name: String) {
        checkNotNull(field(name).config[SemanticsActions.OnImeAction].action).invoke()
        settle()
    }

    /** Moves the slider that says [name] to [value]. */
    fun slide(name: String, value: Float) {
        val node = named(name).firstOrNull { it.config.getOrNull(SemanticsActions.SetProgress) != null } ?: error("no slider that says \"$name\"; on the screen: ${all()}")
        checkNotNull(node.config[SemanticsActions.SetProgress].action).invoke(value)
        settle()
    }

    /** The first view of [type] on the screen (the web view of a page host), or null. */
    fun <T : View> view(type: Class<T>): T? {
        fun walk(v: View): T? = if (type.isInstance(v)) type.cast(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { walk(g.getChildAt(it)) } }
        return walk(activity.window.decorView)
    }

    /** A finger goes sideways over the screen at the height [y], from [from] to [to] (all in dp). */
    fun drag(y: Float, from: Float, to: Float) = move(from, y, to, y)

    /** A finger goes from one place on the screen to another without waiting first (all in dp). [onTheWay] looks before it lets go. */
    fun move(fromX: Float, fromY: Float, toX: Float, toY: Float, onTheWay: () -> Unit = {}) {
        val dp = activity.resources.displayMetrics.density
        val start = SystemClock.uptimeMillis()
        fun touch(action: Int, step: Int) {
            val part = step / DRAG_STEPS.toFloat()
            val event = MotionEvent.obtain(start, start + step * 16L, action, (fromX + (toX - fromX) * part) * dp, (fromY + (toY - fromY) * part) * dp, 0)
            activity.window.decorView.dispatchTouchEvent(event)
            event.recycle()
            settle()
        }
        touch(MotionEvent.ACTION_DOWN, 0)
        for (step in 1..DRAG_STEPS) touch(MotionEvent.ACTION_MOVE, step)
        onTheWay()
        touch(MotionEvent.ACTION_UP, DRAG_STEPS)
    }

    /**
     * A finger on the screen at ([x], [y]) in dp: a tap, or with [hold] kept down until the app takes it as holding. It
     * goes to what the app finds under the finger, as on a phone; [click] taps what says something, wherever it is.
     */
    fun tap(x: Float, y: Float, hold: Boolean = false) {
        val dp = activity.resources.displayMetrics.density
        val start = SystemClock.uptimeMillis()
        val finger = MotionEvent.PointerProperties().apply { toolType = MotionEvent.TOOL_TYPE_FINGER }
        val at = MotionEvent.PointerCoords().apply {
            this.x = x * dp
            this.y = y * dp
            pressure = 1f
            size = 1f
        }
        fun touch(action: Int) {
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, 1, arrayOf(finger), arrayOf(at), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            activity.window.decorView.dispatchTouchEvent(event)
            event.recycle()
        }
        touch(MotionEvent.ACTION_DOWN)
        if (hold) rest(ViewConfiguration.getLongPressTimeout() + 150L)
        touch(MotionEvent.ACTION_UP)
        settle()
    }

    /**
     * A finger comes down at ([x], [y]) in dp and stays on the screen while [act] moves it and looks; it is lifted at
     * the end if [act] did not do that. All of it goes to the screen itself, also when a window opens meanwhile: a
     * phone too keeps sending a finger to the window it came down in.
     */
    fun finger(x: Float, y: Float, act: Finger.() -> Unit) = Finger(x, y).run {
        act()
        if (down) up()
    }

    inner class Finger(private var x: Float, private var y: Float) {
        private val start = SystemClock.uptimeMillis()
        private var second: Pair<Float, Float>? = null
        var down = true
            private set

        init {
            send(MotionEvent.ACTION_DOWN)
            settle()
        }

        /** Stays where it is until the app takes it as holding. */
        fun hold() = rest(ViewConfiguration.getLongPressTimeout() + 150L)

        /** Goes to ([toX], [toY]) in [steps] steps. */
        fun to(toX: Float, toY: Float, steps: Int = 8) {
            val fromX = x
            val fromY = y
            for (step in 1..steps) {
                x = fromX + (toX - fromX) * step / steps
                y = fromY + (toY - fromY) * step / steps
                send(MotionEvent.ACTION_MOVE)
                settle()
            }
        }

        fun by(dx: Float, dy: Float, steps: Int = 8) = to(x + dx, y + dy, steps)

        /** A second finger comes down on the screen. */
        fun another(x: Float, y: Float) {
            second = x to y
            send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT))
            settle()
        }

        /** The first finger goes; the second one stays. */
        fun up() {
            send(if (second == null) MotionEvent.ACTION_UP else MotionEvent.ACTION_POINTER_UP)
            down = false
            settle()
        }

        /** The phone takes the gesture away: something else wants it. */
        fun cancel() {
            send(MotionEvent.ACTION_CANCEL)
            down = false
            settle()
        }

        private fun send(action: Int) {
            val dp = activity.resources.displayMetrics.density
            val at = listOfNotNull(x to y, second)
            val fingers = Array(at.size) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
            val places = Array(at.size) { i -> MotionEvent.PointerCoords().apply { this.x = at[i].first * dp; this.y = at[i].second * dp; pressure = 1f; size = 1f } }
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, at.size, fingers, places, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            activity.window.decorView.dispatchTouchEvent(event)
            event.recycle()
        }
    }

    /** Holds what says [name] as a screen reader does: without a finger. */
    fun longClick(name: String) {
        val node = named(name).firstOrNull { it.config.getOrNull(SemanticsActions.OnLongClick) != null } ?: error("nothing to hold that says \"$name\"; on the screen: ${all()}")
        checkNotNull(node.config[SemanticsActions.OnLongClick].action).invoke()
        settle()
    }

    /** Where what says [name] stands by itself, in dp: also a word in a row that is one button (see [place]). With [last] what was drawn last, over the rest. */
    fun spot(name: String, last: Boolean = false): Rect {
        val node = roots().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }.filter { name in it.says() }.let { if (last) it.lastOrNull() else it.firstOrNull() } ?: error("nothing says \"$name\"; on the screen: ${all()}")
        val density = activity.resources.displayMetrics.density
        return node.boundsInWindow.let { Rect(it.left / density, it.top / density, it.right / density, it.bottom / density) }
    }

    /** The letter of a key such as [KeyEvent.KEYCODE_X] is typed, wherever the cursor is: also in a field nobody sees. */
    fun key(code: Int, shift: Boolean = false) {
        val meta = if (shift) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) activity.dispatchKeyEvent(KeyEvent(0, 0, action, code, 0, meta))
        settle()
    }

    /**
     * The keyboard comes up over the lowest [dp] of the window, or goes ([dp] 0), as Android tells an app that draws
     * edge to edge: the window keeps its size, the insets say what is covered.
     */
    fun keyboard(dp: Float) {
        val high = (dp * activity.resources.displayMetrics.density).roundToInt()
        val insets = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, high)).setVisible(WindowInsetsCompat.Type.ime(), high > 0).build()
        ViewCompat.dispatchApplyWindowInsets(activity.findViewById(android.R.id.content), insets)
        settle()
        // What scrolls because of it goes there in steps.
        repeat(4) { settle() }
    }

    /** A camera in the screen takes the first [dp] from the left, as on a phone on its side. */
    fun notch(dp: Float) {
        val wide = (dp * activity.resources.displayMetrics.density).roundToInt()
        val insets = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(wide, 0, 0, 0)).build()
        ViewCompat.dispatchApplyWindowInsets(activity.findViewById(android.R.id.content), insets)
        settle()
    }

    /** The back button or gesture of the phone. */
    fun back() {
        activity.onBackPressedDispatcher.onBackPressed()
        settle()
    }

    /** Did back leave the app: nothing on the screen took it, and Android closes or hides the window? */
    val left: Boolean get() = activity.isFinishing

    /**
     * The back gesture as a finger makes it (predictive back): it starts at the edge, moves on, and is let go, or taken
     * back when [cancelled].
     */
    fun swipeBack(cancelled: Boolean = false) {
        val dispatcher = activity.onBackPressedDispatcher
        fun event(progress: Float) = BackEventCompat(progress * 200f, 400f, progress, BackEventCompat.EDGE_LEFT)
        dispatcher.dispatchOnBackStarted(event(0f))
        settle()
        dispatcher.dispatchOnBackProgressed(event(0.6f))
        settle()
        if (cancelled) dispatcher.dispatchOnBackCancelled() else dispatcher.onBackPressed()
        settle()
    }

    /** The colour in the middle of what can be tapped that says [name], as it is drawn now (see [pixels]). */
    fun colour(name: String): Int {
        val at = named(name).filter { it.clickable() }.minByOrNull { it.says().size }?.boundsInWindow ?: error("nothing to tap that says \"$name\"; on the screen: ${all()}")
        return pixels(name)[at.height.roundToInt() / 2 * at.width.roundToInt() + at.width.roundToInt() / 2]
    }

    /** Scrolls the screen [dp] further down. */
    fun scroll(dp: Float) {
        val by = nodes().lastOrNull { (it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f) > 0f }?.config?.getOrNull(SemanticsActions.ScrollBy)?.action ?: error("nothing to scroll")
        by(0f, dp * activity.resources.displayMetrics.density)
        settle()
    }

    /** Scrolls what the element that says [name] stands in [dp] further down. */
    fun scroll(dp: Float, name: String) {
        val by = generateSequence(named(name).first()) { it.parent }.firstNotNullOfOrNull { node -> node.config.getOrNull(SemanticsActions.ScrollBy)?.action } ?: error("nothing to scroll around \"$name\"")
        by(0f, dp * activity.resources.displayMetrics.density)
        settle()
    }

    /** The texts on the screen that do not fit in their place, as [LargeText] finds them. */
    fun cut(): List<String> = LargeText.cut(activity.window.decorView)

    /** A picture of the screen as it is now. */
    fun capture(file: File) {
        settle()
        val dir = LargeText.dir(file.parentFile ?: File("."))
        activity.window.decorView.captureRoboImage(File(dir, file.name))
        if (LargeText.on) LargeText.report(File(dir, LargeText.REPORT), file.name, activity.window.decorView)
    }

    /** As [capture], with every window over the screen in it: a menu, a question. */
    @OptIn(ExperimentalRoborazziApi::class)
    fun captureScreen(file: File) {
        settle()
        captureScreenRoboImage(file)
    }

    private companion object {
        const val DRAG_STEPS = 12
    }
}
