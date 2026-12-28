package nl.detussenpartij.tick.core.tasklist

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickMenu
import nl.detussenpartij.tick.core.design.TickMenuItem
import nl.detussenpartij.tick.core.design.TickTheme
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * Rows drawn as in the middle of a gesture, for a screenshot (nobody can hold a finger on a drawing): [swipe] is how
 * far a row is swiped, by task id, as a part of its width (-0.5: half-way to the left); [lifted] the row that is being
 * dragged, [liftedBy] from its place; [menu] the row whose menu is open.
 */
@Immutable
class RowPeek(val swipe: Map<String, Float> = emptyMap(), val lifted: String? = null, val liftedBy: Dp = 0.dp, val menu: String? = null)

val LocalRowPeek = staticCompositionLocalOf<RowPeek?> { null }

/** How a swipe is judged, as public/swipe.js: past 35% of the row it goes through, or with a flick after 60. */
internal object Swipe {
    const val COMMIT = 0.35f
    val FLICK_AFTER = 60.dp

    /** dp per second (0.6 CSS pixels per millisecond). */
    val FLICK = 600.dp

    /** A swipe that starts this close to the left edge of a row is the drawer's (and the system's "back"). */
    val EDGE = 20.dp

    fun commits(x: Float, velocity: Float, width: Int, flickAfter: Float, flick: Float): Boolean =
        width > 0 && (abs(x) > width * COMMIT || (abs(x) > flickAfter && abs(velocity) > flick && sign(velocity) == sign(x)))
}

/**
 * A row that can be swiped: to the left it goes to the trash ([onLeft]), to the right it asks for another list
 * ([onRight]); a null side does not move. Behind the row the colour and the icon of what will happen, faint until the
 * swipe is far enough to go through (a tick in the fingers says when). A swipe that does not make it springs back.
 */
@Composable
internal fun SwipeRow(
    shape: Shape,
    onLeft: (() -> Unit)?,
    onRight: (() -> Unit)?,
    modifier: Modifier = Modifier,
    peek: Float? = null,
    content: @Composable () -> Unit,
) {
    val colors = TickTheme.colors
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val offset = remember { Animatable(0f) }
    var width by remember { mutableIntStateOf(0) }
    var armed by remember { mutableStateOf(false) }
    val left by rememberUpdatedState(onLeft)
    val right by rememberUpdatedState(onRight)
    val x = if (peek != null) peek * width else offset.value
    Box(
        modifier
            .onSizeChanged { width = it.width }
            .pointerInput(onLeft != null, onRight != null) {
                if (onLeft == null && onRight == null) return@pointerInput
                swipe(
                    canLeft = onLeft != null,
                    canRight = onRight != null,
                    width = { width },
                    onMove = { to ->
                        val now = abs(to) > width * Swipe.COMMIT
                        if (now != armed) {
                            armed = now
                            if (now) haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                        }
                        scope.launch { offset.snapTo(to) }
                    },
                    onEnd = { to, commit ->
                        armed = false
                        scope.launch {
                            if (commit && to < 0) {
                                offset.animateTo(-width.toFloat(), tween(140))
                                left?.invoke()
                                // Still here (the app asked first, or the task stayed): back in place.
                                delay(500)
                                offset.animateTo(0f, spring())
                            } else {
                                if (commit) right?.invoke()
                                offset.animateTo(0f, spring())
                            }
                        }
                    },
                )
            },
    ) {
        if (x != 0f) {
            val left = x < 0
            val full = abs(x) > width * Swipe.COMMIT
            val tint = if (left) colors.danger else colors.accent
            Box(Modifier.matchParentSize().clip(shape).background(if (full) tint else tint.copy(alpha = 0.3f))) {
                Icon(
                    imageVector = if (left) TickIcons.Trash else TickIcons.Folder,
                    contentDescription = null,
                    tint = if (left) Color.White else colors.accentText,
                    modifier = Modifier.align(if (left) Alignment.CenterEnd else Alignment.CenterStart).padding(horizontal = 18.dp).size(22.dp),
                )
            }
        }
        Box(Modifier.offset { IntOffset(x.roundToInt(), 0) }) { content() }
    }
}

