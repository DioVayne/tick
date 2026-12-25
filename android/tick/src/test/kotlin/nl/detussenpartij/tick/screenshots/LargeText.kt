package nl.detussenpartij.tick.screenshots

import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import nl.detussenpartij.tick.core.design.TextSize
import java.io.File

/**
 * The walk through every screen with the largest text a person can set: text size XL in the app (Settings → Display)
 * on top of the phone's font at 150%. `./gradlew :tick:testDebugUnitTest -Pscreenshots -PlargeText` draws every
 * screenshot of the set that way into `<screenshots>/large`, and writes [REPORT] there: one line for every text that
 * was cut off (ended in "…") or ran out of its box, with the screenshot it is in. A title of a task or a list that
 * is cut off on one line is meant to be; a button, a label or a heading is not.
 */
internal object LargeText {
    val on: Boolean = System.getProperty("tick.screenshots.large") == "true"
    const val FONT_SCALE = 1.5f
    const val REPORT = "overflow.txt"

    /** The text size of the app for a screenshot: the largest in this walk, else the normal one. */
    val size: TextSize get() = if (on) TextSize.XL else TextSize.M

    /** The font scale of the phone for a screenshot that asked for [scale]. */
    fun fontScale(scale: Float = 1f): Float = if (on) FONT_SCALE else scale

    /** Where a screenshot of [dir] goes: its own folder in this walk. */
    fun dir(dir: File): File = (if (on) File(dir, "large") else dir).also { it.mkdirs() }

    /** Adds to [report] the texts of the screen in [root] that do not fit. */
    fun report(report: File, screenshot: String, root: View) {
        val lines = cut(root)
        if (lines.isNotEmpty()) report.appendText(lines.joinToString("") { "$screenshot\t$it\n" })
    }

    /** The texts of the screen in [root] that do not fit, each as "cut off: …" or "out of its box: …". */
    fun cut(root: View): List<String> = roots(root).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }.flatMap(::cut).distinct()

    private fun cut(node: SemanticsNode): List<String> {
        val layouts = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        return layouts.mapNotNull { layout ->
            val text = layout.layoutInput.text.text.replace('\n', ' ')
            when {
                (0 until layout.lineCount).any { layout.isLineEllipsized(it) } -> "cut off: $text"
                outOfBox(layout) -> "out of its box: $text"
                else -> null
            }
        }
    }

    /**
     * Whether the text is larger than the box it was given: more lines than it may have, higher than its box, or a
     * line wider than its box. Not [TextLayoutResult.hasVisualOverflow]: for a plain text Compose lays the text out
     * again for this question, as wide as it could have been, and then calls every text narrower than that too wide.
     */
    private fun outOfBox(layout: TextLayoutResult): Boolean {
        val text = layout.multiParagraph
        val widest = (0 until layout.lineCount).maxOfOrNull { layout.getLineRight(it) - layout.getLineLeft(it) } ?: 0f
        return text.didExceedMaxLines || text.height > layout.size.height + 1 || widest > layout.size.width + 1
    }

    private fun roots(view: View): List<RootForTest> =
        (if (view is RootForTest) listOf(view) else emptyList()) + ((view as? ViewGroup)?.let { group -> (0 until group.childCount).flatMap { roots(group.getChildAt(it)) } } ?: emptyList())
}
