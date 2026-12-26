package nl.detussenpartij.tick.ui

import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.TickDialog
import nl.detussenpartij.tick.core.design.TickDialogInScreen
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.screenshots.SampleTick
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

/** The buttons, boxes and fields of windows and cards: where they stand and how much room a finger has. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class SmallPartsTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)
    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)

    // ---------- the questions ----------

    private val short = listOf("Cancel", "Delete")
    private val long = listOf("Keep the tasks in the Inbox", "Delete the tasks as well", "Cancel")

    private fun question(labels: List<String>, fontScale: Float = 1f, window: Boolean = false, act: AppStage.() -> Unit) = appStage(SampleTick("en"), fontScale = fontScale, dialogs = window, content = {
        val buttons: @androidx.compose.runtime.Composable () -> Unit = {
            for (label in labels) DialogButton(label, kind = if (label.startsWith("Delete")) ButtonKind.Danger else ButtonKind.Ghost) {}
        }
        if (window) TickDialog(onDismiss = {}, title = "Delete the list?", content = buttons) else TickDialogInScreen(onDismiss = {}, title = "Delete the list?", content = buttons)
    }, act = act)

    @Test fun `the buttons of a question stand small in one row at the right`() {
        for (window in listOf(false, true)) question(short, window = window) {
            val (cancel, delete) = short.map { place(it) }
            assertEquals("one row", cancel.top, delete.top, 1f)
            assertTrue("in the order they were given: $cancel, $delete", cancel.right < delete.left)
            assertTrue("no wider than their word: $delete", delete.width < 110)
            for (name in short) assertTrue("$name: ${fingerRoom(name)}", fingerRoom(name) >= 47.5f)
            // The heading starts where the card does, and the last button ends as far from its other side.
            val title = spot("Delete the list?")
            assertTrue("at the right of the card: $title, $delete", delete.left > title.left + 150)
        }
    }

    @Test fun `buttons that do not fit next to each other go under each other, whole and in view`() {
        for ((labels, scale) in listOf(long to 1f, long to 2f, short to 2f)) question(labels, scale) {
            val at = labels.map { place(it) }
            for ((i, a) in at.withIndex()) {
                assertTrue("${labels[i]} is in the card: $a", a.left >= 28 + 19 && a.right <= 411 - 28 - 19)
                assertTrue("${labels[i]} has room for a finger", fingerRoom(labels[i]) >= 47.5f)
                for (b in at.drop(i + 1)) assertFalse("$a over $b", a.overlaps(b))
            }
            if (labels === long) assertTrue("the long ones: $at", at[1].top > at[0].top)
            assertEquals("no word is cut", emptyList<String>(), cut())
        }
    }

    // ---------- sharing ----------

    @Test fun `Send can always be tapped, and says that nobody was chosen`() {
        val share = ShareTick("en")
        appStage(share.tick, content = { Shell(share.tick.features, BackStack(listOf(tasks, Screen.Destination(Dest.TASK, "passport")))) }) {
            click(s(R.string.add_share))
            val says = s(R.string.nat_share_who_first)
            assertTrue("blue and to be tapped: ${all()}", canClick(s(R.string.share_send)))
            assertFalse(has(says))
            click(s(R.string.share_send))
            assertTrue("it says so: ${all()}", has(says) && isSaid(says))
            assertEquals("nothing is sent", emptyList<String>(), share.share.asked)
            click("Alex")
            assertFalse("and is quiet once somebody is chosen", has(says))
        }
    }

    // ---------- Tidy up ----------

    @Test fun `which lists come to Tidy up is ticked in boxes`() {
        val tick = SampleTick("en")
        appStage(tick, height = 1600, content = { Shell(tick.features, BackStack(listOf<Screen>(Screen.Destination(ManagerFeature.DEST)))) }) {
            val name = s(R.string.mgr_include)
            assertTrue("the lists: ${all()}", has(name))
            assertNull("no switch any more", switchedOn(name))
            assertTrue(isOn(name))
            assertTrue("room for a finger", touchSize(name) >= 48f)
        }
    }

    // ---------- a new task ----------

    @Test fun `what is typed in the card for a new task has the width it has in the web app`() {
        val tick = SampleTick("nl")
        appStage(tick, "nl", content = { Shell(tick.features, BackStack(listOf<Screen>(tasks))) }) {
            click(s(R.string.ui_new_task))
            val field = s(R.string.ui_new_task)
            type(field, "Bel")
            val one = spot(field).height
            type(field, "Oma bellen morgen 9 uur")
            assertEquals("on one line", one, spot(field).height, 0.5f)
            val cross = s(R.string.dialog_cancel)
            assertTrue("the cross keeps the room of a finger", touchSize(cross) >= 48f)
            assertTrue("and does not lie over Save", place(cross).center.x + 18 < place(s(R.string.ui_add)).left + 1)
        }
    }
}
