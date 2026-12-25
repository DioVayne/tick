package nl.detussenpartij.tick.logic

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant

/** [Repeat] against public/repeat.js (golden/repeat.json). */
class RepeatGoldenTest {
    private val golden = Golden.load("repeat")

    /** `nextOccurrence`, followed from the start: each time asked with the one before as "after". */
    @Test fun series() = golden.each("series") { c ->
        val rule = c.string("rule")
        val start = c.instant("start")
        val zone = c.zone()
        val out = mutableListOf<Any?>()
        var after = Instant.ofEpochMilli(Math.floorDiv(start.toEpochMilli(), 60_000L) * 60_000L - 1)
        while (out.size < c.int("count")) {
            val got = GoldenRules.outcome { Repeat.nextOccurrence(rule, start, after, zone) }
            out += if (got is Instant) Golden.iso(got) else got
            after = got as? Instant ?: break
        }
        c.expect(out)
    }

    /** `nextOccurrence`, one question each. */
    @Test fun nextOccurrence() = golden.each("nexts") { c ->
        c.expect(GoldenRules.outcome { Repeat.nextOccurrence(c.string("rule"), c.instant("start"), c.instant("after"), c.zone())?.let(Golden::iso) })
    }

    /** `occurrencesBetween`; the JavaScript answers in milliseconds. */
    @Test fun occurrencesBetween() = golden.each("between") { c ->
        val (rule, start, from, to) = listOf(c.string("rule"), c.instant("start"), c.instant("from"), c.instant("to"))
        val got = if (c.has("cap")) Repeat.occurrencesBetween(rule as String, start as Instant, from as Instant, to as Instant, c.zone(), c.int("cap"))
        else Repeat.occurrencesBetween(rule as String, start as Instant, from as Instant, to as Instant, c.zone())
        c.expect(got.map { it.toEpochMilli() })
    }

    /** `quickRules`: the rules, and what each label is made of. */
    @Test fun quickRules() = golden.each("quick") { c ->
        c.expect(Repeat.quickRules(c.instant("start"), c.zone()).map { mapOf("label" to structure(it.label, longDays = true), "rule" to it.rule) })
    }

    /** `buildRule`. */
    @Test fun buildRule() = golden.each("build") { c ->
        val choice = c.obj("choice")
        val custom = CustomRepeat(
            interval = choice.getValue("interval").jsonPrimitive.int,
            unit = RepeatUnit.entries.first { it.key == choice.getValue("unit").jsonPrimitive.content },
            days = choice["days"]?.jsonArray.orEmpty().map { DayOfWeek.of(it.jsonPrimitive.int + 1) },
            monthMode = MonthMode.entries.firstOrNull { it.key == text(choice, "monthMode") } ?: MonthMode.DAY,
        )
        c.expect(Repeat.buildRule(custom, c.instant("start"), c.zone()))
    }

    /** `customState`. */
    @Test fun customState() = golden.each("custom") { c ->
        val got = Repeat.customState(c.stringOrNull("rule"), c.instant("start"), c.zone())
        c.expect(mapOf("interval" to got.interval, "unit" to got.unit.key, "days" to got.days.map { it.value - 1 }, "monthMode" to got.monthMode.key))
    }

    /** `describeRule`: what the text is made of. */
    @Test fun describe() = golden.each("describe") { c ->
        c.expect(GoldenRules.outcome { structure(Repeat.describe(c.string("rule"), c.instant("start"), c.zone())) })
    }

    private fun text(o: JsonObject, key: String): String? = o[key].takeUnless { it == null || it is JsonNull }?.jsonPrimitive?.content

    /**
     * A label the way tools/golden.mjs writes it down (`asStructure`): the key of every text with its variables in
     * alphabetical order, for example "rep.weekly_many(days=wd.short.0, wd.short.2,n=2)". An ordinal is its number.
     */
    private fun structure(r: Rhythm, longDays: Boolean = false): String {
        fun name(day: DayOfWeek) = "wd.${if (longDays) "long" else "short"}.${day.value - 1}"
        val (base, vars) = when (r) {
            is Rhythm.Minutes -> "rep.minutely" to emptyMap()
            is Rhythm.Hours -> "rep.hourly" to emptyMap()
            is Rhythm.Days -> "rep.daily" to emptyMap()
            is Rhythm.Weeks -> "rep.weekly" to mapOf("days" to r.days.joinToString(", ", transform = ::name))
            is Rhythm.MonthsOnDay -> "rep.monthly" to mapOf("on" to key("rep.the_day", mapOf("ord" to r.day)))
            is Rhythm.MonthsOnWeekday -> "rep.monthly" to mapOf("on" to key("rep.the_nth_weekday", mapOf("ord" to r.nth, "wd" to name(r.weekday))))
            is Rhythm.Years -> "rep.yearly" to mapOf("date" to key("rep.date", mapOf("d" to r.day, "month" to "month.short.${r.month - 1}")))
        }
        // The text for 1 has no number in it.
        return if (r.interval == 1) key("${base}_one", vars) else key("${base}_many", vars + ("n" to r.interval))
    }

    private fun structure(t: RuleText): String {
        val rule = structure(t.rhythm)
        val u = t.until ?: return rule
        val vars = mapOf("rule" to rule, "d" to u.day.dayOfMonth, "month" to "month.short.${u.day.monthValue - 1}", "y" to u.day.year)
        val time = u.time ?: return key("rep.until", vars)
        return key("rep.until_time", vars + ("time" to "%02d:%02d".format(time.hour, time.minute)))
    }

    private fun key(key: String, vars: Map<String, Any>): String =
        if (vars.isEmpty()) key else key + vars.toSortedMap().entries.joinToString(",", "(", ")") { "${it.key}=${it.value}" }
}
