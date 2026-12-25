package nl.detussenpartij.tick.logic

import java.text.Normalizer

/**
 * The order of texts as the PWA has it from `Intl.Collator` and `localeCompare` (public/lists.js, public/calendar.js):
 * the order of ICU, which is the same for nl and en. Space comes before punctuation, punctuation before signs and
 * emoji, those before digits, digits before letters; "é" sorts with "e", "ß" with "ss", "ĳ" with "ij".
 *
 * Three levels, as in JavaScript:
 * - [compareBase]: `sensitivity: 'base'`. Only the letters count: "a", "A" and "á" are the same.
 * - [compareAccent]: `sensitivity: 'accent'`. Accents count too: "a" and "A" are the same, "a" and "á" are not.
 * - [compare]: `sensitivity: 'variant'`, which is what `a.localeCompare(b)` does. Capitals and other variants count
 *   too: "a" comes before "A".
 *
 * Nothing the JVM or Android has gives this order (`java.text.Collator` on a JVM skips spaces and hyphens), so the
 * weights are in [CollationTable], measured on `Intl.Collator` by tools/golden.mjs. The table knows Latin, Greek and
 * Cyrillic, punctuation, signs and emoji. A character outside it (Hebrew, Arabic, Chinese, Japanese, Korean, …) is NOT
 * as in the PWA: it sorts after everything in the table, by its place in Unicode, capitals as variants and accents as
 * accents. ICU has an order of its own for every writing; that is too much to carry here.
 *
 * Also not as in the PWA:
 * - The browser sorts in its own language when it is not nl or en (Swedish puts "ä" after "z"); here the order is
 *   always the one of nl and en.
 * - A text is first taken apart (NFD), so "é" as one character and as "e" with a loose accent are the same, as in ICU;
 *   for accents typed in an order no keyboard gives, ICU does not promise that and can differ.
 */
object Collation {
    /** `new Intl.Collator(locale, { sensitivity: 'base' }).compare(a, b)`: -1, 0 or 1. */
    fun compareBase(a: String, b: String): Int = compare(a, b, 1)

    /** `new Intl.Collator(locale, { sensitivity: 'accent' }).compare(a, b)`: -1, 0 or 1. */
    fun compareAccent(a: String, b: String): Int = compare(a, b, 2)

    /** `a.localeCompare(b)`: -1, 0 or 1. Two texts can be the same here and still differ ("a" with two accents that weigh the same). */
    fun compare(a: String, b: String): Int = compare(a, b, 3)

    // An element of a text is three weights: primary (the letter; 0 for an accent), secondary (the accent; 0 for a
    // letter) and tertiary (the variant). They are kept as three numbers after each other in one array.

    private fun compare(a: String, b: String, levels: Int): Int {
        val x = elements(a)
        val y = elements(b)
        for (level in 0 until levels) {
            val c = compareLevel(x, y, level)
            if (c != 0) return c
        }
        return 0
    }

    /** The weights of one level, first to last; the text that stops first comes first. On the first level accents are skipped. */
    private fun compareLevel(x: IntArray, y: IntArray, level: Int): Int {
        var i = level
        var j = level
        while (true) {
            if (level == 0) {
                while (i < x.size && x[i] == 0) i += 3
                while (j < y.size && y[j] == 0) j += 3
            }
            if (i >= x.size || j >= y.size) return (if (i < x.size) 1 else 0) - (if (j < y.size) 1 else 0)
            if (x[i] != y[j]) return if (x[i] < y[j]) -1 else 1
            i += 3
            j += 3
        }
    }

    private fun elements(text: String): IntArray {
        val s = if (Normalizer.isNormalized(text, Normalizer.Form.NFD)) text else Normalizer.normalize(text, Normalizer.Form.NFD)
        var out = IntArray(s.length * 3 + 3)
        var n = 0
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            var found: IntArray? = null
            // Two characters that count as one letter (й as и and a breve, "l·").
            if (i < s.length && cp in Table.firstOfTwo) {
                val next = s.codePointAt(i)
                found = Table.two[cp.toLong() shl 32 or next.toLong()]
                if (found != null) i += Character.charCount(next)
            }
            if (found == null) found = Table.one[cp] ?: unknown(cp)
            if (n + found.size > out.size) out = out.copyOf(maxOf(out.size * 2, n + found.size))
            found.copyInto(out, n)
            n += found.size
        }
        return if (n == out.size) out else out.copyOf(n)
    }

    /** A character the table does not have: after everything that it has, by its place in Unicode. */
    private fun unknown(cp: Int): IntArray = when (Character.getType(cp).toByte()) {
        Character.CONTROL, Character.FORMAT -> NOTHING
        Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK -> intArrayOf(0, OUTSIDE + cp, 0)
        else -> intArrayOf(OUTSIDE + Character.toLowerCase(cp), 0, if (Character.toLowerCase(cp) != cp) 1 else 0)
    }

    private val NOTHING = IntArray(0)

    /** Above every weight in the table. */
    private const val OUTSIDE = 0x200000

    /** [CollationTable] read once, on first use. */
    private object Table {
        val one = HashMap<Int, IntArray>(8192)
        val two = HashMap<Long, IntArray>()
        val firstOfTwo = HashSet<Int>()

        init {
            for (row in CollationTable.ROWS) {
                for (entry in row.split(' ')) {
                    val key = entry.substringBefore('=')
                    val value = entry.substringAfter('=')
                    if (".." in key) {
                        // A row of characters after each other: one element each, counting up, or none at all.
                        val first = key.substringBefore("..").toInt(16)
                        val last = key.substringAfter("..").toInt(16)
                        for (cp in first..last) one[cp] = if (value.isEmpty()) NOTHING else intArrayOf(value.toInt(36) + (cp - first), 0, 0)
                        continue
                    }
                    val elements = if (value.isEmpty()) NOTHING else value.split(',').flatMap(::element).toIntArray()
                    val cps = key.split('+').map { it.toInt(16) }
                    if (cps.size == 1) {
                        one[cps[0]] = elements
                    } else {
                        check(cps.size == 2) { "a letter of more than two characters: $key" }
                        two[cps[0].toLong() shl 32 or cps[1].toLong()] = elements
                        firstOfTwo += cps[0]
                    }
                }
            }
        }

        /** `<primary>` or `-<secondary>`, with `~<tertiary>` when that is not 0; numbers in base 36. */
        private fun element(text: String): List<Int> {
            val tertiary = if ('~' in text) text.substringAfter('~').toInt(36) else 0
            val weight = text.substringBefore('~')
            return if (weight.startsWith("-")) listOf(0, weight.substring(1).toInt(36), tertiary) else listOf(weight.toInt(36), 0, tertiary)
        }
    }
}
