package nl.detussenpartij.tick.logic

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** A rule has no next time within the 1000 periods the engine looks ahead; see [Repeat.nextOccurrence]. */
class NoOccurrenceException(rule: String) : IllegalStateException("no next occurrence found for rule: $rule")

/**
 * The repeat engine: a port of public/repeat.js (`nextOccurrence`, `occurrencesBetween`, `quickRules`, `buildRule`,
 * `customState`, `describeRule`). The server (src/repeat.ts, src/lapse.ts) and the PWA calculate with the
 * JavaScript; the app must find the same moments, also on the nights the clock changes.
 *
 * A rule counts on the wall clock of Tick's time zone: 10:00 stays 10:00 across summer and winter time. The
 * JavaScript keeps that zone in a global (`setTimeZone`); here every function takes it, and "now" never comes from
 * a clock: pass the moment in. Moments are read to the millisecond, as in JavaScript.
 */
object Repeat {
    /**
     * The first time of the rule that falls on or after [start] and strictly later than [after] (`nextOccurrence`);
     * null when it would fall after the end of the rule (UNTIL): the series is done.
     *
     * [start] counts from its whole minute, so a start with seconds does not skip its own first time. Per hour and
     * minute the steps are fixed in real time from the start; per day, week, month and year the wall-clock time of the
     * start is kept. The 31st, and 29 February, take the last day of a shorter month.
     *
     * Throws [InvalidRepeatRule] when [rule] is not a rule, and [NoOccurrenceException] in the case below.
     *
     * Copied from the JavaScript on purpose: a week is counted as a fraction (days / 7) in a floating-point number,
     * which loses its last bits where the week number passes a power of two: 2048 (April 2009) and 4096 (July
     * 2048). A weekly rule whose start lies before such a point finds no next time after it and throws. The same
     * numbers are used here, so the app and the server stop at the same rule; the fixtures hold these cases.
     */
    fun nextOccurrence(rule: String, start: Instant, after: Instant, zone: ZoneId): Instant? =
        next(RepeatRule.parse(rule), rule, start.toEpochMilli(), after.toEpochMilli(), zone)?.let(Instant::ofEpochMilli)

    /** [nextOccurrence] for a rule that is already read. */
    fun nextOccurrence(rule: RepeatRule, start: Instant, after: Instant, zone: ZoneId): Instant? =
        next(rule, rule.format(), start.toEpochMilli(), after.toEpochMilli(), zone)?.let(Instant::ofEpochMilli)

    /**
     * Every time of the rule from [from] up to but not including [to], at most [cap] of them (`occurrencesBetween`).
     * A text that is not a rule, and a rule that finds no next time, give what was found so far and no error.
     */
    fun occurrencesBetween(rule: String, start: Instant, from: Instant, to: Instant, zone: ZoneId, cap: Int = 400): List<Instant> {
        val out = mutableListOf<Instant>()
        val r = try { RepeatRule.parse(rule) } catch (_: InvalidRepeatRule) { return out }
        val startMs = start.toEpochMilli()
        val toMs = to.toEpochMilli()
        var after = from.toEpochMilli() - 1
        while (out.size < cap) {
            val ms = try { next(r, rule, startMs, after, zone) } catch (_: NoOccurrenceException) { null } ?: break
            if (ms >= toMs) break
            out += Instant.ofEpochMilli(ms)
            after = ms
        }
        return out
    }

    /**
     * The quick choices of the repeat picker (`quickRules`), without "Does not repeat" and "Custom…", by the wall
     * clock of [start]: every day, every week and every 2 weeks on its weekday, every month on its day and on its
     * weekday of the month (from the 29th "the last": there is no 5th every month), every year on its date.
     */
    fun quickRules(start: Instant, zone: ZoneId): List<QuickRule> {
        val s = WallClock.parts(start, zone)
        val day = s.dayOfWeek
        val code = RepeatRule.code(day)
        val nth = nthOfMonth(s)
        return listOf(
            QuickRule("FREQ=DAILY", Rhythm.Days(1)),
            QuickRule("FREQ=WEEKLY;BYDAY=$code", Rhythm.Weeks(1, listOf(day))),
            QuickRule("FREQ=WEEKLY;INTERVAL=2;BYDAY=$code", Rhythm.Weeks(2, listOf(day))),
            QuickRule("FREQ=MONTHLY;BYMONTHDAY=${s.dayOfMonth}", Rhythm.MonthsOnDay(1, s.dayOfMonth)),
            QuickRule("FREQ=MONTHLY;BYDAY=$nth$code", Rhythm.MonthsOnWeekday(1, nth, day)),
            QuickRule("FREQ=YEARLY", Rhythm.Years(1, s.dayOfMonth, s.monthValue)),
        )
    }

