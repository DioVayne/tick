package nl.detussenpartij.tick.logic

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * The few pieces of JavaScript's `Date`, `Number` and `String` that the rules in public/ lean on, with the same
 * corners, so that a port gives the answer of the JavaScript for every input and not only for the sensible ones.
 *
 * One rule for every port that has no place here: in a regular expression write `[0-9]`, never `\d`. In JavaScript and
 * on the JVM (where these tests run) `\d` is 0-9, but on Android it also takes the digits of other scripts, and
 * `toInt()` reads those as numbers: "٢" would be a valid interval on the phone and nowhere else.
 */
internal object Js {
    const val MINUTE_MS = 60_000L
    const val HOUR_MS = 3_600_000L
    const val DAY_MS = 86_400_000L

    /**
     * `Date.UTC(y, m - 1, d, h, mi)`: the moment of a date and time in UTC, in milliseconds. A number that is too large
     * or too small runs over (day 0 is the last day of the month before, day 32 of January is 1 February, month 13 is
     * January of the next year), and the years 0-99 mean 1900-1999.
     */
    fun utc(y: Int, m: Int, d: Int, h: Int = 0, mi: Int = 0): Long =
        LocalDateTime.of(if (y in 0..99) 1900 + y else y, 1, 1, 0, 0)
            .plusMonths(m - 1L).plusDays(d - 1L).plusHours(h.toLong()).plusMinutes(mi.toLong())
            .toEpochSecond(ZoneOffset.UTC) * 1000L

    /** The number of a day, counted from 1 January 1970 (`dayNum`). */
    fun dayNum(y: Int, m: Int, d: Int): Long = Math.floorDiv(utc(y, m, d), DAY_MS)

    /** The day in UTC of a moment in milliseconds (`new Date(ms)` and its `getUTC…`). */
    fun date(ms: Long): LocalDate = LocalDate.ofEpochDay(Math.floorDiv(ms, DAY_MS))

    /** How many days month [m] of year [y] has (`daysIn`); through [utc], so a year 0-99 is 1900-1999 here too. */
    fun daysIn(y: Int, m: Int): Int = date(utc(y, m + 1, 0)).dayOfMonth

    /** The weekday of a day number, 0 = Monday (`wdOf`). */
    fun weekday(dayNum: Long): Int = Math.floorMod(dayNum + 3, 7L).toInt()

    /** `String(n).padStart(width, '0')`. */
    fun pad(n: Int, width: Int = 2): String = n.toString().padStart(width, '0')

    /**
     * `String.prototype.trim`. Not Kotlin's `trim()`: JavaScript also takes off a byte order mark (U+FEFF) and leaves
     * the control characters U+001C to U+001F.
     */
    fun trim(s: String): String = s.trim(::isSpace)

    /** What `\s` matches in a JavaScript regular expression, and what [trim] takes off. */
    fun isSpace(c: Char): Boolean =
        c in '\u0009'..'\u000D' || c == ' ' || c == '\u00A0' || c == '\u1680' || c in '\u2000'..'\u200A' ||
            c == '\u2028' || c == '\u2029' || c == '\u202F' || c == '\u205F' || c == '\u3000' || c == '\uFEFF'

    /**
     * `/[\p{L}\p{N}]/u` for one code point: a letter or a number of any script. Given a `Char` code (half of a
     * character outside the first 65 536, as `s[i]` is in JavaScript) the answer is false, as it is there.
     */
    fun isWord(codePoint: Int): Boolean = when (Character.getType(codePoint).toByte()) {
        Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER, Character.MODIFIER_LETTER,
        Character.OTHER_LETTER, Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
        else -> false
    }

