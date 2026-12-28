package nl.detussenpartij.tick.core.design

import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import android.view.View
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import nl.detussenpartij.tick.core.account.SessionMark

/**
 * What the app says in passing ("Saved"), as `toast` in public/render.js: a small block at the bottom of the app
 * ([TellNote]), red for what went wrong or needs a hand, dark for what went well (`ok`), gone after [SHORT_MS]. What is
 * too long to read in that time stays until OK, or for [STAYS_MS]. While no screen of the app is in front (a tap in the
 * widget or on a notification, a small window that closes) nobody would see that block: then it is a toast of Android,
 * and because Android cuts one after two lines, a few after each other when it is long.
 */
object Tell {
    /** How long a short message stands there, as in the web app. */
    const val SHORT_MS = 4_000L

    /** How long a long one stays when nobody taps OK. */
    const val STAYS_MS = 20_000L

    /** Android shows an app that is not in front no more than this many toasts in a row. */
    const val PIECES = 3

    // The text of a toast: 14 sp, in 296 dp at most with the icon of the app and the edges taken off (AOSP's text_toast).
    private const val TEXT_SP = 14f
    private const val WIDTH_DP = 220f
    private const val LINES = 2

    /**
     * A message in the app, and when it was said ([SystemClock.elapsedRealtime]).
     *
     * @property ok it went well: dark, not red.
     * @property long there is more to read than [SHORT_MS] gives time for.
     */
    class Note internal constructor(val text: String, val ok: Boolean, val long: Boolean, val at: Long) {
        private var shown = false
        private var of: SessionMark? = null

        /**
         * May it (still) be shown to [who]? It is of the login that is there when it is first drawn, and goes with that.
         * What is said while nobody is logged in (by the login screen) stays when somebody then logs in.
         */
        internal fun isFor(who: SessionMark?): Boolean {
            if (!shown) of = who
            shown = true
            return of?.live != false
        }
    }

    private val said = MutableStateFlow<Note?>(null)
    /** What stands in the app now. */
    val note: StateFlow<Note?> = said

    // Is a screen that draws the note there, and is it in front? Main thread only.
    @Volatile internal var hosts = 0
    @Volatile internal var present = 0

    /** Is a screen of the app there to say something on? */
    val heard: Boolean get() = hosts > 0 || present > 0

    /**
     * The questions that are open in a window of their own ([TellOver]), the one on top last: the note is drawn there
     * then. A flow and not state of Compose, as everything in this object: a background thread may be the first to use
     * it ([heard], while something of a new task is being sent), and state that is made while the first screen is being
     * drawn cannot be read by that screen (IllegalStateException: "created after the snapshot was taken").
     */
    internal val windows = MutableStateFlow<List<Any>>(emptyList())

    /** The word on the button of a long one, in the language of the app. */
    internal var word = ""

    /** Says [text], red unless [ok]; from any thread. */
    @JvmStatic
    @JvmOverloads
    fun show(context: Context, text: String, ok: Boolean = false) {
        if (text.isBlank()) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            Handler(Looper.getMainLooper()).post { show(context, text, ok) }
            return
        }
        when {
            hosts > 0 -> note(context, text, ok)
            // The app comes back this very moment (an answer to a question of Android arrives just before it is in front).
            present > 0 -> Handler(Looper.getMainLooper()).post { if (hosts > 0) note(context, text, ok) else toast(context, text) }
            else -> toast(context, text)
        }
    }

    @JvmStatic
    @JvmOverloads
    fun show(context: Context, @StringRes text: Int, ok: Boolean = false) = show(context, context.getString(text), ok)

    private fun note(context: Context, text: String, ok: Boolean) {
        said.value = Note(text, ok, long = pieces(context, text).size > 1, at = SystemClock.elapsedRealtime())
    }

    /** Says [text] over whatever comes next: for a hint on a screen of the phone itself, which is about to cover the app. */
    @JvmStatic
    fun toast(context: Context, text: String) {
        val app = context.applicationContext ?: context
        for (piece in pieces(context, text)) Toast.makeText(app, piece, Toast.LENGTH_LONG).show()
    }

    /** [note] was read. */
    fun done(note: Note) {
        said.compareAndSet(note, null)
    }

    /** [text] in parts that each fit in a toast, at most [PIECES] (the last one then has the rest). */
    fun pieces(context: Context, text: String): List<String> {
        val metrics = context.resources.displayMetrics
        val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, TEXT_SP, metrics) }
        val lines = StaticLayout.Builder.obtain(text, 0, text.length, paint, (WIDTH_DP * metrics.density).toInt())
            .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE).build()
        val parts = (0 until lines.lineCount step LINES).map { lines.getLineStart(it) }
        if (parts.size <= 1) return listOf(text)
        return parts.take(PIECES).mapIndexed { i, from ->
            val last = i == minOf(PIECES, parts.size) - 1
            text.substring(from, if (last) text.length else parts[i + 1]).trim() + if (last) "" else " …"
        }
    }
}

/** How far from the bottom of the window a message stands; the shell says what is in its way there (public/style.css, `.toast`). */
@Stable
class TellRoom {
    /** The bar at the bottom, or the round buttons. */
    var under by mutableStateOf(EDGE)

    /** How far the blocks with Undo that stand there already ("Deleted.") come from the bottom of the window. */
    var blocks by mutableStateOf(0.dp)

    companion object {
        val EDGE = 16.dp
    }
}

val LocalTellRoom = staticCompositionLocalOf { TellRoom() }

/**
 * Where a message stands ([Tell]): in the middle at the bottom of the window, above the bar or the keyboard, over
 * whatever is open. Draw it once, as the last child of the app's root.
 *
 * @param ok the word on the button of a long one.
 * @param who who is logged in: a message goes with the login it was said to.
 */
