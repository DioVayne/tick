package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Test

/** [Lapse] against public/lapse.js (golden/lapse.json). */
class LapseGoldenTest {
    private val golden = Golden.load("lapse")

    /** `DAY_RESET` and `LAPSE_GAP_MS`. */
    @Test fun constants() = golden.each("constants") { c ->
        when (val name = c.string("name")) {
            "DAY_RESET" -> c.expect(Lapse.DAY_RESET)
            "LAPSE_GAP_MS" -> c.expect(Lapse.GAP_MS)
            else -> throw AssertionError("${c.label}: no constant $name in Lapse")
        }
    }

    /** `validReset`. */
    @Test fun validReset() = golden.each("valid") { c ->
        val value = c.stringOrNull("value")
        c.expect(Lapse.validReset(value))
        // A setting that is not valid counts as the default (`clock` in lapse.js).
        assertEquals(c.label, if (Lapse.validReset(value)) value else Lapse.DAY_RESET, Lapse.resetTime(value).toString())
    }

    /** `lapseAt`, without a reset (the default), with one, and with a setting that is not a time. */
    @Test fun lapseAt() = golden.each("lapses") { c ->
        val got = if (c.has("reset")) Lapse.lapseAt(c.instant("occ"), c.zone(), Lapse.resetTime(c.stringOrNull("reset"))) else Lapse.lapseAt(c.instant("occ"), c.zone())
        c.expect(Golden.iso(got))
    }

    /** `openAfter`. */
    @Test fun openAfter() = golden.each("open") { c ->
        val got = if (c.has("reset")) Lapse.openAfter(c.instant("now"), c.zone(), Lapse.resetTime(c.stringOrNull("reset"))) else Lapse.openAfter(c.instant("now"), c.zone())
        c.expect(Golden.iso(got))
    }
}