    /**
     * A regular expression written the way the modules in public/ write it, with JavaScript's meaning on every engine. The
     * engines read the same text differently (the JVM, where the tests run, and Android, which uses ICU): `\s` and
     * `\d` take other characters, `.` stops at other line ends, `$` also matches before a last line end on the JVM,
     * and "ignore case" pairs other letters. So the source is rewritten into a pattern that uses none of that:
     *
     * - `\s` becomes the list of JavaScript's white space, `\d` becomes `[0-9]`, `.` becomes "anything but \n, \r,
     *   U+2028 and U+2029";
     * - `^` and `$` become the very start and the very end of the text (no `m` flag);
     * - with [ignoreCase] (the flags `iu`) every letter becomes the set JavaScript pairs with it: its capital, and
     *   for k and s also the Kelvin sign (U+212A) and the long s (U+017F). Nothing else: the Turkish dotless i is
     *   not an i.
     *
     * Only what the ports use is known: groups `(…)`, `(?:…)`, `(?=…)`, `(?!…)`, `(?<=…)`, `(?<!…)`, classes,
     * quantifiers, `|`, the escapes `\s`, `\d`, `\p{…}` and an escaped punctuation mark. Anything else throws, so
     * that a new port finds out here and not on a phone.
     *
     * One thing JavaScript does that this cannot say in a pattern: with the `u` flag a lookbehind sees a whole
     * character outside the first 65 536 (two `Char`s); the JVM looks at the last half only. A port that needs that
     * checks the character before a match itself, with [isWord].
     */
    fun regex(source: String, ignoreCase: Boolean = false): Regex {
        val out = StringBuilder()
        var i = 0
        var classFrom = -1 // where the members of the class we are in begin, or -1 outside a class
        fun bad(): Nothing = throw IllegalArgumentException("Js.regex does not know what is at $i in: $source")
        while (i < source.length) {
            val c = source[i]
            val inClass = classFrom >= 0
            when {
                c == '\\' -> {
                    val e = source.getOrNull(i + 1) ?: bad()
                    when {
                        e == 's' -> out.append(if (inClass) SPACES else "[$SPACES]")
                        e == 'd' -> out.append(if (inClass) "0-9" else "[0-9]")
                        e == 'p' -> {
                            val end = source.indexOf('}', i)
                            if (source.getOrNull(i + 2) != '{' || end < 0) bad()
                            out.append(source, i, end + 1)
                            i = end - 1
                        }
                        e.code < 128 && !e.isLetterOrDigit() -> out.append(c).append(e)
                        else -> bad()
                    }
                    i++
                }
                inClass -> when {
                    c == ']' -> { if (i == classFrom) bad(); out.append(c); classFrom = -1 }
                    // A hyphen at the edge is a hyphen; ICU reads "--" and "&&" as set arithmetic, and "[" as a set inside.
                    c == '-' && (i == classFrom || source.getOrNull(i + 1) == ']') -> out.append("\\-")
                    c == '[' || c == '&' || c == '^' -> out.append('\\').append(c)
                    ignoreCase && c.isLetter() -> {
                        if (source.getOrNull(i + 1) == '-' && source.getOrNull(i + 2) != ']' || (source[i - 1] == '-' && i - 1 > classFrom)) bad() // a range of letters
                        out.append(pairs(c) ?: bad())
                    }
                    else -> out.append(c)
                }
                c == '[' -> {
                    out.append(c)
                    if (source.getOrNull(i + 1) == '^') { out.append('^'); i++ }
                    classFrom = i + 1
                }
                c == '.' -> out.append("[^\\n\\r\\u2028\\u2029]")
                c == '^' -> out.append("\\A")
                c == '$' -> out.append("\\z")
                c == '(' && source.getOrNull(i + 1) == '?' -> {
                    val kind = GROUPS.firstOrNull { source.startsWith(it, i) } ?: bad()
                    out.append(kind)
                    i += kind.length - 1
                }
                c == '{' -> {
                    val end = source.indexOf('}', i)
                    if (end < 0 || !isQuantifier(source.substring(i, end + 1))) bad()
                    out.append(source, i, end + 1)
                    i = end
                }
                // A closing brace on its own is a brace in JavaScript and on the JVM; Android's engine refuses it.
                c == '}' -> out.append("\\}")
                ignoreCase && c.isLetter() -> out.append('[').append(pairs(c) ?: bad()).append(']')
                else -> out.append(c)
            }
            i++
        }
        if (classFrom >= 0) bad()
        return Regex(out.toString())
    }

    /** The characters JavaScript's `iu` flags take for the letter [c], or null for a letter this does not know. */
    private fun pairs(c: Char): String? = when (val lower = c.lowercaseChar()) {
        'k' -> "kK\u212A"
        's' -> "sS\u017F"
        'é' -> "éÉ"
        in 'a'..'z' -> "$lower${lower.uppercaseChar()}"
        else -> null
    }

    /** JavaScript's `\s`, as the members of a character class. */
    private const val SPACES = "\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"
    private val GROUPS = listOf("(?:", "(?=", "(?!", "(?<=", "(?<!")

    /**
     * Is [s] a count in braces: `{2}`, `{2,}` or `{2,5}`? Read by hand: this object holds no pattern of its own, so
     * nothing a regular expression engine refuses can stop [pad], [trim] and the rest from working. (Android reads
     * patterns with another engine than the JVM the unit tests run on; `AndroidRegexTest` says what it refuses.)
     */
    private fun isQuantifier(s: String): Boolean {
        if (s.length < 3 || s.first() != '{' || s.last() != '}') return false
        val parts = s.substring(1, s.length - 1).split(',')
        return parts.size <= 2 && parts[0].isNotEmpty() && parts.all { part -> part.all { it in '0'..'9' } }
    }
}
