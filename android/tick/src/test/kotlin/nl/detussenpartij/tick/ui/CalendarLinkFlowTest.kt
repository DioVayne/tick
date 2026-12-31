package nl.detussenpartij.tick.ui

import android.app.Application
import android.webkit.WebView
import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.CalendarTick
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.PhoneCalLinks
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.phonecal.PhoneCalFeature
import nl.detussenpartij.tick.feature.settings.SettingsBlocks
import nl.detussenpartij.tick.feature.webpages.WebPagesFeature
import nl.detussenpartij.tick.screenshots.LinkSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Calendars that are in Tick already, as somebody meets them: on the page Calendars of Settings, and on the Calendar. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class CalendarLinkFlowTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)
    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private val page = Screen.Destination(Dest.SETTINGS, SettingsBlocks.arg(SettingsGroup.Calendars))

    private fun on(sample: LinkSample, screen: Screen.Destination, act: AppStage.(BackStack) -> Unit) = sample.use {
        val stack = BackStack(listOf(tasks, screen))
        appStage(sample.tick, "en", dialogs = true, content = { Shell(sample.tick.features, stack) }) { act(stack) }
    }

    private fun via(sample: LinkSample) = s(R.string.nat_phonecal_via_app, sample.here)

    @Test fun `the page says a calendar is in Tick already, and the window lets this phone send it as well`() {
        val sample = LinkSample { calendars.link(workName, work, device = here, ago = 30 * 60_000L) }
        on(sample, page) {
            val line = s(R.string.nat_phonecal_in, via(sample))
            until("recognised") { all().any { line in it } }
            until("how many") { has(s(R.string.nat_phonecal_in_status_one)) }
            assertTrue("the others are ordinary switches", has("Home") && has("Sports"))
            click("Work")
            until("the window") { has(s(R.string.nat_phonecal_in_title, "Work")) }
            turn(500)
            until("it is still open after turning the phone") { has(s(R.string.nat_phonecal_in_title, "Work")) }
            assertFalse("nothing to take over while the other app is alive", has(s(R.string.nat_phonecal_take)))
            click(s(R.string.nat_phonecal_also))
            until("sent, and said to be there twice") { all().any { s(R.string.nat_phonecal_twice, via(sample)) in it } }
            assertEquals(2, sample.calendars.feeds.size)
            assertEquals("1", sample.prefs().getString("phoneCals", ""))
        }
    }

    @Test fun `there twice with little in it - said in the row, and one tap takes this phone's one away`() {
        val sample = LinkSample {
            mine("2", homeName, home.take(1))
            calendars.link(homeName, home.take(1), device = here, ago = 30 * 60_000L)
        }
        sample.prefs().edit().putString("phoneCalsOwn", """{"2":"own2"}""").commit()
        val start = Screen.Destination(Dest.SETTINGS)
        on(sample, start) { stack ->
            until("counted once: ${all()}") { has(s(R.string.nat_now_cal_one)) }
            stack.push(page)
            until("said") { all().any { s(R.string.nat_phonecal_twice_likely, via(sample)) in it } }
            click(s(R.string.nat_phonecal_remove))
            until("gone from this phone") { sample.calendars.feeds.singleOrNull()?.key == "old-app" }
            until("an ordinary switch, with a word: ${all()}") { all().any { s(R.string.nat_phonecal_maybe, via(sample)) in it } }
            rest(200)
            assertFalse(has(s(R.string.nat_phonecal_remove)))
            assertEquals("", sample.prefs().getString("phoneCals", ""))
            stack.pop()
            until("still one") { has(s(R.string.nat_now_cal_one)) }
        }
    }

    @Test fun `opening the page asks the server at most once`() {
        val sample = LinkSample { calendars.link(workName, work, device = "Tablet") }
        on(sample, page) {
            until("recognised") { all().any { s(R.string.nat_phonecal_in, "Tablet") in it } }
            turn(891)
            turn(411)
            assertTrue("${sample.calendars.asked}", sample.calendars.asked.count { it == "POST refresh" } <= 1)
            assertFalse("PUT" in sample.calendars.asked)
        }
    }

    @Test fun `the old app is gone - one tap, and this phone has it`() {
        val sample = LinkSample { calendars.link(workName, work, device = here, ago = 3 * LinkSample.DAY) }
        on(sample, page) {
            until("the warning") { all().any { s(R.string.nat_phonecal_quiet, "3") in it } }
            click(s(R.string.nat_phonecal_take))
            until("taken over") { sample.calendars.feeds.singleOrNull()?.key == CalendarTick.ME }
            until("an ordinary switch that is on") { all().none { s(R.string.nat_phonecal_quiet, "3") in it } }
            assertTrue(sample.calendars.asked.indexOf("PUT") < sample.calendars.asked.indexOfFirst { it.startsWith("DELETE") })
        }
    }

    @Test fun `a Tick that cannot do that - what to do on the page Linked calendars, which then opens`() {
        val sample = LinkSample(unlink = false) { calendars.link(workName, work, device = here, ago = 3 * LinkSample.DAY) }
        on(sample, page) { stack ->
            until("the warning") { all().any { s(R.string.nat_phonecal_quiet, "3") in it } }
            click(s(R.string.nat_phonecal_take))
            until("what to do") { has(s(R.string.nat_phonecal_page_text, "Work", via(sample))) }
            assertFalse("nothing is sent before", "PUT" in sample.calendars.asked)
            click(s(R.string.nat_linked_cal), last = true)
            until("the page") { stack.current != page }
        }
    }

    @Test fun `its own one was unlinked on the computer - the page does not say twice, and one tap leaves it in Tick from this phone`() {
        val sample = LinkSample {
            mine("1", workName, work)
            calendars.link(workName, work, device = "Tablet", ago = 3 * LinkSample.DAY)
        }
        // What the server said when this phone sent it last.
        sample.prefs().edit().putString("phoneCalsOwn", """{"1":"own1"}""").commit()
        on(sample, page) {
            until("twice") { all().any { s(R.string.nat_phonecal_twice, "Tablet") in it } }
            sample.calendars.feeds.removeAll { it.key == CalendarTick.ME }
            runBlocking { sample.tick.repo.calendars.refresh() }
            until("what is so") { all().any { s(R.string.nat_phonecal_in, "Tablet") + "\n" in it } }
            assertTrue(all().none { s(R.string.nat_phonecal_twice, "Tablet") in it })
            click(all().first { s(R.string.nat_phonecal_in, "Tablet") + "\n" in it })
            until("the window") { has(s(R.string.nat_phonecal_in_title, "Work")) }
            click(s(R.string.nat_phonecal_take))
            until("from this phone") { sample.calendars.feeds.singleOrNull()?.key == CalendarTick.ME }
        }
    }

    @Test fun `taking over without a connection - it says that sending did not work, not that it is there twice`() {
        val sample = LinkSample { calendars.link(workName, work, device = here, ago = 3 * LinkSample.DAY) }
        on(sample, page) {
            until("the warning") { all().any { s(R.string.nat_phonecal_quiet, "3") in it } }
            sample.tick.server.offline = true
            click(s(R.string.nat_phonecal_take))
            until("said in the row") { all().any { s(R.string.nat_phonecal_take_not_sent) + "\n" in it } }
            assertTrue("${all()}", all().none { s(R.string.nat_phonecal_twice, via(sample)) in it })
            // The row, not its switch, which has the same name.
            click(all().first { s(R.string.nat_phonecal_take_not_sent) + "\n" in it })
            until("the window") { has(s(R.string.nat_phonecal_in_title, "Work")) }
            assertFalse(has(s(R.string.nat_phonecal_twice_title, "Work")) || has(s(R.string.nat_phonecal_twice_text, via(sample))))
            assertTrue("it can be called off", has(s(R.string.nat_phonecal_remove)))
        }
    }

    /** Somebody went to the page Linked calendars to unlink Work, for this phone to take it over; the page of the Tick lies over Settings. */
    private fun onLinkedPage(act: AppStage.(LinkSample, CalendarTick.Feed, BackStack) -> Unit) {
        lateinit var old: CalendarTick.Feed
        val sample = LinkSample(unlink = false) { old = calendars.link(workName, work, device = here, ago = 3 * LinkSample.DAY) }
        sample.use {
            val stack = BackStack(listOf(tasks, page))
            appStage(sample.tick, "en", dialogs = true, content = { CompositionLocalProvider(LocalClock provides { sample.tick.now }) { Shell(sample.tick.features, stack) } }) {
                until("the warning") { all().any { s(R.string.nat_phonecal_quiet, "3") in it } }
                sample.tick.now += 60_000
                click(s(R.string.nat_phonecal_take))
                until("what to do") { has(s(R.string.nat_phonecal_page_text, "Work", via(sample))) }
                click(s(R.string.nat_linked_cal), last = true)
                until("the page") { stack.current != page && view(WebView::class.java) != null }
                sample.tick.now += 2 * 60_000
                sample.calendars.asked.clear()
                act(sample, old, stack)
            }
        }
    }

    private fun gone(sample: LinkSample) = s(R.string.nat_phonecal_gone, "Work", via(sample))

    @Test fun `unlinked there and back - this phone takes over at once, whichever way back`() {
        val ways = mapOf<String, AppStage.() -> Unit>("the arrow" to { click(s(R.string.nat_back), last = true) }, "the cross" to { click(s(R.string.nat_web_close)) }, "Back of the phone" to { back() })
        for ((way, goBack) in ways) onLinkedPage { sample, old, stack ->
            sample.calendars.feeds -= old
            goBack()
            until("$way: Settings again") { stack.current == page }
            until("$way: from this phone, ${sample.calendars.asked}; ${all()}") { sample.calendars.feeds.singleOrNull()?.key == CalendarTick.ME }
            until("$way: an ordinary switch") { all().none { gone(sample) in it || s(R.string.nat_phonecal_quiet, "3") in it } }
            rest(200)
            assertEquals("$way: asked, sent, and asked how it is now", listOf("POST refresh", "PUT", "POST refresh"), sample.calendars.asked)
        }
    }

    @Test fun `back without having unlinked - nothing changes, it is still offered, and one question is asked`() = onLinkedPage { sample, old, stack ->
        click(s(R.string.nat_back), last = true)
        until("Settings again") { stack.current == page }
        rest(200)
        assertEquals(listOf("POST refresh"), sample.calendars.asked)
        assertEquals(listOf(old), sample.calendars.feeds)
        assertTrue(has(s(R.string.nat_phonecal_take)))
        assertEquals("", sample.prefs().getString("phoneCals", ""))
    }

    @Test fun `back without a connection - nothing is claimed, and the next round takes over`() = onLinkedPage { sample, old, stack ->
        sample.calendars.feeds -= old
        sample.tick.server.offline = true
        click(s(R.string.nat_back), last = true)
        until("Settings again") { stack.current == page }
        rest(200)
        assertTrue("as it was", has(s(R.string.nat_phonecal_take)) && all().none { gone(sample) in it })
        sample.tick.server.offline = false
        runBlocking { PhoneCalLinks.afterSync(RuntimeEnvironment.getApplication(), sample.tick.now) }
        until("from this phone") { sample.calendars.feeds.singleOrNull()?.key == CalendarTick.ME }
        until("an ordinary switch") { all().none { s(R.string.nat_phonecal_quiet, "3") in it } }
    }

    @Test fun `the app was ended while the page was open - it takes over when it is there again, and says nothing fell away`() = onLinkedPage { sample, old, _ ->
        sample.calendars.feeds -= old
        turn(411)
        until("from this phone") { sample.calendars.feeds.singleOrNull()?.key == CalendarTick.ME }
        click(s(R.string.nat_web_close))
        rest(200)
        assertTrue("${all()} ${sample.calendars.asked}", all().none { gone(sample) in it })
        assertEquals(1, sample.calendars.asked.count { it == "PUT" })
        assertTrue("${sample.calendars.asked}", sample.calendars.asked.size <= 4)
    }

    @Test fun `the names the page uses are those of the features they are of`() {
        assertEquals(WebPagesFeature.WEB, LegacyPhone.WEB)
        assertEquals(WebPagesFeature.SERVER_FLAG, LegacyPhone.WEB_FLAG)
        assertEquals(PhoneCalFeature.id, LegacyPhone.PHONECAL)
    }

    @Test fun `a silent calendar that is not on this phone is named, with the way to unlink it`() {
        val sample = LinkSample { calendars.link("Old work", home.take(1), device = "Tablet", ago = 12 * LinkSample.DAY) }
        on(sample, page) {
            until("named") { all().any { s(R.string.nat_phonecal_stale, "Tablet", "12") in it } }
            assertEquals(1, sample.calendars.feeds.size)
        }
    }

    @Test fun `the Calendar says that one went silent, until somebody leaves it`() {
        val sample = LinkSample { calendars.link("Old work", home.take(1), device = "Tablet", ago = 12 * LinkSample.DAY) }
        on(sample, Screen.Destination("calendar")) { stack ->
            until("the card") { has(s(R.string.nat_phonecal_notice_title)) }
            click(s(R.string.nat_phonecal_look))
            until("Settings") { stack.current == page }
            stack.pop()
            until("back") { has(s(R.string.nat_phonecal_notice_title)) }
            click(s(R.string.nat_phonecal_leave))
            until("gone") { !has(s(R.string.nat_phonecal_notice_title)) }
        }
    }

    @Test fun `the Calendar says that one fell away, and this phone takes it with a tap`() {
        val sample = LinkSample()
        sample.prefs().edit().putString("phoneCalsLinks", """{"links":{"1":{"feed":"gone","name":"Work","device":"Tablet","host":""}}}""").commit()
        on(sample, Screen.Destination("calendar")) {
            until("the card") { has(s(R.string.nat_phonecal_gone, "Work", "Tablet")) || all().any { s(R.string.nat_phonecal_gone, "Work", "Tablet") in it } }
            click(s(R.string.nat_phonecal_use))
            until("from this phone") { sample.calendars.feeds.singleOrNull()?.key == CalendarTick.ME }
            until("said no more") { !has(s(R.string.nat_phonecal_notice_title)) }
        }
    }
}
