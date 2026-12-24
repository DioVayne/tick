package nl.detussenpartij.tick.core.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The app's colours are the PWA's: [TickPalettes.Standard] against the CSS variables in public/style.css. */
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
        assertEquals(TickPalettes.Standard, TickPalettes.byId("retro"))
        assertEquals(TickPalettes.Standard, TickPalettes.byId(null))
        assertEquals(TickPalettes.Standard, TickPalettes.byId("standard"))
    }
}
