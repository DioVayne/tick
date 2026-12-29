package nl.detussenpartij.tick.core.design

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The app's colours are the PWA's: [TickPalettes.Standard] and [TickPalettes.Retro] against the CSS variables in public/style.css. */
class PaletteTest {
    private val css = File("../../public/style.css").readText()

    /** The `--name: value` pairs of the first block that starts with [selector]. */
    private fun vars(selector: String): Map<String, String> {
        val from = css.indexOf(selector)
        assertTrue("style.css has no block '$selector'", from >= 0)
        val body = css.substring(css.indexOf('{', from) + 1, css.indexOf('}', from))
        return Regex("""--([a-z-]+):\s*([^;]+);""").findAll(body).associate { it.groupValues[1] to it.groupValues[2].trim() }
    }

    private fun argb(value: String): Int {
        Regex("""#([0-9a-fA-F]{3})""").matchEntire(value)?.let { m ->
            return (0xFF000000 or m.groupValues[1].map { "$it$it" }.joinToString("").toLong(16)).toInt()
        }
        Regex("""#([0-9a-fA-F]{6})""").matchEntire(value)?.let { return (0xFF000000 or it.groupValues[1].toLong(16)).toInt() }
        Regex("""rgba\((\d+),\s*(\d+),\s*(\d+),\s*([\d.]+)\)""").matchEntire(value)?.let { m ->
            val (r, g, b) = m.groupValues.slice(1..3).map { it.toInt() }
            val a = Math.round(m.groupValues[4].toFloat() * 255)
            return (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        throw AssertionError("cannot read the colour '$value'")
    }

    private fun named(c: TickColors): Map<String, Color> = mapOf(
        "bg" to c.bg, "card" to c.card, "fill" to c.fill, "text" to c.text, "muted" to c.muted, "line" to c.line,
        "accent" to c.accent, "accent-text" to c.accentText, "danger" to c.danger, "bell" to c.bell, "ok" to c.ok,
        "link" to c.link, "toast-bg" to c.toastBg, "scrim" to c.scrim, "side" to c.side, "hover" to c.hover,
        "sel" to c.sel, "shadow" to c.shadow, "mark" to c.mark, "manager" to c.manager, "manager-text" to c.managerText,
    )

    private fun hex(argb: Int) = "#%08x".format(argb)

    @Test fun `light is the root block`() {
        val light = vars(":root {")
        assertEquals("every CSS variable has a colour in TickColors, and the other way round", light.keys, named(TickPalettes.Standard.light).keys)
        for ((name, color) in named(TickPalettes.Standard.light)) assertEquals("--$name", hex(argb(light.getValue(name))), hex(color.toArgb()))
    }

    @Test fun `dark is the root block with the dark values on top`() {
        val dark = vars(":root {") + vars(""":root[data-theme="dark"] {""")
        for ((name, color) in named(TickPalettes.Standard.dark)) assertEquals("--$name", hex(argb(dark.getValue(name))), hex(color.toArgb()))
        assertTrue(TickPalettes.Standard.dark.isDark)
        assertTrue(!TickPalettes.Standard.light.isDark)
    }

    @Test fun `an unknown palette name falls back to the standard one`() {
        assertEquals(TickPalettes.Standard, TickPalettes.byId("sepia"))
        assertEquals(TickPalettes.Standard, TickPalettes.byId(null))
        assertEquals(TickPalettes.Standard, TickPalettes.byId("standard"))
        assertEquals(TickPalettes.Retro, TickPalettes.byId("retro"))
        assertEquals("the names the web app stores in data-palette", listOf("standard", "retro"), TickPalettes.all.map { it.id })
    }

    // ---------- Retro ----------

    private val retroLight = """:root[data-palette="retro"] {"""
    private val retroDark = """:root[data-theme="dark"][data-palette="retro"] {"""

    @Test fun `Retro light is the retro block of the web app`() {
        val light = vars(":root {") + vars(retroLight)
        assertEquals("the retro block names every colour", vars(":root {").keys, vars(retroLight).keys)
        for ((name, color) in named(TickPalettes.Retro.light)) assertEquals("--$name", hex(argb(light.getValue(name))), hex(color.toArgb()))
        assertTrue(!TickPalettes.Retro.light.isDark)
    }

    /** In the browser the dark retro block lies on top of the light one, which names every colour (so the red of a message is the light one). */
    @Test fun `Retro dark is the dark retro block on top of the light one`() {
        val dark = vars(":root {") + vars(retroLight) + vars(retroDark)
        for ((name, color) in named(TickPalettes.Retro.dark)) assertEquals("--$name", hex(argb(dark.getValue(name))), hex(color.toArgb()))
        assertTrue(TickPalettes.Retro.dark.isDark)
    }

    /** `html[data-palette="retro"] .check { border-radius: 50%; border-width: 2px }` and the 18px corners of buttons, fields and cards. */
    @Test fun `Retro has round tick boxes and rounder corners, as in the web app`() {
        assertTrue("style.css still rounds the retro tick box", css.contains("""html[data-palette="retro"] .check { border-radius: 50%; border-width: 2px; }"""))
        assertTrue("style.css still gives retro 18px corners", css.contains("""html[data-palette="retro"] .set-list, html[data-palette="retro"] #main { border-radius: 18px; }"""))
        val retro = TickPalettes.Retro.shapes
        val standard = TickPalettes.Standard.shapes
        assertEquals(RoundedCornerShape(percent = 50), retro.check)
        assertEquals(2.dp, retro.checkBorder)
        assertEquals(RoundedCornerShape(18.dp), retro.control)
        assertEquals(RoundedCornerShape(18.dp), retro.card)
        assertEquals(RoundedCornerShape(4.dp), standard.check)
        assertEquals(1.5.dp, standard.checkBorder)
        assertEquals(TickShapes().control, standard.control)
    }

    // ---------- contrast ----------

    private fun channel(c: Float): Double = if (c <= 0.03928f) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
    private fun luminance(c: Color): Double = 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)

    /** The contrast of two colours as WCAG 2 counts it: 1 (the same) to 21 (black on white). */
    private fun contrast(a: Color, b: Color): Double {
        val (light, dark) = listOf(luminance(a), luminance(b)).sortedDescending()
        return (light + 0.05) / (dark + 0.05)
    }

    /**
     * WCAG AA (4.5 to 1) for the text of Retro, light and dark: the text and the quiet text on every surface they
     * stand on, the coloured words (a link, a warning, a time, "done") on the page and on a card, and the text on a
     * filled button and on a message.
     */
    @Test fun `Retro is readable, light and dark`() {
        for ((name, c) in listOf("light" to TickPalettes.Retro.light, "dark" to TickPalettes.Retro.dark)) {
            val surfaces = mapOf("bg" to c.bg, "card" to c.card, "fill" to c.fill, "side" to c.side, "hover" to c.hover, "sel" to c.sel)
            for ((surface, back) in surfaces) {
                assertTrue("Retro $name: text on $surface is ${contrast(c.text, back)}", contrast(c.text, back) >= 4.5)
                assertTrue("Retro $name: muted on $surface is ${contrast(c.muted, back)}", contrast(c.muted, back) >= 4.5)
            }
            for ((word, ink) in mapOf("link" to c.link, "danger" to c.danger, "bell" to c.bell, "ok" to c.ok)) {
                for (surface in listOf("bg", "card")) {
                    val back = surfaces.getValue(surface)
                    assertTrue("Retro $name: $word on $surface is ${contrast(ink, back)}", contrast(ink, back) >= 4.5)
                }
            }
            assertTrue("Retro $name: the text on a filled button is ${contrast(c.accentText, c.accent)}", contrast(c.accentText, c.accent) >= 4.5)
            assertTrue("Retro $name: the text on Tidy up is ${contrast(c.managerText, c.manager)}", contrast(c.managerText, c.manager) >= 4.5)
            assertTrue("Retro $name: white on a message is ${contrast(Color.White, c.toastBg)}", contrast(Color.White, c.toastBg) >= 4.5)
        }
    }

    /**
     * The menu of a held task stands out from what is behind it: its words read well (4.5 to 1), its line and its
     * icons are 3 to 1 or more against the page, the rows and the menu itself, and its colour is one no row has.
     */
    @Test fun `the small menu is readable and stands out in every look`() {
        for (palette in TickPalettes.all) for (c in listOf(palette.light, palette.dark)) {
            val name = palette.id + if (c.isDark) " dark" else " light"
            for ((word, ink) in mapOf("text" to c.text, "Delete" to c.menuDanger)) assertTrue("$name: $word is ${contrast(ink, c.menu)}", contrast(ink, c.menu) >= 4.5)
            // The held task is lit with a trace of the accent colour, under the same line.
            val behind = mapOf("page" to c.bg, "card" to c.card, "row" to c.fill, "held row" to mix(c.fill, c.accent, 0.12f), "menu" to c.menu)
            for ((what, back) in behind) assertTrue("$name: the line on the $what is ${contrast(c.menuLine, back)}", contrast(c.menuLine, back) >= 3.0)
            assertTrue("$name: a colour of its own", c.menu !in listOf(c.bg, c.card, c.fill, c.side, c.sel, c.hover))
        }
    }

    /** The row in Settings whose page stands beside it: really another colour than its neighbours, and every word on it reads well. */
    @Test fun `the chosen row of Settings stands out and is readable in every look`() {
        for (palette in TickPalettes.all) for (c in listOf(palette.light, palette.dark)) {
            val name = palette.id + if (c.isDark) " dark" else " light"
            val back = c.chosenRow
            // The old colour, `sel`, was 1.1 to 1 on a dark card: nobody saw it.
            assertTrue("$name: ${contrast(back, c.card)} against the rows around it", contrast(back, c.card) >= 1.18)
            for ((word, ink) in mapOf("title" to c.text, "second line" to c.onChosenRow(c.muted), "warning" to c.onChosenRow(c.bell), "danger" to c.onChosenRow(c.danger))) {
                assertTrue("$name: the $word is ${contrast(ink, back)}", contrast(ink, back) >= 4.5)
            }
        }
    }

    /** What must not be overlooked: another colour than the page and the cards around it in every look, and its words and icon are read well. */
    @Test fun `a warning stands out and is readable in every look`() {
        for (palette in TickPalettes.all) for (c in listOf(palette.light, palette.dark)) {
            val name = palette.id + if (c.isDark) " dark" else " light"
            // Retro was 1.05 to 1 on its own page: the card seemed to be a part of it.
            val least = if (palette == TickPalettes.Retro) 1.4 else 1.07
            for ((what, back) in mapOf("page of Settings" to c.fill, "page" to c.bg, "card" to c.card)) assertTrue("$name: ${contrast(c.warning, back)} against the $what", contrast(c.warning, back) >= least)
            assertTrue("$name: the text is ${contrast(c.text, c.warning)}", contrast(c.text, c.warning) >= 4.5)
            assertTrue("$name: the icon is ${contrast(c.bell, c.warning)}", contrast(c.bell, c.warning) >= 3.0)
            assertTrue("$name: the quiet button is ${contrast(c.link, c.card)}", contrast(c.link, c.card) >= 4.5)
        }
    }
}
