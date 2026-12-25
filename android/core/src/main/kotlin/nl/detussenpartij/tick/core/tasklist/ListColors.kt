package nl.detussenpartij.tick.core.tasklist

import nl.detussenpartij.tick.core.model.Task
import java.text.Collator
import java.util.Locale

/**
 * The colour of a list (`listColor` in public/lists.js). Lists have no colour of their own: the name picks one from a
 * fixed row around the colour wheel. When another list already has it, it moves on to a free one (5 steps on, far from
 * its neighbours), so two lists only share a colour when there are more lists than colours. Inbox has none (grey).
 */
object ListColors {
    /** The colours as 0xAARRGGBB, readable on light and dark. */
    val COLORS = longArrayOf(
        0xFFE5484D, 0xFFF76B15, 0xFFE8A317, 0xFFD9C62B, 0xFF8BC34A, 0xFF2E9D4F, 0xFF12A594,
        0xFF00B8D9, 0xFF378ADD, 0xFF5B5BD6, 0xFFA36BF0, 0xFFD6409F, 0xFFF49AC1, 0xFFA1745A,
    )
    private const val STEP = 5 // shares nothing with 14, so every colour gets its turn

    /** The place in [COLORS] the name itself points to. */
    fun slotOf(name: String): Int {
        var h = 0u
        val text = name.trim().lowercase()
        var i = 0
        while (i < text.length) {
            val c = text.codePointAt(i)
            h = h * 31u + c.toUInt()
            i += Character.charCount(c)
        }
        return (h % COLORS.size.toUInt()).toInt()
    }

    /** The colour of every list in [names]; all lists together decide who gets which (sorted by name, so always the same). */
    fun map(names: Collection<String>): Map<String, Long> {
        // By name without regard to capitals and accents, as `byName` in lists.js; equal names by their characters.
        val collator = Collator.getInstance(Locale.ROOT).apply { strength = Collator.PRIMARY }
        val own = names.filter { it.trim() != Task.INBOX }.distinct().sortedWith { a, b -> collator.compare(a, b).takeIf { it != 0 } ?: a.compareTo(b) }
        val map = LinkedHashMap<String, Long>()
        var used = HashSet<Int>()
        for (name in own) {
            if (used.size == COLORS.size) used = HashSet() // more lists than colours: round again
            var slot = slotOf(name)
            while (slot in used) slot = (slot + STEP) % COLORS.size
            used += slot
            map[name] = COLORS[slot]
        }
        return map
    }

    /** The colour of [name] given all list names; null for Inbox. */
    fun of(name: String, names: Collection<String>): Long? {
        if (name.trim() == Task.INBOX) return null
        return map(if (name in names) names else names + name)[name] ?: COLORS[slotOf(name)]
    }
}
