package nl.detussenpartij.tick.logic

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import org.junit.Assert.assertEquals
import org.junit.Test

/** [AiSort] against public/aisort.js (golden/aisort.json). */
class AiSortGoldenTest {
    private val golden = Golden.load("aisort")

    private class Sorted(o: JsonObject) : AiSort.Sortable {
        override val id = (o.getValue("id") as JsonPrimitive).content
        override val durationMin = (o["duration_min"] as? JsonPrimitive)?.intOrNull
        override val durationSource = (o["duration_source"] as? JsonPrimitive)?.contentOrNull
    }

    private fun word(kind: AiSort.Kind?) = kind?.name?.lowercase()

    @Test fun limits() {
        assertEquals(golden.value("smallMax"), JsonPrimitive(AiSort.SMALL_MAX))
        assertEquals(golden.value("bigMin"), JsonPrimitive(AiSort.BIG_MIN))
        assertEquals(golden.value("order"), Golden.json(AiSort.Kind.entries.map(::word)))
    }

    /** `kindOf`. */
    @Test fun kinds() = golden.each("kinds") { c -> c.expect(word(AiSort.kind(Sorted(c.obj("task")), c.strings("unclear").toSet())) ?: JsonNull) }

    /** `countKinds` and `kindsPresent`. */
    @Test fun counts() = golden.each("counts") { c ->
        val n = AiSort.count(c.objects("tasks").map(::Sorted), c.strings("unclear").toSet())
        c.expect(mapOf("small" to n.small, "big" to n.big, "unclear" to n.unclear, "half" to n.half, "present" to n.present.map(::word)))
    }
}