    /**
     * The rule of the choices in the "Custom…" panel (`buildRule`), by the wall clock of [start]. The interval is
     * kept between 1 and 99; a week without days takes the weekday of the start.
     */
    fun buildRule(choice: CustomRepeat, start: Instant, zone: ZoneId): String {
        val s = WallClock.parts(start, zone)
        val interval = choice.interval.coerceIn(1, 99)
        val freq = choice.unit.freq
        val rule = when (choice.unit) {
            RepeatUnit.WEEK -> RepeatRule(freq, interval, byDay = choice.days.ifEmpty { listOf(s.dayOfWeek) }.distinct().map { ByDay(it) })
            RepeatUnit.MONTH ->
                if (choice.monthMode == MonthMode.WEEKDAY) RepeatRule(freq, interval, byDay = listOf(ByDay(s.dayOfWeek, nthOfMonth(s))))
                else RepeatRule(freq, interval, byMonthDay = s.dayOfMonth)
            else -> RepeatRule(freq, interval)
        }
        return RepeatRule.normalize(rule.format())
    }

    /**
     * Where the "Custom…" panel starts (`customState`): the choices of the current rule, and without a rule (or with
     * a text that is not one) every week on the weekday of [start].
     */
    fun customState(rule: String?, start: Instant, zone: ZoneId): CustomRepeat {
        val s = WallClock.parts(start, zone)
        val base = CustomRepeat(1, RepeatUnit.WEEK, listOf(s.dayOfWeek), MonthMode.DAY)
        if (rule.isNullOrEmpty()) return base
        val r = try { RepeatRule.parse(rule) } catch (_: InvalidRepeatRule) { return base }
        return CustomRepeat(
            interval = r.interval,
            unit = RepeatUnit.of(r.freq),
            days = if (r.freq == Freq.WEEKLY && r.byDay.isNotEmpty()) r.byDay.map { it.weekday } else listOf(s.dayOfWeek),
            monthMode = if (r.freq == Freq.MONTHLY && r.byDay.isNotEmpty()) MonthMode.WEEKDAY else MonthMode.DAY,
        )
    }

    /**
     * What the short text of a rule is made of (`describeRule`, without the words; see [Rhythm]): what the rule does
     * not say itself comes from the wall clock of [start] (the weekday of a weekly rule without days, the day of a
     * monthly rule without one, the date of a yearly rule). Throws [InvalidRepeatRule].
     */
    fun describe(rule: String, start: Instant, zone: ZoneId): RuleText {
        val r = RepeatRule.parse(rule)
        val s = WallClock.parts(start, zone)
        val i = r.interval
        val weekdayOfMonth = r.byDay.firstOrNull()
        val rhythm = when (r.freq) {
            Freq.MINUTELY -> Rhythm.Minutes(i)
            Freq.HOURLY -> Rhythm.Hours(i)
            Freq.DAILY -> Rhythm.Days(i)
            Freq.WEEKLY -> Rhythm.Weeks(i, r.byDay.map { it.weekday }.ifEmpty { listOf(s.dayOfWeek) })
            Freq.MONTHLY ->
                if (weekdayOfMonth != null) Rhythm.MonthsOnWeekday(i, checkNotNull(weekdayOfMonth.nth), weekdayOfMonth.weekday)
                else Rhythm.MonthsOnDay(i, r.byMonthDay ?: s.dayOfMonth)
            Freq.YEARLY -> Rhythm.Years(i, s.dayOfMonth, s.monthValue)
        }
        return RuleText(rhythm, r.until)
    }

    /** Which weekday of its month the day of [s] is: 1 to 4, and from the 29th -1, the last. */
    private fun nthOfMonth(s: LocalDateTime): Int = if (s.dayOfMonth > 28) -1 else (s.dayOfMonth + 6) / 7

    // ── The engine, in the numbers of the JavaScript: moments in milliseconds, days as day numbers since 1970. ──

