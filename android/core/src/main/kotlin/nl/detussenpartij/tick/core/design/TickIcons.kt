package nl.detussenpartij.tick.core.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Tick's line icons: the same 24×24 paths as public/icons.js, drawn as there (no fill, round 1.8 stroke). Draw one
 * with `Icon(TickIcons.Sun, contentDescription = …)`; it takes the colour of where it stands. Add an icon by copying
 * its path from icons.js under the same name; they are built on first use.
 */
object TickIcons {
    val Sun by lazy { line("sun", "M12 16a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4") }
    val Checkbox by lazy { line("checkbox", "M5 4h14a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1zM8.5 12.5l2.5 2.5 5-5") }
    val Calendar by lazy { line("calendar", "M5 5h14a1 1 0 0 1 1 1v13a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1zM4 10h16M8 3v4M16 3v4") }
    val Menu by lazy { line("menu", "M4 6h16M4 12h16M4 18h16") }
    val Plus by lazy { line("plus", "M12 5v14M5 12h14") }
    val All by lazy { line("all", "M4 6h2M4 12h2M4 18h2M9 6h11M9 12h11M9 18h11") }
    val Inbox by lazy { line("inbox", "M4 13h4l1 3h6l1-3h4M4 13l2-8h12l2 8v6H4z") }
    val Bell by lazy { line("bell", "M6 16v-5a6 6 0 0 1 12 0v5l2 2H4zM10 21h4") }
    val Repeat by lazy { line("repeat", "M17 2l4 4-4 4M3 11V9a3 3 0 0 1 3-3h15M7 22l-4-4 4-4M21 13v2a3 3 0 0 1-3 3H3") }
    val Place by lazy { line("place", "M12 21s-7-6.2-7-11.5a7 7 0 0 1 14 0C19 14.8 12 21 12 21zM12 12a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5z") }
    val Pin by lazy { line("pin", "M9 3h6M10 3v6l-4 4v2h12v-2l-4-4V3M12 15v6") }
    val User by lazy { line("user", "M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4 21v-1a7 7 0 0 1 7-7h2a7 7 0 0 1 7 7v1") }
    val Settings by lazy {
        line(
            "settings",
            "M9.84 5.34L9.92 2.22A10 10 0 0 1 14.08 2.22L14.16 5.34A7 7 0 0 1 16.68 6.8L19.43 5.31A10 10 0 0 1 21.51 8.91L18.85 10.54" +
                "A7 7 0 0 1 18.85 13.46L21.51 15.09A10 10 0 0 1 19.43 18.69L16.68 17.2A7 7 0 0 1 14.16 18.66L14.08 21.78" +
                "A10 10 0 0 1 9.92 21.78L9.84 18.66A7 7 0 0 1 7.32 17.2L4.57 18.69A10 10 0 0 1 2.49 15.09L5.15 13.46" +
                "A7 7 0 0 1 5.15 10.54L2.49 8.91A10 10 0 0 1 4.57 5.31L7.32 6.8A7 7 0 0 1 9.84 5.34zM12 9.2a2.8 2.8 0 1 0 0 5.6 2.8 2.8 0 0 0 0-5.6z",
        )
    }
    val Info by lazy { line("info", "M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 11v5M12 8h.01") }
    val Eye by lazy { line("eye", "M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12zM12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6z") }
    val Folder by lazy { line("folder", "M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z") }
    val Trash by lazy { line("trash", "M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3") }
    val Search by lazy { line("search", "M11 18a7 7 0 1 0 0-14 7 7 0 0 0 0 14zM20 20l-4-4") }
    val Undo by lazy { line("undo", "M9 14 4 9l5-5M4 9h10.5a5.5 5.5 0 0 1 0 11H11") }
    val Done by lazy { line("done", "M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM8.5 12.5l2.5 2.5 5-5") }

