package nl.detussenpartij.tick.core.news

import androidx.annotation.StringRes
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/**
 * One sentence of "What's new".
 *
 * @property text the sentence, a text of the app.
 * @property flag the setting of the server the sentence needs (`calendarFeeds`), or null: it is for everybody.
 */
class NewsItem(@param:StringRes val text: Int, val flag: String? = null)

/** A version of "What's new": the day it went live (`YYYY-MM-DD`) and its sentences. */
class NewsVersion(val date: String, val items: List<NewsItem>)

/**
 * The rules of "What's new", as public/news.js has them (`visibleNews`, `hasUnseen`). The list itself is generated
 * from that file by tools/news-android.mjs.
 */
object News {
    /**
     * What this Tick shows: of every version the sentences that count here, versions without any left out, at most
     * [shown] versions, newest first.
     *
     * @param flag is this setting of the server on (`ServerConfig::flag`)?
     */
    fun visible(all: List<NewsVersion>, shown: Int, flag: (String) -> Boolean): List<NewsVersion> =
        all.map { v -> NewsVersion(v.date, v.items.filter { it.flag == null || flag(it.flag) }) }.filter { it.items.isNotEmpty() }.take(shown)

    /** Is there a version newer than [seen] (`YYYY-MM-DD`, or null: nothing was seen yet) among [visible]? */
    fun hasUnseen(seen: String?, visible: List<NewsVersion>): Boolean {
        val top = visible.firstOrNull() ?: return false
        return seen.isNullOrEmpty() || seen < top.date
    }

    /** What is remembered after the news was opened: the newest version shown, never older than what was seen already. */
    fun seenAfter(seen: String?, visible: List<NewsVersion>): String? {
        val top = visible.firstOrNull()?.date ?: return seen
        return if (seen.isNullOrEmpty() || seen < top) top else seen
    }

    /** The newer of two "seen" days: the phone's own and the account's (see `NewsSeen`). */
    fun newest(a: String?, b: String?): String? = when {
        a.isNullOrEmpty() -> b?.takeIf { it.isNotEmpty() }
        b.isNullOrEmpty() -> a
        else -> maxOf(a, b)
    }

    /** The day of a version as a heading: "22 December 2026", "22 december 2026". */
    fun day(date: String, language: String): String = try {
        val locale = if (language == "nl") Locale.forLanguageTag("nl-NL") else Locale.UK
        LocalDate.parse(date).format(DateTimeFormatter.ofPattern("d MMMM yyyy", locale))
    } catch (_: DateTimeParseException) {
        date
    }
}