    /**
     * `nextOccurrence`. Period indexes and day numbers are [Double]s, as every number is in JavaScript: for a week the
     * index is a fraction (see [nextOccurrence]), and the arithmetic has to round the same way.
     */
    private fun next(r: RepeatRule, text: String, startAt: Long, afterMs: Long, zone: ZoneId): Long? {
        // To the whole minute: a start with seconds (through the API, say) would otherwise skip its first time.
        val startMs = Math.floorDiv(startAt, Js.MINUTE_MS) * Js.MINUTE_MS
        val until = r.until
        val step = r.freq.stepMs
        if (step != null) {
            // Per hour or minute: fixed steps in real time from the start, also across summer and winter time.
            val every = step * r.interval
            val k = if (afterMs < startMs) 0L else (afterMs - startMs) / every + 1
            val ms = startMs + k * every
            if (until != null) {
                val p = parts(ms, zone)
                if (Js.dayNum(p.year, p.monthValue, p.dayOfMonth) > dayNum(until)) return null
                if (ms > untilMs(until, zone)) return null
            }
            return ms
        }
        val s = parts(startMs, zone)
        val startIdx = periodIndex(r.freq, s)
        val first = periodIndex(r.freq, parts(maxOf(startMs, afterMs), zone))
        val last = if (until != null) dayNum(until).toDouble() else Double.POSITIVE_INFINITY
        for (i in 0 until 1000) {
            val idx = first + i
            if ((idx - startIdx) % r.interval != 0.0) continue
            for (dn in candidates(r, idx, s).sorted()) {
                if (dn > last) return null
                val c = Js.date((dn * Js.DAY_MS).toLong())
                val ms = WallClock.fromGuess(Js.utc(c.year, c.monthValue, c.dayOfMonth, s.hour, s.minute), zone)
                if (until != null && ms > untilMs(until, zone)) return null
                if (ms >= startMs && ms > afterMs) return ms
            }
        }
        throw NoOccurrenceException(text)
    }

    private fun parts(ms: Long, zone: ZoneId): LocalDateTime = WallClock.parts(Instant.ofEpochMilli(ms), zone)

    /** 0 = Monday, as in the JavaScript. */
    private fun wd(day: DayOfWeek): Int = day.value - 1

    private fun dayNum(until: Until): Long = Js.dayNum(until.day.year, until.day.monthValue, until.day.dayOfMonth)

    /** The last moment an end with a time allows (through that minute); without a time there is no limit within the day. */
    private fun untilMs(until: Until, zone: ZoneId): Long {
        val time = until.time ?: return Long.MAX_VALUE
        return WallClock.fromGuess(Js.utc(until.day.year, until.day.monthValue, until.day.dayOfMonth, time.hour, time.minute), zone) + 59_999
    }

    /** The index of the period (day, week from Monday, month, year) a wall-clock date falls in (`periodIndex`). */
    private fun periodIndex(freq: Freq, p: LocalDateTime): Double {
        val day = Js.dayNum(p.year, p.monthValue, p.dayOfMonth)
        return when (freq) {
            Freq.DAILY -> day.toDouble()
            Freq.WEEKLY -> (day - wd(p.dayOfWeek)) / 7.0 // a fraction: day 0 was a Thursday, so a Monday is never a multiple of 7
            Freq.MONTHLY -> (p.year * 12 + p.monthValue - 1).toDouble()
            else -> p.year.toDouble()
        }
    }

    /** The candidate days (day numbers) of a period (`candidates`); [s] is the wall clock of the start. */
    private fun candidates(rule: RepeatRule, idx: Double, s: LocalDateTime): List<Double> = when (rule.freq) {
        Freq.DAILY -> listOf(idx)
        Freq.WEEKLY -> rule.byDay.map { wd(it.weekday) }.ifEmpty { listOf(wd(s.dayOfWeek)) }.map { idx * 7 + it }
        Freq.MONTHLY -> {
            val month = idx.toLong()
            val y = Math.floorDiv(month, 12L).toInt()
            val m = (month % 12).toInt() + 1
            val dim = Js.daysIn(y, m)
            val by = rule.byDay.firstOrNull()
            if (by != null) {
                val first = 1 + (wd(by.weekday) - Js.weekday(Js.dayNum(y, m, 1)) + 7) % 7
                // Without a number (only in a rule built by hand) JavaScript counts null as 0.
                val d = if (by.nth == -1) first + 7 * ((dim - first) / 7) else first + 7 * ((by.nth ?: 0) - 1)
                if (d <= dim) listOf(Js.dayNum(y, m, d).toDouble()) else emptyList()
            } else {
                listOf(Js.dayNum(y, m, minOf(rule.byMonthDay ?: s.dayOfMonth, dim)).toDouble())
            }
        }
        else -> {
            val y = idx.toInt()
            listOf(Js.dayNum(y, s.monthValue, minOf(s.dayOfMonth, Js.daysIn(y, s.monthValue))).toDouble())
        }
    }
}
