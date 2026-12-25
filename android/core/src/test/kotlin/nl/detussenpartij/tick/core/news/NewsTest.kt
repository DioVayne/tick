package nl.detussenpartij.tick.core.news

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** "What's new": the rules of public/news.js (`visibleNews`, `hasUnseen`), and what the phone remembers of it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NewsTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    private fun version(date: String, vararg flags: String?) = NewsVersion(date, flags.mapIndexed { at, flag -> NewsItem(at + 1, flag) })

    private val all = listOf(
        version("2026-12-22", null, "calendarFeeds"),
        version("2026-12-21", "calendarFeeds"),
        version("2026-12-20", null),
        version("2026-12-19", null, null),
        version("2026-12-18", null),
        version("2026-12-17", null),
    )

    @After fun unhook() {
        NewsSeenSync.account = null
    }

    @Test fun `a sentence for a setting of the server is only shown where that setting is on`() {
        val without = News.visible(all, 4) { false }
        assertEquals(listOf("2026-12-22", "2026-12-20", "2026-12-19", "2026-12-18"), without.map { it.date })
        assertEquals("only the sentence for everybody", listOf(1), without.first().items.map { it.text })
        val with = News.visible(all, 4) { it == "calendarFeeds" }
        assertEquals(listOf("2026-12-22", "2026-12-21", "2026-12-20", "2026-12-19"), with.map { it.date })
        assertEquals(listOf(1, 2), with.first().items.map { it.text })
        assertEquals(emptyList<NewsVersion>(), News.visible(emptyList(), 4) { true })
    }

    @Test fun `the dot is there until the newest version was seen`() {
        val visible = News.visible(all, 4) { false }
        assertTrue("nothing seen yet", News.hasUnseen(null, visible))
        assertTrue(News.hasUnseen("", visible))
        assertTrue(News.hasUnseen("2026-12-20", visible))
        assertFalse(News.hasUnseen("2026-12-22", visible))
        assertFalse("seen on a newer Tick", News.hasUnseen("2027-01-05", visible))
        assertFalse("nothing to show", News.hasUnseen(null, emptyList()))
    }

    @Test fun `opening the news remembers the newest version, never an older one`() {
        val visible = News.visible(all, 4) { false }
        assertEquals("2026-12-22", News.seenAfter(null, visible))
        assertEquals("2026-12-22", News.seenAfter("2026-12-01", visible))
        assertEquals("2027-01-05", News.seenAfter("2027-01-05", visible))
        assertEquals("2026-12-01", News.seenAfter("2026-12-01", emptyList()))
        assertEquals("2026-12-22", News.newest("2026-12-22", "2026-12-20"))
        assertEquals("2026-12-22", News.newest("2026-12-20", "2026-12-22"))
        assertEquals("2026-12-20", News.newest(null, "2026-12-20"))
        assertEquals("2026-12-20", News.newest("2026-12-20", ""))
        assertNull(News.newest(null, null))
        assertNull(News.newest("", ""))
    }

    @Test fun `the day of a version is written out in the language of the app`() {
        assertEquals("22 December 2026", News.day("2026-12-22", "en"))
        assertEquals("22 december 2026", News.day("2026-12-22", "nl"))
        assertEquals("3 March 2027", News.day("2027-03-03", "de"))
        assertEquals("not a day: shown as it is", "soon", News.day("soon", "en"))
    }

    @Test fun `what was seen is kept on the phone`() {
        val store = NewsSeenStore(app, scope)
        assertTrue(store.loaded.value)
        assertNull(store.seen.value)
        store.mark("2026-12-20")
        store.mark("2026-12-18")
        assertEquals("never back to an older day", "2026-12-20", store.seen.value)
        assertEquals("2026-12-20", NewsSeenStore(app, scope).seen.value)
        assertEquals("2026-12-20", app.getSharedPreferences(NewsSeenStore.FILE, Context.MODE_PRIVATE).getString(NewsSeenStore.KEY, null))
    }

    @Test fun `the hook for the account hears what was seen here, once per day seen`() {
        val told = mutableListOf<String>()
        NewsSeenSync.account = object : NewsSeenSync {
            override val seen: Flow<String?> = flowOf("2026-12-19")
            override fun mark(date: String) {
                told += date
            }
        }
        val store = NewsSeenStore(app, scope)
        store.mark("2026-12-20")
        store.mark("2026-12-20")
        store.mark("2026-12-22")
        assertEquals(listOf("2026-12-20", "2026-12-22"), told)
    }
}