// The swipe itself: from the first move sideways (the list keeps moves up and down) to letting go.
private suspend fun PointerInputScope.swipe(
    canLeft: Boolean,
    canRight: Boolean,
    width: () -> Int,
    onMove: (Float) -> Unit,
    onEnd: (x: Float, commit: Boolean) -> Unit,
) {
    val edge = Swipe.EDGE.toPx()
    val flickAfter = Swipe.FLICK_AFTER.toPx()
    val flick = Swipe.FLICK.toPx()
    val tracker = VelocityTracker()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (down.position.x < edge) return@awaitEachGesture
        tracker.resetTracking()
        var x = 0f
        val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
            // A side that does nothing is left to whoever wants it (the drawer).
            if ((over < 0 && canLeft) || (over > 0 && canRight)) {
                change.consume()
                x = over
            }
        } ?: return@awaitEachGesture
        onMove(x)
        horizontalDrag(start.id) { change ->
            tracker.addPosition(change.uptimeMillis, change.position)
            x = (x + change.positionChange().x).coerceIn(if (canLeft) -width().toFloat() else 0f, if (canRight) width().toFloat() else 0f)
            change.consume()
            onMove(x)
        }
        onEnd(x, Swipe.commits(x, tracker.calculateVelocity().x, width(), flickAfter, flick))
    }
}

/**
 * Holding a row: it comes loose (a tick in the fingers) and its menu opens, while the finger is still down, as on the
 * home screen of a phone. Letting go leaves the menu open. Moving on closes it, and drags the row to another place
 * among the rows of its part of the list. By its handle a row comes loose at once, without a menu ([grab]). One per
 * list.
 *
 * While a row is dragged the list shows [order]: the rows in the order of the drag. After the drop that order stays
 * until the data layer brings the new rows, so nothing jumps back for a moment.
 */
@Stable
internal class RowGestures(private val list: LazyListState, private val scope: CoroutineScope, private val haptic: HapticFeedback, private val slop: Float) {
    /** The row that is held, by task id. */
    var lifted by mutableStateOf<String?>(null)
        private set

    /** The row whose menu is open. */
    var menu by mutableStateOf<String?>(null)
        private set

    /** The rows in the order of the drag; null when nothing was moved. */
    var order by mutableStateOf<List<RowModel>?>(null)
        private set

    /** The row that is on its way back to its place after the drop, and how far it still is. */
    var settling by mutableStateOf<String?>(null)
        private set
    val settle = Animatable(0f)

    private var base: List<RowModel> = emptyList()
    private var sortable = false
    private var onPlace: ((String, Double?, Double?) -> Unit)? = null
    private var finger by mutableFloatStateOf(0f)
    private var grabbed = false
    private var startTop = 0

    /** How many fingers are on the list ([followHeldRow] says so): a row that is "held" without one was held by a screen reader. */
    var fingers = 0

    val dragging: Boolean get() = lifted != null && order != null

    /** The rows the screen has now. New rows from the data layer end a finished drag's own order (and a running drag). */
    fun rows(rows: List<RowModel>, onPlace: ((String, Double?, Double?) -> Unit)?) {
        this.onPlace = onPlace
        if (rows === base || rows == base) return
        if (order != null) {
            order = null
            lifted = null
        }
        base = rows
    }

    /** The rows to draw: the order of the drag while it belongs to [rows], else [rows] as they are. */
    fun shown(rows: List<RowModel>): List<RowModel> = order?.takeIf { rows === base || rows == base } ?: rows

    /** The row was held long enough: its menu. [tick]: the row itself gave no tick in the fingers (it is no button). */
    fun lift(row: RowModel, tick: Boolean) {
        if (lifted != null) return
        if (tick) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        menu = row.id
        // A screen reader drags nothing, and with two fingers it is not clear which one would.
        if (fingers != 1) return
        lifted = row.id
        grabbed = false
        sortable = onPlace != null && Reorder.part(row) != null
        finger = 0f
        startTop = slot(row.id) ?: 0
    }

    /**
     * The menu of row [id] is closed: something was chosen, a tap beside it, Back, or the row went away. When that
     * happens under the finger that holds the row, the hold is over: moving on drags nothing.
     */
    fun close(id: String) {
        if (menu != id) return
        menu = null
        if (lifted == id && order == null) lifted = null
    }

