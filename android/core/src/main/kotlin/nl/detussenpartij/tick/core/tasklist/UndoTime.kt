package nl.detussenpartij.tick.core.tasklist

import android.content.Context
import android.view.accessibility.AccessibilityManager

/**
 * How long Undo is offered on this phone: [Ticks.UNDO_MS], or as long as the person asked for (Settings →
 * Accessibility → "Time to take action", or what a screen reader asks). Android gives two minutes at most, well
 * within the quarter of an hour in which the server and the phone can turn a repeating task back.
 */
fun undoTime(context: Context): () -> Long {
    val app = context.applicationContext
    return {
        val asked = app.getSystemService(AccessibilityManager::class.java)?.getRecommendedTimeoutMillis(
            Ticks.UNDO_MS.toInt(),
            AccessibilityManager.FLAG_CONTENT_CONTROLS or AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_ICONS,
        )?.toLong() ?: Ticks.UNDO_MS
        asked.coerceIn(Ticks.UNDO_MS, Ticks.UNDO_MOST_MS)
    }
}
