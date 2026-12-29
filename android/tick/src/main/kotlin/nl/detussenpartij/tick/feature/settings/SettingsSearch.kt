package nl.detussenpartij.tick.feature.settings

import android.content.Context
import android.content.res.Configuration
import androidx.annotation.StringRes
import java.text.Normalizer
import java.util.Locale
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.AppLanguage
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection

/**
 * One thing the search of Settings can find.
 *
 * @property id opens it (the argument of `Dest.SETTINGS`).
 * @property name what it is called, in the language of the app.
 * @property section null for a group itself.
 * @property under where it is, for the second line.
 * @param others its names and the everyday words for it in all languages the app has, those of the app first: what it
 *   was found by is shown in the words of the person if it can.
 */
internal class SettingsEntry(
    val id: String,
    val name: String,
    val group: SettingsGroup,
    val section: SettingsSection?,
    @param:StringRes val under: Int,
    others: List<String>,
) {
    private val title = PlainText(name)
    // "Back-up" is two words to compare, and is shown as the one it is.
    private val words = others.flatMap { it.split(' ') }.flatMap { word -> SettingsSearch.plain(word).split(' ').map { Word(word.trim(',', '.', '?').lowercase(), it) } }.filter { it.plain.isNotEmpty() }.distinctBy { it.plain }

    private class Word(val shown: String, val plain: String)

    /**
     * How well the words of [query] fit: 0, all of them are in the name; 1, in the name or among the other words;
     * 2, the same with a typing mistake in one or more of them. Null: not found.
     */
    fun match(query: List<String>): SettingsHit? {
        val marks = ArrayList<IntRange>()
        val because = ArrayList<String>()
        var rank = 0
        for (q in query) {
            val inTitle = title.find(q)
            if (inTitle != null) {
                marks += inTitle
                continue
            }
            val other = words.firstOrNull { it.plain.startsWith(q) }
            if (other != null) {
                rank = maxOf(rank, 1)
                because += other.shown
                continue
            }
            if (q.length < SettingsSearch.TYPO_FROM) return null
            rank = 2
            val almost = title.almost(q)
            if (almost != null) marks += almost else because += (words.firstOrNull { SettingsSearch.almost(q, it.plain) } ?: return null).shown
        }
        return SettingsHit(this, rank, marks, because.distinct().joinToString(" ").ifEmpty { null })
    }
}

/**
 * Something the search found.
 *
 * @property marks the parts of the name that were found, to point out.
 * @property because the other word it was found by, when the name does not say why it is here ("night" for Theme).
 */
internal class SettingsHit(val entry: SettingsEntry, val rank: Int, val marks: List<IntRange>, val because: String?)

/** A name as it is compared ([SettingsSearch.plain]), that still knows where each letter stood. */
private class PlainText(text: String) {
    private val at = ArrayList<Int>()
    private val plain: String = buildString {
        text.forEachIndexed { i, char ->
            val letter = SettingsSearch.plain(char.toString())
            // An apostrophe is no letter and no space either.
            val put = letter.ifEmpty { if (char == '\'' || char == '’') "" else " " }
            put.forEach { _ -> at += i }
            append(put)
        }
    }

    private fun range(from: Int, length: Int) = at[from]..at[from + length - 1]

    /** [query], at the start of a word if it is there and else anywhere. */
    fun find(query: String): IntRange? {
        val start = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(query)).find(plain)?.range?.first ?: plain.indexOf(query)
        return if (start < 0) null else range(start, query.length)
    }

    /** The word that is [query] but for one typing mistake. */
    fun almost(query: String): IntRange? = WORD.findAll(plain).firstOrNull { SettingsSearch.almost(query, it.value) }?.let { range(it.range.first, it.value.length) }

    private companion object {
        val WORD = Regex("[\\p{L}\\p{N}]+")
    }
}

/**
 * A feature the user switched off here: its settings are gone, but the search still finds its switch.
 *
 * @property name what it is called at its switch, in the language of the app; [names]: in all of them.
 * @property words the texts with the names and the everyday words of the settings it brings when it is on.
 */
internal data class SwitchedOff(val id: String, val name: String, val names: List<String>, val words: List<Int>)

