package nl.detussenpartij.tick.feature.settings

import android.content.Context
import android.content.res.Configuration
import nl.detussenpartij.tick.core.design.AppLanguage
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsSection
import java.text.Normalizer
import java.util.Locale

/**
 * One thing the search of Settings can find.
 *
 * @property id opens it (the argument of `Dest.SETTINGS`).
 * @property name what it is called, in the language of the app; [names] and [words] are its names and the everyday
 *   words for it in all languages the app has.
 * @property section null for a group itself.
 */
internal class SettingsEntry(val id: String, val name: String, val group: SettingsGroup, val section: SettingsSection?, names: List<String>, words: List<String>) {
    private val title = SettingsSearch.plain(name)
    private val other = (names + words).flatMap { SettingsSearch.plain(it).split(' ') }.filter { it.isNotEmpty() }

    /** 0: every word of [query] is in the name; 1: they are in the name or among the other words; null: not found. */
    fun rank(query: List<String>): Int? = when {
        query.all { it in title } -> 0
        query.all { q -> q in title || other.any { it.startsWith(q) } } -> 1
        else -> null
    }
}

/**
 * The search of Settings: on what is there now, so what this Tick or this build does not have is not found. A setting
 * is found by its name and by other words for it (`SettingsFind.words`), in both languages whatever the app is in,
 * with or without capitals and accents. What has the words in its name comes first.
 */
internal object SettingsSearch {
    /** Everything there is to find: each group, then each setting, in the order of the screens. [texts] reads a text in the language of the app and [every] in all of them. */
    fun entries(sections: List<SettingsSection>, text: (Int) -> String, every: (Int) -> List<String>): List<SettingsEntry> =
        SettingsBlocks.groups(sections).flatMap { group ->
            val title = SettingsBlocks.title(group)
            // A page with one setting may be called as its group; it is then found once.
            listOf(SettingsEntry(SettingsBlocks.arg(group), text(title), group, null, every(title), emptyList())) +
                SettingsBlocks.blocks(group, sections).flatMap { it.sections }.flatMap { section ->
                    section.finds.map { SettingsEntry(it.id, text(it.name), group, section, every(it.name), every(it.words)) }
                }
        }

    fun find(query: String, entries: List<SettingsEntry>): List<SettingsEntry> {
        val words = plain(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val ranked = entries.mapNotNull { entry -> entry.rank(words)?.let { it to entry } }
        return ranked.sortedBy { it.first }.map { it.second }
    }

    /** [text] as it is compared: small letters without accents and apostrophes ("agenda's" is "agendas"), anything else that is no letter or number a space. */
    fun plain(text: String): String = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(MARKS, "").replace(NO_LETTER, " ").trim()

    private val MARKS = Regex("[\\p{Mn}'’]")
    private val NO_LETTER = Regex("[^\\p{L}\\p{N}]+")

    /** Reads a text in every language the app has, whatever language it is in now. */
    fun everyLanguage(context: Context): (Int) -> List<String> {
        val all = AppLanguage.entries.mapNotNull { it.tag }.map { tag ->
            context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) })
        }
        return { id -> all.map { it.getString(id) } }
    }
}
