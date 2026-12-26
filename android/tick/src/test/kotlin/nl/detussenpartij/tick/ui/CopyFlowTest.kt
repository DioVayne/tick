package nl.detussenpartij.tick.ui

import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.sharing.Copies
import nl.detussenpartij.tick.core.sharing.TaskShare
import nl.detussenpartij.tick.screenshots.ShareServer
import nl.detussenpartij.tick.screenshots.ShareTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast

/**
 * A copy for everyone instead of one task together (Q-95, milestone 6D): the choice in a task and in the composer,
 * changing an invitation into the other form, the yes before someone who joined gets a copy of their own, the mark on
 * a row and the line "Copies" with how far the others are. In the whole app on a (Robolectric) screen with the
 * made-up household of [ShareTick], tapped by what a screen reader hears, in English and Dutch. The share dialog and
 * public/copies.js do the same in the web app; test/shares.test.ts and test/copies.test.ts hold the server's side,
 * which [ShareServer] answers like.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
// With the real fonts: a button as wide as its word is measured as it will be on a phone.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CopyFlowTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun tasks() = Screen.Destination(Dest.TASKS, TaskView.All.arg)

    private fun app(share: ShareTick, lang: String, vararg screens: Screen = arrayOf(tasks()), fontScale: Float = 1f, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(screens.toList())
        appStage(share.tick, lang, fontScale = fontScale, content = { Shell(share.tick.features, stack) }) { act(stack) }
    }

    private fun both(flow: (lang: String) -> Unit) = listOf("en", "nl").forEach { lang ->
        ShadowToast.reset()
        flow(lang)
    }

    private fun toast(): String? = ShadowToast.getTextOfLatestToast()

    private fun ShareTick.task(id: String) = runBlocking { tick.repo.task(id)!! }
    private fun ShareTick.copies(id: String): Copies? = Copies.of(task(id))
    private fun ShareTick.shared(id: String): List<Pair<String, Boolean>> = TaskShare.of(task(id))?.members.orEmpty().map { it.name to it.accepted }

    @Test fun `in a task you choose - one task together or a copy each - with what both mean, and for whom`() = both { lang ->
        val share = ShareTick(lang)
        app(share, lang, tasks(), Screen.Destination(Dest.TASK, "passport")) {
            click(s(R.string.add_share))
            val together = s(R.string.share_mode_shared)
            val copy = s(R.string.share_mode_copy)
            assertTrue("the choice: ${all()}", has(s(R.string.share_mode_label)))
            assertEquals("together is chosen first, as in the web app", true, selected(together))
            assertEquals(false, selected(copy))
            assertTrue("it says what both are: ${all()}", has(s(R.string.share_mode_shared_hint)) && has(s(R.string.share_mode_copy_hint)))
            for (mode in listOf(together, copy)) assertTrue("$mode is ${touchSize(mode)} dp", touchSize(mode) >= 48f)
            click(copy)
            assertEquals(true, selected(copy))
            click("Alex")
            click(s(R.string.share_send))
            assertEquals("copy", share.share.invited.last().text("mode"))
            assertEquals("passport", share.share.invited.last().text("task_id"))
            assertEquals(s(R.string.share_sent, "Alex"), toast())
            // Nobody is on the task itself; Alex was offered a copy and did not answer yet.
            assertEquals(emptyList<Pair<String, Boolean>>(), share.shared("passport"))
            assertEquals(listOf("Alex"), share.copies("passport")!!.pending)
            assertTrue("the line Copies: ${all()}", has(s(R.string.copy_sent_to) + " Alex") && has(s(R.string.copy_hint)) && has(s(R.string.share_pending)))

            // Again: it says that Alex has an invitation for a copy, and the other form stands ready.
            click(s(R.string.add_share))
            click(copy)
            click("Alex")
            assertTrue("how it is now: ${all()}", has(s(R.string.share_now_copy_pending, "Alex")))
            assertEquals(true, selected(together))
            click(copy)
            assertTrue("nothing to change then", canClick(s(R.string.share_send)) && !has(s(R.string.share_change)))
            click(together)
            click(s(R.string.share_change))
            assertEquals("shared", share.share.invited.last().text("mode"))
            assertEquals(s(R.string.share_changed, "Alex"), toast())
            assertEquals(listOf("Alex" to false), share.shared("passport"))
            assertNull("no copies any more", share.copies("passport")?.takeIf { it.pending.isNotEmpty() || it.members.isNotEmpty() })
        }
    }

    @Test fun `a waiting invitation is changed with one tap, and someone who joined gets a copy only after a yes`() = both { lang ->
        val share = ShareTick(lang)
        val title = share.task("birthday").title
        app(share, lang, tasks(), Screen.Destination(Dest.TASK, "birthday")) {
            assertEquals(listOf("Alex" to true, "Sanne" to false), share.shared("birthday"))
            click(s(R.string.add_share_set) + " Alex, Sanne")
            // Sanne did not answer yet: her invitation becomes a copy at once.
            click("Sanne")
            assertTrue(has(s(R.string.share_now_shared_pending, "Sanne")))
            click(s(R.string.share_change))
            assertEquals(s(R.string.share_changed, "Sanne"), toast())
            assertEquals(listOf("Alex" to true), share.shared("birthday"))
            assertEquals(listOf("Sanne"), share.copies("birthday")!!.pending)

            // Alex joined: he loses the shared task and gets his own. The app asks first, and Cancel sends nothing.
            click(s(R.string.add_share_set) + " Alex")
            val sent = share.share.invited.size
            click("Alex")
            assertTrue(has(s(R.string.share_now_shared, "Alex")))
            click(s(R.string.share_change))
            assertTrue("it asks: ${all()}", has(s(R.string.share_to_copy_title)) && has(s(R.string.share_to_copy_confirm, "Alex", title)))
            assertEquals("nothing sent yet", sent, share.share.invited.size)
            click(s(R.string.dialog_cancel))
            assertFalse(has(s(R.string.share_to_copy_title)))
            assertEquals(sent, share.share.invited.size)
            click(s(R.string.share_change))
            click(s(R.string.share_to_copy_button))
            assertEquals(true, share.share.invited.last().flag("convert"))
            assertEquals("copy", share.share.invited.last().text("mode"))
            assertEquals(s(R.string.share_converted, "Alex"), toast())
            assertEquals(emptyList<Pair<String, Boolean>>(), share.shared("birthday"))
            assertEquals(listOf("Alex"), share.copies("birthday")!!.members.map { it.name })
        }
    }

    @Test fun `typed by e-mail address the app cannot know - the server asks for the yes, and the app passes it on`() = both { lang ->
        val share = ShareTick(lang)
        app(share, lang, tasks(), Screen.Destination(Dest.TASK, "birthday")) {
            click(s(R.string.add_share_set) + " Alex, Sanne")
            click(s(R.string.share_mode_copy))
            type(s(R.string.share_to_placeholder_other), "alex@example.com")
            click(s(R.string.share_send))
            // 428 from the server: nothing happened, and the same question as for a tap.
            assertNull(share.share.invited.last().flag("convert"))
            assertEquals(listOf("Alex" to true, "Sanne" to false), share.shared("birthday"))
            assertTrue("it asks: ${all()}", has(s(R.string.share_to_copy_title)))
            click(s(R.string.share_to_copy_button))
            assertEquals(true, share.share.invited.last().flag("convert"))
            assertEquals(listOf("Sanne" to false), share.shared("birthday"))
            assertEquals(listOf("Alex"), share.copies("birthday")!!.members.map { it.name })
        }
    }

    @Test fun `a new task goes out as a copy when that is chosen in the composer`() = both { lang ->
        val share = ShareTick(lang)
        app(share, lang) {
            click(s(R.string.ui_new_task))
            type(s(R.string.ui_new_task), "Plan the trip")
            click(s(R.string.add_share))
            assertEquals(true, selected(s(R.string.share_mode_shared)))
            click(s(R.string.share_mode_copy))
            click("Alex")
            assertTrue("the step says it is a copy: ${all()}", has(s(R.string.nat_copy_for) + " Alex"))
            click(s(R.string.ui_add))
            val made = share.open().first { it.title == "Plan the trip" }
            assertEquals(listOf("POST /api/tasks", "POST /api/shares"), share.share.asked)
            assertEquals("copy", share.share.invited.last().text("mode"))
            assertEquals(s(R.string.share_sent, "Alex"), toast())
            assertEquals(listOf("Alex"), share.copies(made.id)!!.pending)
            assertNull(TaskShare.of(share.task(made.id)))
            // On its row: a copy that waits for Alex.
            back()
            assertTrue("the mark: ${all()}", has(s(R.string.copy_row_waiting, "Alex")))
        }
    }

    @Test fun `a row and the task show how far the others are with their copy - never what is in it`() = both { lang ->
        val share = ShareTick(lang) {
            copies["bill"] = mutableListOf(ShareServer.Copy(alex, taken = true, progress = 0.5), ShareServer.Copy(sanne, taken = false))
            copies["call"] = mutableListOf(ShareServer.Copy(alex, taken = true, done = true), ShareServer.Copy(sanne, taken = true))
        }
        app(share, lang) { stack ->
            // The row: the sentence on the icon, and per person a small label a screen reader can read.
            assertTrue("the mark: ${all()}", has(s(R.string.copy_row_both, "Alex", "Sanne")))
            assertTrue(all().toString(), has(s(R.string.copy_aria_progress, "Alex", s(R.string.copy_amount_50))))
            assertTrue(all().toString(), has(s(R.string.copy_row_with, "Alex, Sanne")))
            assertTrue(all().toString(), has(s(R.string.copy_aria_done, "Alex")) && has(s(R.string.copy_aria_none, "Sanne")))

            stack.open(Dest.TASK, "bill")
            settle()
            assertTrue("whom it went to: ${all()}", has(s(R.string.copy_sent_to) + " Alex, Sanne"))
            assertTrue(all().toString(), has(s(R.string.copy_hint)) && has(s(R.string.copy_amount_50)) && has(s(R.string.share_you)) && has(s(R.string.share_pending)))
            back()
            stack.open(Dest.TASK, "call")
            settle()
            val doneAt = s(R.string.copy_done_at, "§").substringBefore("§")
            assertTrue("done, and when: ${all()}", all().any { it.startsWith(doneAt) && it.length > doneAt.length })
            assertFalse("nothing to count for Sanne: no bar, no words", has(s(R.string.copy_amount_0)))
        }
    }

    @Test fun `a copy somebody sent you says from whom, and offers nothing to send on`() = both { lang ->
        val share = ShareTick(lang) {
            copyFrom["passport"] = alex
            copies["passport"] = mutableListOf(ShareServer.Copy(sanne, taken = true, progress = 0.25))
        }
        app(share, lang, tasks(), Screen.Destination(Dest.TASK, "passport")) {
            assertTrue("from whom: ${all()}", has(s(R.string.copy_from) + " Alex"))
            assertTrue(all().toString(), has(s(R.string.copy_amount_25)) && has(s(R.string.share_you)))
        }
    }

    @Test fun `in large text the choice goes under each other and stays whole`() = both { lang ->
        val share = ShareTick(lang)
        app(share, lang, tasks(), Screen.Destination(Dest.TASK, "passport"), fontScale = 1.5f) {
            click(s(R.string.add_share))
            for (mode in listOf(R.string.share_mode_shared, R.string.share_mode_copy)) assertTrue(canClick(s(mode)) && touchSize(s(mode)) >= 48f)
            click(s(R.string.share_mode_copy))
            assertEquals(true, selected(s(R.string.share_mode_copy)))
            assertTrue(canClick("Alex") && canClick("Sanne"))
        }
    }
}