/**
 * The search of Settings: on what is there now, so what this Tick or this build does not have is not found; of a feature
 * that is only switched off its switch is found ([SwitchedOff]). A setting is found by its name and by other words for
 * it (`SettingsFind.words`), in both languages whatever the app is in, with or without capitals and accents. What has
 * the words in its name comes first, what is found with one typing mistake last.
 */
internal object SettingsSearch {
    /** From this many letters a word may have one typing mistake: in a shorter one it would be another word. */
    const val TYPO_FROM = 5

    /**
     * Everything there is to find: each group, then each setting, in the order of the pages, and last the switches of
     * the features that are [off]; one with a switch on its page is found there, once, by the words of what it hides.
     * [text] reads a text in the language of the app and [every] in all of them.
     */
    fun entries(sections: List<SettingsSection>, off: List<SwitchedOff>, text: (Int) -> String, every: (Int) -> List<String>): List<SettingsEntry> {
        fun all(vararg ids: Int): List<String> = ids.map(text) + ids.flatMap { every(it) }
        val there = SettingsBlocks.groups(sections).flatMap { group ->
            val look = SettingsBlocks.look(group)
            val inIt = listOfNotNull(SettingsBlocks.top(group, sections)) + SettingsBlocks.blocks(group, sections).flatMap { it.sections } + listOfNotNull(SettingsBlocks.foot(group, sections))
            // A setting may be called as its group ("Help"); the two would look the same, so there is one, with the words of both.
            val name = text(look.title)
            val whole = all(*listOfNotNull(look.title, look.was).toIntArray())
            val settings = inIt.flatMap { section ->
                val hides = off.firstOrNull { it.id == section.id && section.isMaster }
                section.finds.map {
                    val words = all(it.name, it.words, *hides?.words.orEmpty().toIntArray()) + hides?.names.orEmpty()
                    SettingsEntry(it.id, text(it.name), group, section, look.title, if (text(it.name) == name) words + whole else words)
                }
            }
            if (settings.any { it.name == name }) settings else listOf(SettingsEntry(SettingsBlocks.arg(group), name, group, null, R.string.set_title, whole)) + settings
        }
        val switches = sections.firstOrNull { it.id == OwnSettings.FEATURES } ?: return there
        return there + off.filter { o -> sections.none { it.id == o.id && it.isMaster } }.map {
            SettingsEntry(SettingsBlocks.featureArg(it.id), it.name, switches.group, switches, switches.title, it.names + all(*it.words.toIntArray()))
        }
    }

    fun find(query: String, entries: List<SettingsEntry>): List<SettingsHit> {
        val words = plain(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return entries.mapNotNull { it.match(words) }.sortedBy { it.rank }
    }

    /**
     * Is [typed] the [word], or its beginning, but for one typing mistake: a letter too many, too few, another one, or
     * two that changed places?
     */
    fun almost(typed: String, word: String): Boolean {
        if (typed.length < TYPO_FROM || word.length < TYPO_FROM - 1) return false
        return (typed.length - 1..typed.length + 1).any { n -> n <= word.length && oneOff(typed, word.substring(0, n)) }
    }

    private fun oneOff(a: String, b: String): Boolean {
        val start = a.commonPrefixWith(b).length
        val end = a.substring(start).commonSuffixWith(b.substring(start)).length
        val left = a.substring(start, a.length - end)
        val right = b.substring(start, b.length - end)
        return (left.length <= 1 && right.length <= 1) || (left.length == 2 && left == right.reversed())
    }

    /** [text] as it is compared: small letters without accents and apostrophes ("agenda's" is "agendas"), anything else that is no letter or number a space. */
    fun plain(text: String): String = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(MARKS, "").replace(NO_LETTER, " ").trim()

    private val MARKS = Regex("[\\p{Mn}'’]")
    private val NO_LETTER = Regex("[^\\p{L}\\p{N}]+")

    /** Reads a text in every language the app has, whatever language it is in now. */
    fun everyLanguage(context: Context): (Int) -> List<String> {
        val all = languages(context)
        return { id -> all.map { it.getString(id) } }
    }

    /** [context] once for every language the app has. */
    fun languages(context: Context): List<Context> = AppLanguage.entries.mapNotNull { it.tag }.map { tag ->
        context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) })
    }
}
