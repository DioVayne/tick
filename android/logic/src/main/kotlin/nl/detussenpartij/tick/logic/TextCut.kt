package nl.detussenpartij.tick.logic

import java.text.BreakIterator
import java.util.Locale

/**
 * Shortening a text on whole characters, as a person sees them: never half an emoji (two units in a Kotlin or Java
 * text), and never an emoji without its colour, its accent or the rest of its family (several characters joined into
 * one). Everything that makes a text shorter by itself goes through here; what Compose or Android ends in "…" is
 * whole already.
 *
 * Lengths count as `String.length` does, which is also how the server and the web app count.
 */
object TextCut {
    /** The first [max] of [text], or a little less when that would end in the middle of a character. */
    @JvmStatic
    fun to(text: String, max: Int): String = text.substring(0, end(text, max))

    /** Where to cut [text] so that at most [max] is left and the last character is whole. */
    @JvmStatic
    fun end(text: String, max: Int): Int {
        if (max >= text.length) return text.length
        if (max <= 0) return 0
        if (plain(text, max)) return max
        val characters = characters(text)
        return if (characters.isBoundary(max)) max else characters.preceding(max).coerceAtLeast(0)
    }

    /** Where the character of [text] that starts at [from] ends: `from + 1` for a plain letter, more for an emoji. */
    @JvmStatic
    fun next(text: String, from: Int): Int {
        if (from + 1 >= text.length) return text.length
        if (plain(text, from + 1)) return from + 1
        return characters(text).following(from).let { if (it == BreakIterator.DONE) text.length else it }
    }

    /** Between two plain letters there is always a boundary: most texts need no look at the rules (the week grid cuts while it draws). */
    private fun plain(text: String, at: Int): Boolean = text[at - 1].code in 0x20 until COMBINING && text[at].code in 0x20 until COMBINING

    private fun characters(text: String): BreakIterator = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(text) }

    /** From here on (U+0300) a character can belong to the one before it. */
    private const val COMBINING = 0x300
}
