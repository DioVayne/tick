package nl.detussenpartij.tick.logic

import org.junit.Test

/** [QuickDate] against public/quickdate.js (golden/quickdate.json). */
class QuickDateGoldenTest {
    private val golden = Golden.load("quickdate")

    /** The moment and the settings a text is read with; a case names one by its place in this list. */
    private val contexts = golden.cases("contexts")

    /** `findDate`. */
    @Test fun find() = golden.each("find") { c ->
        val ctx = contexts[c.int("ctx")]
        val got = QuickDate.find(c.string("text"), ctx.instant("now"), ctx.zone(), WeekStart.of(ctx.string("week")), DefaultTime.parse(ctx.string("def")))
        c.expect(got?.let { mapOf("value" to it.value, "title" to it.title, "match" to it.match) })
    }
}