    /** A finger came down on the handle of a row: it is loose at once, and follows from the first move. Letting go without moving does nothing. */
    fun grab(id: String) {
        if (lifted != null || onPlace == null) return
        val row = base.firstOrNull { it.id == id } ?: return
        if (Reorder.part(row) == null) return
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        lifted = id
        grabbed = true
        sortable = true
        finger = 0f
        startTop = slot(id) ?: 0
    }

    /** The finger moved by [dy] while a row is held. */
    fun drag(dy: Float) {
        val id = lifted ?: return
        if (!sortable) return
        finger += dy
        if (order == null) {
            // How far it is from where it came down, not how far it went: a hand that trembles drags nothing.
            if (!grabbed && abs(finger) < slop) return
            if (base.none { it.id == id }) return
            // The rows can have changed while the menu was open.
            startTop = slot(id) ?: startTop
            order = base
            menu = null
        }
        check(id, down = dy > 0)
    }

    /** The finger let go. A menu that is open stays open. */
    fun drop() {
        val id = lifted ?: return
        val rows = order
        lifted = null
        if (rows == null) return
        val from = translation(id)
        settling = id
        scope.launch {
            settle.snapTo(from)
            settle.animateTo(0f, spring(stiffness = 600f))
            settling = null
        }
        if (rows.map { it.id } == base.map { it.id }) {
            order = null
            return
        }
        val (prev, next) = Reorder.neighbours(rows, id)
        haptic.performHapticFeedback(HapticFeedbackType.GestureEnd)
        onPlace?.invoke(id, prev, next)
        scope.launch {
            // Should the new rows never come (the change was refused at once): back to what the data layer has.
            delay(1_500)
            if (order === rows && lifted == null) order = null
        }
    }

    /** One place up or down without a finger: what a screen reader offers. */
    fun step(id: String, down: Boolean) {
        val rows = Reorder.step(order ?: base, id, down) ?: return
        val (prev, next) = Reorder.neighbours(rows, id)
        onPlace?.invoke(id, prev, next)
    }

    /** How far the rows of the held block (or the one that settles) are drawn from their place in the list, in pixels. */
    fun offset(row: RowModel, rows: List<RowModel>): Float {
        val id = lifted
        if (id != null && order != null && inBlock(rows, id, row)) return translation(id)
        val back = settling
        if (back != null && inBlock(rows, back, row)) return settle.value
        return 0f
    }

    /** Is this row (with its block) loose from the list: held, dragged, on its way back, or the one the menu belongs to? */
    fun raised(row: RowModel, rows: List<RowModel>): Boolean = (lifted ?: menu ?: settling)?.let { inBlock(rows, it, row) } == true

    /** Does the open menu belong to this row, or to the task it is a subtask of? */
    fun lit(row: RowModel, rows: List<RowModel>): Boolean = menu?.let { inBlock(rows, it, row) } == true

    /**
     * How far the held block sticks out of the list at the top (negative) or the bottom (positive), in pixels: the
     * list scrolls that way while it does. [margin]: how close to the edge counts.
     */
    fun overEdge(margin: Float, bottomInset: Float): Float {
        val id = lifted ?: return 0f
        val rows = order ?: return 0f
        val info = list.layoutInfo
        val top = startTop + finger
        val bottom = top + height(rows, id)
        val start = info.viewportStartOffset + margin
        val end = info.viewportEndOffset - bottomInset - margin
        return when {
            top < start -> top - start
            bottom > end -> bottom - end
            else -> 0f
        }
    }

    /** After the list scrolled under the held block: does it stand past a neighbour now? */
    fun scrolled(down: Boolean) {
        lifted?.let { check(it, down) }
    }

    fun inBlock(rows: List<RowModel>, id: String, row: RowModel): Boolean {
        if (row.id == id) return true
        if (!row.sub || row.task.parentId != id) return false
        return rows.firstOrNull { it.id == id }?.sub == false
    }