    val Palette by lazy { line("palette", "M12 3a9 9 0 0 0 0 18 2 2 0 0 0 1.5-3.3 2 2 0 0 1 1.5-3.3h2.4A4.6 4.6 0 0 0 21 9.8C21 6 17 3 12 3zM7.5 11.5h.01M9.5 7.5h.01M14.5 7.5h.01") }
    val Globe by lazy { line("globe", "M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM3 12h18M12 3c2.5 2.5 3.8 5.5 3.8 9s-1.3 6.5-3.8 9c-2.5-2.5-3.8-5.5-3.8-9S9.5 5.5 12 3z") }
    val Phone by lazy { line("phone", "M8 3h8a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H8a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1zM11 18h2") }
    val Data by lazy { line("data", "M4 6c0-1.7 3.6-3 8-3s8 1.3 8 3-3.6 3-8 3-8-1.3-8-3zM4 6v12c0 1.7 3.6 3 8 3s8-1.3 8-3V6M4 12c0 1.7 3.6 3 8 3s8-1.3 8-3") }
    val Sliders by lazy { line("sliders", "M4 6h9M17 6h3M15 4v4M4 12h3M11 12h9M9 10v4M4 18h11M19 18h1M17 16v4") }
    val Download by lazy { line("download", "M12 4v11M7 10l5 5 5-5M5 20h14") }
    val Bolt by lazy { line("bolt", "M13 2 4 14h7l-1 8 9-12h-7l1-8z") }
    val Move by lazy { line("move", "M12 3v18M3 12h18M9 6l3-3 3 3M9 18l3 3 3-3M6 9l-3 3 3 3M18 9l3 3-3 3") }
    val Swipe by lazy { line("swipe", "M4 12h16M8 8l-4 4 4 4M16 8l4 4-4 4") }
    val Sparkle by lazy { line("sparkle", "M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8zM19 3v4M17 5h4") }
    val Moon by lazy { line("moon", "M20.5 14.2A8.5 8.5 0 1 1 9.8 3.5a7 7 0 0 0 10.7 10.7z") }
    val Book by lazy { line("book", "M4 19V5a2 2 0 0 1 2-2h14v14H6a2 2 0 0 0-2 2 2 2 0 0 0 2 2h14v-4M8 7h8") }
    val Car by lazy { line("car", "M5 11l1.5-4.5A2 2 0 0 1 8.4 5h7.2a2 2 0 0 1 1.9 1.5L19 11M3 16v-3a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v3H3zM5 16v2h3v-2M16 16v2h3v-2M7 13.5h.01M17 13.5h.01") }

    // The features the AI helps with: the paths of public/makesmaller.js and public/aimanager.js.
    val Blocks by lazy { line("blocks", "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z") }
    val Shrink by lazy { line("shrink", "M4 7h16M4 12h10M4 17h6") }
    val Clock by lazy { line("clock", "M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 7v5l3 2") }
    val Question by lazy { line("question", "M9.5 9a2.5 2.5 0 1 1 3.5 2.3c-.6.3-1 .9-1 1.6V14M12 18h.01") }

    /** The star of a task for today: filled, as `.row .star` in style.css. */
    val Star by lazy { filled("star", "M12 3l2.7 5.6 6.1.9-4.4 4.3 1 6.1L12 17l-5.4 2.9 1-6.1L3.2 9.5l6.1-.9z") }

    // Not in icons.js: the web app draws these with a character or with CSS.
    val Close by lazy { line("close", "M6 6l12 12M18 6L6 18") }
    val Back by lazy { line("back", "M19 12H5M11 6l-6 6 6 6") }
    val EyeOff by lazy { line("eyeoff", "M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12zM12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM4 4l16 16") }
    val Check by lazy { line("check", "M5 12.5l4.5 4.5L19 7.5") }
    val More by lazy { filled("more", "M12 4a1.6 1.6 0 1 0 0 3.2a1.6 1.6 0 1 0 0-3.2zM12 10.4a1.6 1.6 0 1 0 0 3.2a1.6 1.6 0 1 0 0-3.2zM12 16.8a1.6 1.6 0 1 0 0 3.2a1.6 1.6 0 1 0 0-3.2z") }
    val Mic by lazy { line("mic", "M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3zM6 11v1a6 6 0 0 0 12 0v-1M12 18v3") }
    val Battery by lazy { line("battery", "M4 8h13a1 1 0 0 1 1 1v6a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V9a1 1 0 0 1 1-1zM21 11v2") }
    val Chevron by lazy { line("chevron", "M9 6l6 6-6 6") }
    val Flag by lazy { line("flag", "M6 21V4M6 5h12l-2.5 4L18 13H6") }

    /** Leaves Tick: an arrow outwards. */
    val Outside by lazy { line("outside", "M14 4h6v6M20 4l-9 9M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5") }
    val Edit by lazy { line("edit", "M4 20h4L19 9l-4-4L4 16zM13.5 6.5l4 4") }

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

    private fun filled(name: String, path: String): ImageVector =
        ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(pathData = addPathNodes(path), fill = SolidColor(Color.Black))
            .build()
}
