package nl.detussenpartij.tick.logic

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/** How often a rule repeats (`FREQ`). */
enum class Freq(internal val stepMs: Long? = null) {
    MINUTELY(Js.MINUTE_MS),
    HOURLY(Js.HOUR_MS),
    DAILY,
    WEEKLY,
    MONTHLY,
    YEARLY;

    /** Repeats within a day: per hour or minute, in fixed steps of real time (`STEP_MS`). */
    val isSubDay: Boolean get() = stepMs != null
}

/**
 * A weekday of a rule (`BYDAY`). In a weekly rule [nth] is null; in a monthly rule it says which one of the month:
 * 1 to 4, or -1 for the last.
 */
data class ByDay(val weekday: DayOfWeek, val nth: Int? = null)

/**
 * The end of a rule (`UNTIL`), on the wall clock of Tick's time zone: through the whole of [day], or with a [time]
 * through that minute of the day.
 */
data class Until(val day: LocalDate, val time: LocalTime? = null)

/** Not a rule Tick knows; [value] is the text that was refused. The JavaScript throws a `KeyedError` with [key]. */
class InvalidRepeatRule(val value: String) : IllegalArgumentException("invalid repeat rule: $value") {
    /** The key of the message in public/i18n.js; its variable is [value]. */
    val key: String get() = "err.invalid_rule"
}

/**
 * A repeat rule: the small part of RRULE that Tick uses, a port of the rule text in public/repeat.js (`parseRule`,
 * `formatRule`, `normalizeRule`, `withUntil`, `untilOf`, `isSubDay`). The server stores and sends a rule as text
 * ("FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,SU"); [parse] reads it and [format] writes it back in the one canonical form.
 * [Repeat] calculates with it.
 *
 * [parse] is the check: it gives only rules that hold together (an interval of 1 to 99, weekdays only per week or
 * month, a day of the month only per month and without weekdays, an end that is a real date). A rule built by hand
 * is not checked, as in the JavaScript; `parse(rule.format())` does that.
 */
