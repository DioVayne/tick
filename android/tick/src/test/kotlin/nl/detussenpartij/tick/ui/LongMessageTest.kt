package nl.detussenpartij.tick.ui

import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.screenshots.ShareTick
import kotlinx.coroutines.runBlocking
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
 * What the app says in passing. Android cuts a toast after two lines, so what is longer stands in the app itself
 * (`Tell`), in full, at every text size and in both languages.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LongMessageTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    @Test fun `a new task without a connection - why sharing waits can be read to the end`() {
        for (lang in listOf("en", "nl")) for (scale in listOf(1f, 2f)) {
            nothingSaid()
            val share = ShareTick(lang)
            appStage(share.tick, lang, fontScale = scale, content = { AppRoot(share.tick.features, share.tick.repo, share.tick.actions, share.tick.look) }) {
                share.tick.server.offline = true
                click(s(R.string.ui_new_task))
                type(s(R.string.ui_new_task), "Pack the bags")
                click(s(R.string.add_share))
                click("Sanne")
                click(s(R.string.ui_add))
                assertTrue("$lang $scale: ${all()}", has(s(R.string.add_later_offline)))
                assertFalse("$lang $scale: ${cut()}", s(R.string.add_later_offline) in cut())
                assertNull("not also in a toast, where it is cut", ShadowToast.getTextOfLatestToast())
                click(s(R.string.nat_ok))
                assertFalse(has(s(R.string.add_later_offline)))
            }
        }
    }

    @Test fun `what fits in two lines stands in the app too, without a button`() {
        val tick = SampleTick("en")
        appStage(tick, "en", content = { AppRoot(tick.features, tick.repo, tick.actions, tick.look) }) {
            nothingSaid()
            Tell.show(activity, s(R.string.nat_undo_too_late))
            settle()
            assertTrue(has(s(R.string.nat_undo_too_late)) && isSaid(s(R.string.nat_undo_too_late)))
            assertFalse(has(s(R.string.nat_ok)))
            assertNull("not also in a toast", ShadowToast.getTextOfLatestToast())
        }
    }

    @Test fun `outside the app a long message is said in toasts after each other, each of which fits`() {
        val app = RuntimeEnvironment.getApplication()
        for (lang in listOf("en", "nl")) for (text in listOf(R.string.add_later_offline, R.string.nat_quick_place_no_permission, R.string.nat_change_waits, R.string.nat_lose_kept)) {
            RuntimeEnvironment.setQualifiers("+$lang")
            val pieces = Tell.pieces(app, s(text))
            assertTrue("$lang: $pieces", pieces.size in 1..Tell.PIECES)
            assertEquals(s(text), pieces.joinToString(" ") { it.removeSuffix(" …") })
            for (piece in pieces) assertEquals("$lang: $piece", 1, Tell.pieces(app, piece.removeSuffix(" …")).size)
        }
    }

    @Test fun `a new message takes the place of the one before`() {
        val tick = SampleTick("en")
        appStage(tick, "en", content = { AppRoot(tick.features, tick.repo, tick.actions, tick.look) }) {
            Tell.show(activity, s(R.string.add_later_offline))
            settle()
            assertTrue(has(s(R.string.add_later_offline)))
            Tell.show(activity, s(R.string.nat_quick_place_no_permission))
            settle()
            assertTrue(has(s(R.string.nat_quick_place_no_permission)) && !has(s(R.string.add_later_offline)))
        }
    }

    @Test fun `a message goes with the login it was said to, and what the login screen says stays`() {
        val tick = SampleTick("en")
        appStage(tick, "en", content = { AppRoot(tick.features, tick.repo, tick.actions, tick.look) }) {
            Tell.show(activity, s(R.string.add_later_offline))
            settle()
            assertTrue(has(s(R.string.add_later_offline)))
            runBlocking { tick.repo.logout(agreed = 99) }
            settle()
            assertFalse("logged out: ${all()}", has(s(R.string.add_later_offline)))
            Tell.show(activity, s(R.string.nat_quick_place_no_permission))
            settle()
            assertTrue("said on the login screen: ${all()}", has(s(R.string.nat_quick_place_no_permission)))
            runBlocking { tick.repo.loginWithKey("https://tick.example.com", "tick_alex") }
            settle()
            assertTrue("and still there after logging in: ${all()}", has(s(R.string.nat_quick_place_no_permission)))
        }
    }
}