@Composable
fun TellNote(@StringRes ok: Int, who: SessionMark?, room: TellRoom = LocalTellRoom.current) {
    DisposableEffect(Unit) {
        Tell.present++
        onDispose { Tell.present-- }
    }
    LifecycleResumeEffect(Unit) {
        Tell.hosts++
        onPauseOrDispose { Tell.hosts-- }
    }
    val said by Tell.note.collectAsStateWithLifecycle()
    val note = said?.takeIf { it.isFor(who) }
    if (said != null && note == null) SideEffect { said?.let(Tell::done) }
    if (note != null) {
        val patience = LocalAccessibilityManager.current
        LaunchedEffect(note) {
            val time = if (note.long) Tell.STAYS_MS else Tell.SHORT_MS
            val stays = patience?.calculateRecommendedTimeoutMillis(time, containsIcons = false, containsText = true, containsControls = note.long) ?: time
            delay((note.at + stays - SystemClock.elapsedRealtime()).coerceAtLeast(0))
            Tell.done(note)
        }
    }
    val word = stringResource(ok)
    SideEffect { Tell.word = word }
    val windows by Tell.windows.collectAsState()
    val density = LocalDensity.current
    val keyboard = WindowInsets.ime.getBottom(density) > 0
    val blocks = room.blocks - with(density) { WindowInsets.safeDrawing.getBottom(density).toDp() } + 6.dp
    Box(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(start = TellRoom.EDGE, end = TellRoom.EDGE, top = TellRoom.EDGE, bottom = maxOf(if (keyboard) TellRoom.EDGE else room.under, if (room.blocks > 0.dp) blocks else 0.dp)),
        contentAlignment = Alignment.BottomCenter,
    ) { SaidNote(note.takeIf { windows.isEmpty() }, word) }
}

/**
 * The same message for a question in a window of its own ([TickDialog]), which lies over the whole app: it stands at
 * the same place, in a window over that one. Draw it in the question.
 */
@Composable
internal fun TellOver() {
    val own = remember { Any() }
    DisposableEffect(own) {
        Tell.windows.update { it + own }
        onDispose { Tell.windows.update { it - own } }
    }
    val windows by Tell.windows.collectAsState()
    val note = Tell.note.collectAsStateWithLifecycle().value ?: return
    if (windows.lastOrNull() !== own) return
    val view = LocalView.current
    val density = LocalDensity.current
    val place = remember(view, density) { AtTheBottom(view, density) }
    Popup(popupPositionProvider = place, properties = PopupProperties(focusable = false, clippingEnabled = false, usePlatformDefaultWidth = false)) {
        Box(Modifier.widthIn(max = with(density) { place.width().toDp() })) { SaidNote(note, Tell.word) }
    }
}

/** In the middle at the bottom of what is free of the screen, for a window over the question [view] is in. */
private class AtTheBottom(private val view: View, private val density: Density) : PopupPositionProvider {
    private val edge = with(density) { TellRoom.EDGE.roundToPx() }

    private fun free() = Rect().also(view::getWindowVisibleDisplayFrame)

    fun width(): Int = (free().width() - 2 * edge).coerceAtLeast(edge)

    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val free = free()
        // The place of a window over another one is counted from the corner of that one.
        val from = IntArray(2).also(view.rootView::getLocationOnScreen)
        return IntOffset(free.centerX() - popupContentSize.width / 2 - from[0], free.bottom - edge - popupContentSize.height - from[1])
    }
}

/** [note] with what a screen reader needs: the place is there before the message is, so it hears that something changed. */
@Composable
private fun SaidNote(note: Tell.Note?, word: String) {
    Box(
        Modifier.semantics {
            liveRegion = if (note?.ok == false) LiveRegionMode.Assertive else LiveRegionMode.Polite
            if (note != null) contentDescription = note.text
        },
    ) {
        if (note != null) TellBlock(
            note.text,
            ok = note.ok,
            // One tap takes a short one away, so it is never in the way of what is under it.
            modifier = if (note.long) Modifier else Modifier.pointerInput(note) { detectTapGestures { Tell.done(note) } },
            button = word.takeIf { note.long },
            quiet = true,
        ) { Tell.done(note) }
    }
}

/**
 * The block of a message (`.toast` in public/style.css), as wide as its words: dark, or red when it is not [ok]; with a
 * [button] at the end when there is something to do about it ([buttonSays]: what a screen reader calls it). [quiet]:
 * what it stands in says the text already.
 */
@Composable
fun TellBlock(text: String, modifier: Modifier = Modifier, ok: Boolean = true, button: String? = null, buttonSays: String? = null, quiet: Boolean = false, onClick: () -> Unit = {}) {
    val colors = TickTheme.colors
    val style = TickTheme.type.label
    val ink = if (ok) colors.bg else Color.White
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier.shadow(6.dp, shape).background(if (ok) colors.text else colors.toastBg, shape)
            .padding(if (button == null) PaddingValues(horizontal = 14.dp, vertical = 10.dp) else PaddingValues(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = style, color = ink, modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).then(if (quiet) Modifier.clearAndSetSemantics { } else Modifier))
        if (button != null) {
            Box(
                Modifier.clickable(role = Role.Button, onClick = onClick).semantics { if (buttonSays != null) contentDescription = buttonSays }.heightIn(min = 40.dp).padding(horizontal = 10.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) { Text(button, style = style, fontWeight = FontWeight.SemiBold, color = ink, textDecoration = TextDecoration.Underline, maxLines = 1) }
        }
    }
}
