package nl.detussenpartij.tick.logic

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/** [RepeatRule] against the rule text of public/repeat.js (golden/repeat.json). */
class RepeatRuleGoldenTest {
    private val golden = Golden.load("repeat")

    /** `parseRule`, `formatRule` and `normalizeRule`. */
    @Test fun parse() = golden.each("rules") { c ->
        val text = c.string("text")
        c.expect(GoldenRules.outcome {
            val rule = RepeatRule.parse(text)
            mapOf("rule" to asJs(rule), "text" to rule.format(), "normalized" to RepeatRule.normalize(text))
        })
    }

    /** `formatRule`, also for rules that `parseRule` never gives. */
    @Test fun format() = golden.each("formats") { c ->
        val rule = fromJs(c.obj("rule"))
        c.expect(rule.format())
        // And back: what the Kotlin rule looks like in JavaScript is what the fixture started from.
        assertEquals(c.label, c["rule"], Golden.json(asJs(rule)))
    }

    /** `withUntil`. */
    @Test fun withUntil() = golden.each("withUntils") { c ->
        c.expect(GoldenRules.outcome { RepeatRule.withUntil(c.string("rule"), c.stringOrNull("until")) })
    }

    /** `untilOf`. */
    @Test fun untilOf() = golden.each("untils") { c -> c.expect(RepeatRule.untilOf(c.stringOrNull("rule"))) }

    /** `isSubDay`. */
    @Test fun isSubDay() = golden.each("subDay") { c -> c.expect(RepeatRule.isSubDay(c.stringOrNull("rule"))) }

    /** A rule as the object the JavaScript calculates with: weekdays from 0 (Monday), an end as plain numbers. */
    private fun asJs(r: RepeatRule): Map<String, Any?> = mapOf(
        "freq" to r.freq.name,
        "interval" to r.interval,
        "byday" to r.byDay.map { mapOf("wd" to it.weekday.value - 1, "n" to it.nth) },
        "bymonthday" to r.byMonthDay,
        "until" to r.until?.let { u ->
            mapOf("y" to u.day.year, "m" to u.day.monthValue, "d" to u.day.dayOfMonth) +
                (u.time?.let { mapOf("h" to it.hour, "mi" to it.minute) } ?: emptyMap())
        },
    )

    private fun fromJs(o: JsonObject): RepeatRule {
        fun int(of: JsonObject, key: String): Int? = of[key].takeUnless { it == null || it is JsonNull }?.jsonPrimitive?.int
        val until = o["until"].takeUnless { it is JsonNull }?.jsonObject
        return RepeatRule(
            freq = Freq.valueOf((o.getValue("freq") as JsonPrimitive).content),
            interval = int(o, "interval")!!,
            byDay = o.getValue("byday").jsonArray.map { ByDay(DayOfWeek.of(int(it.jsonObject, "wd")!! + 1), int(it.jsonObject, "n")) },
            byMonthDay = int(o, "bymonthday"),
            until = until?.let { u ->
                Until(LocalDate.of(int(u, "y")!!, int(u, "m")!!, int(u, "d")!!), int(u, "h")?.let { LocalTime.of(it, int(u, "mi")!!) })
            },
        )
    }
}

/** What the fixtures of the rules share. */
internal object GoldenRules {
    /** The answer of [block], or the error it threw, the way tools/golden.mjs writes it down (`outcome`). */
    fun outcome(block: () -> Any?): Any? = try {
        block()
    } catch (e: InvalidRepeatRule) {
        mapOf("error" to mapOf("key" to e.key, "value" to e.value))
    } catch (e: NoOccurrenceException) {
        mapOf("error" to e.message)
    }
}