data class RepeatRule(
    val freq: Freq,
    /** Every so many minutes, hours, days, weeks, months or years. */
    val interval: Int = 1,
    /** Per week: the weekdays, none for "the weekday of the start". Per month: at most one, with its number. */
    val byDay: List<ByDay> = emptyList(),
    /** Per month: the day, 1 to 31 (a month that is shorter takes its last day); null for "the day of the start". */
    val byMonthDay: Int? = null,
    val until: Until? = null,
) {
    /**
     * The canonical text (`formatRule`): FREQ, INTERVAL only above 1, BYDAY from Monday to Sunday, BYMONTHDAY, UNTIL
     * as YYYYMMDD or YYYYMMDDTHHMM00.
     */
    fun format(): String = text(
        freq, interval, byDay, byMonthDay,
        until?.let { u -> Js.pad(u.day.year, 4) + Js.pad(u.day.monthValue) + Js.pad(u.day.dayOfMonth) + (u.time?.let { "T" + Js.pad(it.hour) + Js.pad(it.minute) + "00" } ?: "") },
    )

    companion object {
        /** The codes of the weekdays in a rule, Monday first. */
        internal val CODES = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")

        /** The code of a weekday in a rule: MO to SU. */
        fun code(day: DayOfWeek): String = CODES[day.value - 1]

        /**
         * Reads a rule (`parseRule`); throws [InvalidRepeatRule] for anything else. Upper and lower case and the order
         * of the parts do not matter, spaces around the whole text are dropped; a part that Tick does not use (COUNT,
         * WKST, …) makes the rule invalid, and so does a part that comes twice.
         */
        fun parse(s: String): RepeatRule {
            fun bad(): Nothing = throw InvalidRepeatRule(s)
            val trimmed = Js.trim(s)
            if (trimmed.isEmpty()) bad()
            val kv = HashMap<String, String>()
            for (part in trimmed.uppercase().split(';')) {
                val (key, value) = PART.matchEntire(part)?.destructured ?: bad()
                if (kv.put(key, value) != null) bad()
            }
            val freq = Freq.entries.firstOrNull { it.name == kv["FREQ"] } ?: bad()
            if (kv.keys.any { it !in KEYS }) bad()

            var interval = 1
            kv["INTERVAL"]?.let { v ->
                if (!ONE_OR_TWO_DIGITS.matches(v)) bad()
                interval = v.toInt()
                if (interval < 1 || interval > 99) bad()
            }

            val byDay = mutableListOf<ByDay>()
            kv["BYDAY"]?.let { v ->
                if (freq != Freq.WEEKLY && freq != Freq.MONTHLY) bad()
                val items = v.split(',')
                if (freq == Freq.MONTHLY && items.size != 1) bad()
                for (item in items) {
                    val (number, code) = BYDAY.matchEntire(item)?.destructured ?: bad()
                    val nth = number.ifEmpty { null }?.toInt()
                    if ((freq == Freq.WEEKLY) != (nth == null)) bad()
                    val weekday = DayOfWeek.of(CODES.indexOf(code) + 1)
                    if (byDay.none { it.weekday == weekday }) byDay += ByDay(weekday, nth)
                }
                byDay.sortBy { it.weekday }
            }

            var byMonthDay: Int? = null
            kv["BYMONTHDAY"]?.let { v ->
                if (freq != Freq.MONTHLY || byDay.isNotEmpty() || !ONE_OR_TWO_DIGITS.matches(v)) bad()
                byMonthDay = v.toInt().also { if (it < 1 || it > 31) bad() }
            }

            var until: Until? = null
            kv["UNTIL"]?.let { v ->
                // A day (YYYYMMDD) or a moment (YYYYMMDDTHHMMSS, seconds 00), both on the wall clock.
                val (yy, mm, dd, hh, mi) = UNTIL.matchEntire(v)?.destructured ?: bad()
                val (y, m, d) = listOf(yy, mm, dd).map(String::toInt)
                // Js.daysIn reads a year 0-99 as 1900-1999 (Date.UTC), so 29 February 0000 is refused: 1900 had none.
                if (m < 1 || m > 12 || d < 1 || d > Js.daysIn(y, m)) bad()
                val time = if (hh.isEmpty()) null else {
                    if (hh.toInt() > 23 || mi.toInt() > 59) bad()
                    LocalTime.of(hh.toInt(), mi.toInt())
                }
                until = Until(LocalDate.of(y, m, d), time)
            }
            return RepeatRule(freq, interval, byDay, byMonthDay, until)
        }

        /** The canonical text of a rule (`normalizeRule`); throws [InvalidRepeatRule]. */
        fun normalize(s: String): String = parse(s).format()

        /**
         * A rule with another end (`withUntil`): [untilValue] is "YYYY-MM-DD" (through that day) or "YYYY-MM-DDTHH:MM"
         * (through that minute), the forms of a date field and a date and time field. Null, empty or any other text
         * takes the end off. Throws [InvalidRepeatRule] when [rule] is not a rule or the end is not a real date or time.
         */
        fun withUntil(rule: String, untilValue: String?): String {
            val r = parse(rule)
            val end = UNTIL_FIELD.matchEntire(untilValue.orEmpty())?.destructured
                ?.let { (y, m, d, h, mi) -> y + m + d + if (h.isEmpty()) "" else "T" + h + mi + "00" }
            return normalize(text(r.freq, r.interval, r.byDay, r.byMonthDay, end))
        }

        /**
         * The end of a rule as "YYYY-MM-DD" or "YYYY-MM-DDTHH:MM" (`untilOf`), the form of a date or a date and time
         * field; "" without an end, without a rule, and for a text that is not a rule.
         */
        fun untilOf(rule: String?): String {
            val u = parsed(rule)?.until ?: return ""
            val day = "${Js.pad(u.day.year, 4)}-${Js.pad(u.day.monthValue)}-${Js.pad(u.day.dayOfMonth)}"
            return u.time?.let { "${day}T${Js.pad(it.hour)}:${Js.pad(it.minute)}" } ?: day
        }

        /**
         * Does a rule repeat within a day, per hour or minute (`isSubDay`)? Then its end also takes a time. False
         * without a rule and for a text that is not a rule.
         */
        fun isSubDay(rule: String?): Boolean = parsed(rule)?.freq?.isSubDay == true

        /** The rule of a text, or null when there is none or it is not a rule. */
        private fun parsed(rule: String?): RepeatRule? =
            if (rule.isNullOrEmpty()) null else try { parse(rule) } catch (_: InvalidRepeatRule) { null }

        /** `formatRule`, with the end already as text, so that [withUntil] can pass on an end that is not a date. */
        private fun text(freq: Freq, interval: Int, byDay: List<ByDay>, byMonthDay: Int?, until: String?): String {
            val out = mutableListOf("FREQ=$freq")
            if (interval > 1) out += "INTERVAL=$interval"
            if (byDay.isNotEmpty()) out += "BYDAY=" + byDay.sortedBy { it.weekday }.joinToString(",") { (it.nth?.toString() ?: "") + code(it.weekday) }
            if (byMonthDay != null) out += "BYMONTHDAY=$byMonthDay"
            if (until != null) out += "UNTIL=$until"
            return out.joinToString(";")
        }

        private val KEYS = setOf("FREQ", "INTERVAL", "BYDAY", "BYMONTHDAY", "UNTIL")
        private val PART = Regex("([A-Z]+)=([^=]+)")
        private val ONE_OR_TWO_DIGITS = Regex("""[0-9]{1,2}""")
        private val BYDAY = Regex("(-1|[1-4])?(MO|TU|WE|TH|FR|SA|SU)")
        private val UNTIL = Regex("""([0-9]{4})([0-9]{2})([0-9]{2})(?:T([0-9]{2})([0-9]{2})00)?""")
        private val UNTIL_FIELD = Regex("""([0-9]{4})-([0-9]{2})-([0-9]{2})(?:T([0-9]{2}):([0-9]{2}))?""")
    }
}
