package nl.detussenpartij.tick.core.taskedit

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme

/** The icons of the timeline that `TickIcons` does not have yet: the same paths as public/icons.js, drawn the same. */
object EditIcons {
    val Folder by lazy { line("folder", "M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z") }
    val Users by lazy { line("users", "M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM2 21v-1a6 6 0 0 1 6-6h2a6 6 0 0 1 6 6v1M16 3.1a4 4 0 0 1 0 7.8M22 21v-1a6 6 0 0 0-4-5.6") }
    val File by lazy { line("file", "M14 3H7a1 1 0 0 0-1 1v16a1 1 0 0 0 1 1h10a1 1 0 0 0 1-1V7zM14 3v4h4") }
    val Clip by lazy { line("clip", "M20.5 11.5l-8.1 8.1a5 5 0 0 1-7.1-7.1l8.1-8.1a3.3 3.3 0 0 1 4.7 4.7l-8.1 8.1a1.7 1.7 0 0 1-2.4-2.4l7.4-7.4") }
    val Copy by lazy { line("copy", "M10 9h9a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1h-9a1 1 0 0 1-1-1v-9a1 1 0 0 1 1-1zM5 15H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1h10a1 1 0 0 1 1 1v1") }
    val Bolt by lazy { line("bolt", "M13 2 4 14h7l-1 8 9-12h-7l1-8z") }
    val Clock by lazy { line("clock", "M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 7v5l3 2") }
    val Trash by lazy { line("trash", "M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3") }

    private fun line(name: String, path: String): ImageVector =
        ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                pathData = addPathNodes(path),
                stroke = SolidColor(Color.Black), // replaced by the tint of Icon()
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()
}

/**
 * The colours of the lines of the timeline (`.step-*` in public/style.css): each kind of line has its own, the same
 * in the light and the dark theme. A line of a feature picks the one of its kind.
 */
object StepColors {
    val repeat = Color(0xFF7F77DD)
    val place = Color(0xFF1D9E75)
    val homeAssistant = Color(0xFF18BCF2)
    val share = Color(0xFF378ADD)
    val subtasks = Color(0xFFD85A30)
    val attachment = Color(0xFFD4537E)

    /** The colour of a built-in line; the reminder has the colour of the bell, the list and the notes are quiet. */
    @Composable
    fun of(kind: String): Color = when (kind) {
        Step.WHEN, Step.CALENDAR -> TickTheme.colors.bell
        Step.REPEAT -> repeat
        Step.SUBTASKS -> subtasks
        else -> TickTheme.colors.muted
    }
}

/** The icon of a built-in line. */
fun stepIcon(kind: String): ImageVector = when (kind) {
    Step.WHEN -> TickIcons.Bell
    Step.CALENDAR -> TickIcons.Calendar
    Step.REPEAT -> TickIcons.Repeat
    Step.LIST -> EditIcons.Folder
    Step.NOTES -> EditIcons.File
    Step.SUBTASKS -> TickIcons.All
    else -> TickIcons.Info
}
