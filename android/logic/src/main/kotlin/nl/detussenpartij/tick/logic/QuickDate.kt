package nl.detussenpartij.tick.logic

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * A date and time in the title someone types ("call the dentist tomorrow 15:00"): a port of public/quickdate.js. The
 * add card shows what was found as a suggestion; the server reads spoken tasks with the same rules, and the Todoist
 * import its dates. Dutch and English always both work, whatever the language of the app.
 *
 * The JavaScript reads the time zone, the first day of the week and the default time from globals of repeat.js and
 * "now" from the clock; here [find] takes all four.
 *
 * The rules are the regular expressions of the JavaScript, letter for letter, read through [Js.regex] so that they
 * mean the same on the JVM and on Android. Their oddities are kept, because the server answers with the same code:
 *
 * - "half 1" is 00:30, and "om 3 uur" is 15:00 (1 to 6 o'clock without am/pm is the afternoon) but "om 7 uur" 07:00;
 * - "over 2 uur morgen" is tomorrow, and "over 2 uur" stays in the title: a moment from now only counts alone;
 * - a year of four digits is taken as it is ("1-1-0099" gives the value "99-01-01T09:00", which no field reads), and
 *   whether the day exists is asked of JavaScript's `Date.UTC`, where the years 0-99 are 1900-1999;
 * - a word written with the long s ("dinſdag", "2 weekſ") is found, because JavaScript pairs ſ with s when it ignores
 *   case, but then not recognised, because lower case ſ is not s: the weekday counts as "the day before Monday"
 *   (Sunday, or today when today is Sunday), the month is no month, and "weekſ" are days.
 */
object QuickDate {
    /**
     * What [find] found.
     *
     * @property value the moment as "YYYY-MM-DDTHH:MM" on the wall clock of the zone: the value of a date and time
     *   field. The year is written as it is, without leading zeros.
     * @property title the text without the words that were found.
     * @property match the words that were found, in lower case: to recognise a suggestion the user dismissed.
     */
    data class Found(val value: String, val title: String, val match: String) {
        /**
         * [value] as a moment, read the way a picked date and time is ([WallClock.fromWallInput]); null when the
         * year does not have four digits.
         */
        fun instant(zone: ZoneId): Instant? = WallClock.fromWallInput(value, zone)
    }

    /**
     * Looks for a moment in [text] (`findDate`); null when there is none.
     *
     * @param now the current moment; [zone] is Tick's time zone setting.
     * @param weekStart the setting "week starts on": where "next week" begins.
     * @param defaultTime the setting `reminderTime`: the time of a date without a time.
     */
    fun find(text: String, now: Instant, zone: ZoneId, weekStart: WeekStart = WeekStart.MON, defaultTime: LocalTime = DefaultTime.FALLBACK): Found? {
        val nowMs = now.toEpochMilli()
        val p = WallClock.parts(now, zone)
        val today = Day(p.year, p.monthValue, p.dayOfMonth)
        val hits = mutableListOf<Hit>()
        for (rule in RULES) {
            for (m in matches(text, rule.re)) {
                val what = rule.hit(Given(m, today, nowMs, weekStart)) ?: continue
                hits += Hit(m.range.first, m.range.last + 1, what)
            }
        }
        // When two hits overlap the earliest wins, and with the same start the longest ("over 2 uur" above "2 uur").
        val kept = mutableListOf<Hit>()
        for (h in hits.sortedWith(compareBy<Hit> { it.start }.thenByDescending { it.end })) {
            if (kept.none { k -> h.start < k.end && k.start < h.end }) kept += h
        }

        val both = kept.firstOrNull { it.what is Both }
        val date = kept.firstOrNull { it.what is OnDay }
        /** Is there nothing but spaces and commas between two hits? */
        fun next(a: Hit, b: Hit): Boolean {
            val from = minOf(a.end, b.end)
            val to = maxOf(a.start, b.start)
            return from >= to || text.substring(from, to).all { it == ',' || Js.isSpace(it) }
        }
        val time = kept.firstOrNull { val t = it.what; t is AtTime && (!t.weak || (date != null && next(date, it))) }

        val used: List<Hit>
        val value: String
        if (both != null && date == null && time == null) {
            val z = WallClock.parts(Instant.ofEpochMilli((both.what as Both).at), zone)
            used = listOf(both)
            value = "${z.year}-${Js.pad(z.monthValue)}-${Js.pad(z.dayOfMonth)}T${Js.pad(z.hour)}:${Js.pad(z.minute)}"
        } else if (date != null || time != null) {
            used = listOfNotNull(date, time)
            val onDay = date?.what as OnDay?
            val atTime = time?.what as AtTime?
            var day = onDay?.day ?: today
            var h = atTime?.h
            var mi = atTime?.mi ?: 0
            if (h != null && onDay?.evening == true && h < 12) {
                h += 12
            } else if (h != null && atTime?.pm == true) {
                h = guessPm(h)
            }
            if (h == null && onDay?.evening == true) { h = 20; mi = 0 }
            if (h == null) {
                h = defaultTime.hour
                mi = defaultTime.minute
                // Today without a time, and the default time has passed: the next full hour (like the date picker).
                val isToday = day.y == today.y && day.m == today.m && day.d == today.d
                if (isToday && h * 60 + mi <= p.hour * 60 + p.minute && p.hour < 23) { h = p.hour + 1; mi = 0 }
            } else if (date == null && h * 60 + mi <= p.hour * 60 + p.minute) {
                day = addDays(today, 1) // only a time, and it has passed today: tomorrow
            }
            value = "${day.y}-${Js.pad(day.m)}-${Js.pad(day.d)}T${Js.pad(h)}:${Js.pad(mi)}"
        } else {
            return null
        }

        val sorted = used.sortedBy { it.start }
        val rest = StringBuilder()
        var from = 0
        for (h in sorted) {
            rest.append(text, from, h.start).append(' ')
            from = h.end
        }
        rest.append(text, from, text.length)
        return Found(
            value = value,
            title = collapseSpaces(rest).trim { it in ",;:-" || Js.isSpace(it) },
            // Only letters the rules know, digits, marks and spaces can be in a hit, so lower case is the same everywhere.
            match = sorted.joinToString(" ") { Js.trim(text.substring(it.start, it.end)).lowercase() },
        )
    }

    private class Day(val y: Int, val m: Int, val d: Int)

    /** What a hit says: a moment from now, a day, or a time of the day. */
    private sealed interface What

    private class Both(val at: Long) : What

    /** [evening]: "vanavond", "tonight": 20:00 without a time, and a time before noon is in the evening. */
    private class OnDay(val day: Day, val evening: Boolean = false) : What

    /**
     * [weak]: only counts with "om"/"at" in front or right next to a date ("1500", "3 uur"). [pm]: hours without am or
     * pm, see [guessPm].
     */
    private class AtTime(val h: Int, val mi: Int, val weak: Boolean, val pm: Boolean) : What

    /** A piece of the text that was found: from [start] up to [end]. */
    private class Hit(val start: Int, val end: Int, val what: What)

    /** What a rule gets to make a hit of: the match, today and now, and where the week starts. */
    private class Given(val m: MatchResult, val today: Day, val now: Long, val weekStart: WeekStart) {
        /** Group [i] of the match, or null when it took no part (`m[i]`). */
        operator fun get(i: Int): String? = m.groups[i]?.value
        fun text(i: Int): String = checkNotNull(this[i])
        fun int(i: Int): Int = text(i).toInt()
    }

    /** A rule gives a hit for a match, or null: it looks like one but is not right, like 25:00. */
    private class Rule(source: String, val hit: (Given) -> What?) {
        /**
         * `re()` without its first part. "No letter or digit before" is checked in [matches]; "none after" is in the
         * pattern, because it decides how much the pattern takes ("12" of "123" is not a number).
         */
        val re: Regex = Js.regex("(?:$source)(?![\\p{L}\\p{N}])", ignoreCase = true)
    }

    /**
     * `text.matchAll(re)` for a rule: every match, from left to right, that does not start right after a letter or a
     * digit ("morgen" not in "goedemorgen"). The JavaScript says that with a lookbehind in the pattern; here it is
     * done by hand, so that a letter outside the first 65 536 characters counts on every engine.
     */
    private fun matches(text: String, re: Regex): List<MatchResult> {
        val out = mutableListOf<MatchResult>()
        var i = 0
        while (i < text.length) {
            val m = if (i > 0 && Js.isWord(text.codePointBefore(i))) null else re.matchAt(text, i)
            if (m != null && m.value.isNotEmpty()) {
                out += m
                i = m.range.last + 1
            } else {
                i += Character.charCount(text.codePointAt(i))
            }
        }
        return out
    }

    private val WEEKDAYS = listOf(
        listOf("maandag", "monday"), listOf("dinsdag", "tuesday"), listOf("woensdag", "wednesday"), listOf("donderdag", "thursday"),
        listOf("vrijdag", "friday"), listOf("zaterdag", "saturday"), listOf("zondag", "sunday"),
    )
    private val MONTHS = listOf(
        listOf("januari", "january", "jan"), listOf("februari", "february", "feb"), listOf("maart", "march", "mrt", "mar"), listOf("april", "apr"),
        listOf("mei", "may"), listOf("juni", "june", "jun"), listOf("juli", "july", "jul"), listOf("augustus", "august", "aug"),
        listOf("september", "sept", "sep"), listOf("oktober", "october", "okt", "oct"), listOf("november", "nov"), listOf("december", "dec"),
    )
    private val WD = WEEKDAYS.flatten().joinToString("|")
    private val MON = MONTHS.flatten().sortedByDescending { it.length }.joinToString("|")
    private const val NUM = "\\d{1,3}|een|één|a|an|twee|two|drie|three"
    private const val ON = "(?:(?:op|on)\\s+)?" // "op vrijdag", "on friday": the preposition goes too
    private const val AT = "(?:(om|at|@)\\s*)?" // "om 15:00", "at 3pm"
    private val NUMBERS = mapOf("een" to 1, "één" to 1, "a" to 1, "an" to 1, "twee" to 2, "two" to 2, "drie" to 3, "three" to 3)

    /** 0 = Monday; -1 for a word that is not a weekday in lower case (the long s, see the top). */
    private fun weekdayOf(word: String): Int = word.lowercase().let { w -> WEEKDAYS.indexOfFirst { w in it } }

    /** 1 to 12; 0 for a word that is not a month in lower case. */
    private fun monthOf(word: String): Int = word.lowercase().let { w -> MONTHS.indexOfFirst { w in it } } + 1

    private fun num(s: String): Int = NUMBERS[s.lowercase()] ?: s.toInt()

    private fun addDays(day: Day, n: Int): Day = Js.date(Js.utc(day.y, day.m, day.d + n)).let { Day(it.year, it.monthValue, it.dayOfMonth) }

    /** The weekday of a day, 0 = Monday. */
    private fun wdOf(day: Day): Int = Js.weekday(Js.dayNum(day.y, day.m, day.d))

    /** A day of the calendar that exists (no 31 February). */
    private fun real(y: Int, m: Int, d: Int): Boolean = m in 1..12 && d >= 1 && Js.date(Js.utc(y, m, d)).dayOfMonth == d

    /** A day and a month without a year: this year, or next year when that day has passed. */
    private fun dayMonth(today: Day, d: Int, m: Int, yearText: String?): Day? {
        var y = if (yearText != null) (if (yearText.length == 2) "20$yearText" else yearText).toInt() else today.y
        if (!real(y, m, d)) return null
        if (yearText == null && Js.utc(y, m, d) < Js.utc(today.y, today.m, today.d)) y += 1
        return if (real(y, m, d)) Day(y, m, d) else null
    }

    /** The start of next week (the first day of the week that is set), like the quick choice "Next week". */
    private fun nextWeek(today: Day, weekStart: WeekStart): Day =
        addDays(today, 7 - ((wdOf(today) - (weekStart.days.first().value - 1) + 7) % 7))

    /** The first [wd] after today (1 to 7 days on). */
    private fun nextWeekday(today: Day, wd: Int): Day = addDays(today, ((wd - wdOf(today) + 6) % 7) + 1)

    /** Hours without am or pm in "3 uur", "15u", "half 4": 1 to 6 is the afternoon. */
    private fun guessPm(h: Int): Int = if (h in 1..6) h + 12 else h

    /** The hour of "3pm" or "12 a.m."; -1 when it is not an hour of a 12-hour clock. Without [suffix] the hour itself. */
    private fun ampm(h: Int, suffix: String?): Int {
        if (suffix == null) return h
        if (h < 1 || h > 12) return -1
        return if (suffix[0] == 'p' || suffix[0] == 'P') (h % 12) + 12 else h % 12
    }

    private fun clock(h: Int, mi: Int, weak: Boolean, pm: Boolean = false): What? =
        if (h in 0..23 && mi in 0..59) AtTime(h, mi, weak, pm) else null

    /** `s.replace(/\s+/g, ' ')`. */
    private fun collapseSpaces(s: CharSequence): String {
        val out = StringBuilder(s.length)
        var space = false
        for (c in s) {
            if (!Js.isSpace(c)) out.append(c) else if (!space) out.append(' ')
            space = Js.isSpace(c)
        }
        return out.toString()
    }

    /** The rules, in the order of the JavaScript: with the same piece of text the first one wins. */
    private val RULES = listOf(
        // From now: "over 2 uur", "in 20 minutes", "over een kwartier", "over een half uur".
        Rule("(?:over|in)\\s+($NUM)\\s+(half\\s+)?(uur|uren|hours?|minuten|minuut|minutes?|min|kwartier)") { g ->
            val unit = g.text(3).lowercase()
            val perUnit = if (unit == "kwartier") 15 else if (unit.startsWith("uur") || unit.startsWith("uren") || unit.startsWith("hour")) 60 else 1
            // Counted in half minutes, so that "3 half minuten" is a whole number.
            val halves = num(g.text(1)) * (if (g[2] != null) 1 else 2) * perUnit
            if (halves > 0 && halves <= 2 * 60 * 24 * 7) Both(g.now + halves * 30_000L) else null
        },
        Rule("over\\s+een\\s+half\\s+uur|in\\s+half\\s+an\\s+hour") { g -> Both(g.now + 30 * Js.MINUTE_MS) },
        // In days, weeks or months: "over 3 dagen", "in a week", "over twee weken".
        Rule("(?:over|in)\\s+($NUM)\\s+(dagen|dag|days?|weken|week|weeks|maanden|maand|months?)") { g ->
            val n = num(g.text(1))
            val unit = g.text(2).lowercase()
            val today = g.today
            if (n !in 1..366) {
                null
            } else if (unit.startsWith("maand") || unit.startsWith("month")) {
                val t = Js.date(Js.utc(today.y, today.m + n, 1))
                OnDay(Day(t.year, t.monthValue, minOf(today.d, Js.daysIn(t.year, t.monthValue))))
            } else {
                OnDay(addDays(today, if (unit == "week" || unit == "weken" || unit == "weeks") n * 7 else n))
            }
        },
        Rule("overmorgen|(?:the\\s+)?day\\s+after\\s+tomorrow") { g -> OnDay(addDays(g.today, 2)) },
        Rule("vandaag|today") { g -> OnDay(g.today) },
        Rule("vanavond|tonight") { g -> OnDay(g.today, evening = true) },
        Rule("morgen|tomorrow") { g -> OnDay(addDays(g.today, 1)) },
        // "volgende week vrijdag", "next week friday": that day in the week after this one.
        Rule("(?:volgende|next)\\s+week\\s+(?:op\\s+|on\\s+)?($WD)") { g ->
            val start = nextWeek(g.today, g.weekStart)
            OnDay(addDays(start, (weekdayOf(g.text(1)) - wdOf(start) + 7) % 7))
        },
        Rule("volgende\\s+week|next\\s+week") { g -> OnDay(nextWeek(g.today, g.weekStart)) },
        Rule("$ON(?:(?:volgende|komende|aanstaande|next|this)\\s+)?($WD)") { g -> OnDay(nextWeekday(g.today, weekdayOf(g.text(1)))) },
        // "24 nov", "24 november 2027", "1e mei", "nov 24", "November 24th, 2027".
        Rule("$ON(\\d{1,2})(?:e|ste|st|nd|rd|th)?\\s+($MON)\\.?(?:\\s+(\\d{4}))?") { g ->
            dayMonth(g.today, g.int(1), monthOf(g.text(2)), g[3])?.let { OnDay(it) }
        },
        Rule("$ON($MON)\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?(?:,?\\s+(\\d{4}))?") { g ->
            dayMonth(g.today, g.int(2), monthOf(g.text(1)), g[3])?.let { OnDay(it) }
        },
        // "24-11", "24/11/2027": the day first, then the month.
        Rule("$ON(\\d{1,2})[-/](\\d{1,2})(?:[-/](\\d{4}|\\d{2}))?") { g ->
            dayMonth(g.today, g.int(1), g.int(2), g[3])?.let { OnDay(it) }
        },
        // Times. "15:00", "3:30pm", "3pm" are always a time; the others only with "om"/"at" or next to a date.
        Rule("$AT(\\d{1,2}):(\\d{2})(?:\\s*([ap]\\.?m\\.?))?") { g -> clock(ampm(g.int(2), g[4]), g.int(3), weak = false) },
        Rule("$AT(\\d{1,2})\\s*([ap]\\.?m\\.?)") { g -> clock(ampm(g.int(2), g[3]), 0, weak = false) },
        Rule("$AT(\\d{1,2})\\.(\\d{2})") { g -> clock(g.int(2), g.int(3), weak = g[1] == null) },
        Rule("$AT(\\d{2})(\\d{2})") { g -> clock(g.int(2), g.int(3), weak = g[1] == null) },
        Rule("$AT(\\d{1,2})\\s*(?:uur|u)") { g -> clock(g.int(2), 0, weak = g[1] == null, pm = true) },
        // "half 1" is 12:30, not 00:30; "half 0" is no time.
        Rule("${AT}half\\s+(\\d{1,2})") { g -> clock(if (g.int(2) == 1) 12 else g.int(2) - 1, 30, weak = g[1] == null, pm = true) },
    )
}
