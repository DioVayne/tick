package nl.detussenpartij.tick.core.design

import android.content.Context
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import nl.detussenpartij.tick.core.account.SessionMark

/**
 * What the app says in passing ("Task added."), in full. A toast is cut by Android after two lines, and how much fits
 * in those goes by the language and the text size of the phone. So what fits is a toast; what does not stands in the
 * app itself ([TellNote]) until OK, or for [STAYS_MS]. Outside the app's own screen (a small window that closes) it is
 * said in a few toasts after each other.
 */
object Tell {
    /** How long a note stays when nobody taps OK. */
    const val STAYS_MS = 20_000L

    /** Android shows an app that is not in front no more than this many toasts in a row. */
    const val PIECES = 3

    // The text of a toast: 14 sp, in 296 dp at most with the icon of the app and the edges taken off (AOSP's text_toast).
    private const val TEXT_SP = 14f
    private const val WIDTH_DP = 220f
    private const val LINES = 2

    /** A message in the app, and when it was said ([SystemClock.elapsedRealtime]). */
    class Note internal constructor(val text: String, val at: Long) {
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
    internal val note: StateFlow<Note?> = said

    // Is a screen that draws the note in front? Main thread only.
    internal var hosts = 0

    /** Says [text]; on the main thread. */
    @JvmStatic
    fun show(context: Context, text: String) {
        if (text.isBlank()) return
        if (hosts > 0 && pieces(context, text).size > 1) said.value = Note(text, SystemClock.elapsedRealtime()) else toast(context, text)
    }

    @JvmStatic
    fun show(context: Context, @StringRes text: Int) = show(context, context.getString(text))

    /** Says [text] over whatever comes next: for a hint on a screen of the phone itself, which is about to cover the app. */
    @JvmStatic
    fun toast(context: Context, text: String) {
        val app = context.applicationContext ?: context
        for (piece in pieces(context, text)) Toast.makeText(app, piece, Toast.LENGTH_LONG).show()
    }

    internal fun done(note: Note) {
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

/**
 * Where a message that is too long for a toast stands ([Tell]): at the bottom of the window, above the keyboard, over
 * whatever is open. Draw it once, as the last child of the app's root.
 *
 * @param ok the word on its button.
 * @param who who is logged in: a message goes with the login it was said to.
 */
@Composable
fun TellNote(@StringRes ok: Int, who: SessionMark?) {
    LifecycleResumeEffect(Unit) {
        Tell.hosts++
        onPauseOrDispose { Tell.hosts-- }
    }
    val said by Tell.note.collectAsStateWithLifecycle()
    val note = said ?: return
    if (!note.isFor(who)) {
        SideEffect { Tell.done(note) }
        return
    }
    val patience = LocalAccessibilityManager.current
    LaunchedEffect(note) {
        val stays = patience?.calculateRecommendedTimeoutMillis(Tell.STAYS_MS, containsIcons = false, containsText = true, containsControls = true) ?: Tell.STAYS_MS
        delay((note.at + stays - SystemClock.elapsedRealtime()).coerceAtLeast(0))
        Tell.done(note)
    }
    val colors = TickTheme.colors
    val shape = RoundedCornerShape(10.dp)
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 76.dp), contentAlignment = Alignment.BottomCenter) {
        Row(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().shadow(6.dp, shape).clip(shape).background(colors.text)
                .clickable(role = Role.Button, onClickLabel = stringResource(ok)) { Tell.done(note) }
                .semantics { liveRegion = LiveRegionMode.Polite }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(note.text, style = TickTheme.type.label, color = colors.bg, modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()))
            Text(stringResource(ok), style = TickTheme.type.label.copy(fontWeight = FontWeight.SemiBold), color = colors.bg, modifier = Modifier.heightIn(min = 28.dp).padding(start = 14.dp, top = 4.dp))
        }
    }
}