    private fun slot(id: String): Int? = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == rowKey(id) }?.offset

    private fun translation(id: String): Float = slot(id)?.let { startTop + finger - it } ?: 0f

    private fun height(rows: List<RowModel>, id: String): Int {
        val items = list.layoutInfo.visibleItemsInfo
        return Reorder.block(rows, id)?.sumOf { i -> items.firstOrNull { it.key == rowKey(rows[i].id) }?.size ?: 0 } ?: 0
    }

    // Past the middle of the next block of its part (going down) or of the previous one (going up): change places.
    private fun check(id: String, down: Boolean) {
        val rows = order ?: return
        val part = rows.firstOrNull { it.id == id }?.let(Reorder::part) ?: return
        val peers = rows.filter { Reorder.part(it) == part }.map { it.id }
        val other = peers.getOrNull(peers.indexOf(id) + if (down) 1 else -1) ?: return
        val items = list.layoutInfo.visibleItemsInfo
        val theirs = Reorder.block(rows, other) ?: return
        val first = items.firstOrNull { it.key == rowKey(rows[theirs.first].id) } ?: return
        var end = first.offset + first.size
        for (i in theirs.first + 1..theirs.last) items.firstOrNull { it.key == rowKey(rows[i].id) }?.let { end = it.offset + it.size }
        val middle = (first.offset + end) / 2f
        val top = startTop + finger
        val past = if (down) top + height(rows, id) > middle else top < middle
        if (!past) return
        val next = Reorder.swap(rows, id, other) ?: return
        // The list holds on to its first visible row; without this it would scroll along with a row that moves.
        list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        order = next
        haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }
}

/**
 * The handle of the row of task [id] (`.grip`): a finger that comes down here drags at once, where holding the rest of
 * the row first lifts it. The handle takes every move, so nothing else does: no swipe, no scrolling, no tap on the row.
 */
internal fun Modifier.gripOf(id: String, gestures: RowGestures): Modifier = pointerInput(id, gestures) {
    awaitEachGesture {
        // Not a finger that stops a list on the move, and not a second one.
        val down = awaitFirstDown()
        if (currentEvent.changes.count { it.pressed } > 1) return@awaitEachGesture
        down.consume()
        gestures.grab(id)
        do {
            val event = awaitPointerEvent()
            event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
    }
}

/** Follows the finger from the list while a row is held ([RowGestures.lifted]): the row itself has let go of the moves by then. */
internal fun Modifier.followHeldRow(gestures: RowGestures): Modifier = pointerInput(gestures) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        gestures.fingers = currentEvent.changes.count { it.pressed }
        try {
            while (true) {
                val event = awaitPointerEvent()
                gestures.fingers = event.changes.count { it.pressed }
                // The finger that came first; when it goes, the row is let go, whatever another one does.
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (gestures.lifted != null) {
                    val dy = change.positionChangeIgnoreConsumed().y
                    if (dy != 0f) gestures.drag(dy)
                    change.consume()
                }
                if (!change.pressed) break
            }
        } finally {
            gestures.fingers = 0
            gestures.drop()
        }
    }
}

/**
 * The menu of a row: pin or unpin and another list (top-level tasks only, as in the web app), and delete. It goes with
 * its row: a task that was ticked or deleted elsewhere does not come back with its menu open.
 */
@Composable
internal fun RowMenu(row: RowModel, open: Boolean, more: MoreActions, onDelete: (RowModel) -> Unit, onDismiss: () -> Unit) {
    if (!open) return
    val texts = LocalListTexts.current
    val top = row.task.parentId == null
    val close by rememberUpdatedState(onDismiss)
    DisposableEffect(Unit) { onDispose { close() } }
    TickMenu(open = true, onDismiss = onDismiss, held = true) {
        if (top) {
            TickMenuItem(stringResource(if (row.task.pinned) texts.unpin else texts.pin), TickIcons.Pin) {
                onDismiss()
                more.onPin(row, !row.task.pinned)
            }
        }
        val move = more.onMove
        if (top && move != null) {
            TickMenuItem(stringResource(texts.moveTo), TickIcons.Folder) {
                onDismiss()
                move(row)
            }
        }
        TickMenuItem(stringResource(texts.delete), TickIcons.Trash, danger = true) {
            onDismiss()
            onDelete(row)
        }
    }
}
