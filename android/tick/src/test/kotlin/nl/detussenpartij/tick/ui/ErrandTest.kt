package nl.detussenpartij.tick.ui

import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.LegacyRig
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.taskedit.Errand
import nl.detussenpartij.tick.core.taskedit.ForLogin
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.core.taskedit.rememberLoginErrand
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.sharedlists.MembersArg
import nl.detussenpartij.tick.screenshots.LinesTick
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.screenshots.ShareTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/**
 * What the person started finishes, whatever happens to its screen while the server answers: the phone is turned, the
 * sheet is closed. The phone's own copy follows, the outcome is said, and it is not asked twice.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ErrandTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)
    private fun toast(): String? = ShadowToast.getTextOfLatestToast()

    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private fun list(name: String) = Screen.Destination(Dest.TASKS, TaskView.OneList(name).arg)

    private fun app(tick: SampleTick, vararg screens: Screen, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(screens.toList())
        appStage(tick, "en", content = { Shell(tick.features, stack) }) { act(stack) }
    }

    @Before fun fresh() = ShadowToast.reset()

    private fun changes(path: String): (HttpRequest) -> Boolean = { it.method != "GET" && path in it.url }

    /** Both ways a screen can go meanwhile. */
    private val ways: List<Pair<String, AppStage.() -> Unit>> = listOf("turned" to { turn(891) }, "left" to { back() })

    @Test fun `the trash is emptied, also on the phone`() {
        for ((how, away) in ways) {
            val tick = SampleTick("en")
            appStage(tick, "en", dialogs = true, content = { Shell(tick.features, BackStack(listOf(tasks, Screen.Destination(Dest.TRASH)))) }) {
                until("the trash") { has(s(R.string.trash_empty)) }
                val gate = tick.slow(changes("/api/trash/empty"))
                click(s(R.string.trash_empty))
                click(s(R.string.trash_empty), last = true)
                gate.arrived()
                away()
                gate.release()
                until("$how: the trash is empty on the phone") { runBlocking { tick.repo.task("gift") } == null }
            }
        }
    }

    @Test fun `an accepted invitation is fetched and said`() {
        for ((how, away) in ways) {
            ShadowToast.reset()
            val share = ShareTick("en")
            val (_, _, cabin) = share.share.invites.single()
            val (_, _, camping) = share.share.listInvites.single()
            app(share.tick, tasks, Screen.Destination(Dest.SHARE_INVITES)) {
                val gate = share.tick.slow(changes("/accept"))
                click(s(R.string.share_accept) + ": " + s(R.string.share_invite_shared, "Alex", cabin), last = true)
                gate.arrived()
                away()
                gate.release()
                until("$how: the message") { toast() == s(R.string.share_accepted_toast) }
                assertTrue(how, share.open().any { it.title == cabin })
                assertFalse("$how: the invitation is gone: ${all()}", has(s(R.string.share_invite_shared, "Alex", cabin)))
            }
            ShadowToast.reset()
            val lists = ShareTick("en")
            app(lists.tick, tasks, Screen.Destination(Dest.LIST_INVITES)) {
                val gate = lists.tick.slow(changes("/accept"))
                click(s(R.string.share_accept) + ": " + s(R.string.slist_invite, "Sanne", camping, 2), last = true)
                gate.arrived()
                away()
                gate.release()
                until("$how: the message") { toast() == s(R.string.slist_accepted_toast, camping) }
                assertTrue(how, runBlocking { lists.tick.repo.lists.first() }.any { it.name == camping && it.shared })
            }
        }
    }

    @Test fun `an invitation to a list goes once, and the sheet of the turned phone gets the answer`() {
        val share = ShareTick("en") { lists.values.first().members.removeAll { it.person.id == "u3" } }
        val shop = share.share.lists.keys.first()
        app(share.tick, tasks, Screen.Destination(Dest.LIST_SHARE, shop)) {
            val gate = share.tick.slow(changes("/api/shared-lists"))
            // Sanne is the only one left to invite: she is chosen already.
            click(s(R.string.share_send))
            gate.arrived()
            turn(891)
            assertFalse("still busy: ${all()}", canClick(s(R.string.share_send)))
            gate.release()
            until("the message") { toast() == s(R.string.share_sent, "Sanne") }
            until("Sanne waits") { has(s(R.string.share_pending)) }
            assertEquals(1, share.share.asked.count { it == "POST /api/shared-lists" })
            // What went wrong stands in the sheet that is on the screen then, not in a message as well.
            ShadowToast.reset()
            type(s(R.string.share_to_placeholder), "nobody@example.com")
            click(s(R.string.share_send))
            gate.arrived()
            turn(411)
            gate.release()
            until("the reason in the sheet") { has("There is no account with that name or email address.") }
            assertNull(toast())
        }
    }

    @Test fun `leaving a list closes its screen, also when the sheet was closed meanwhile`() {
        val share = ShareTick("en")
        val camping = share.share.listInvites.single().third
        app(share.tick, tasks) { stack ->
            click(s(R.string.share_accept) + ": " + s(R.string.slist_invite, "Sanne", camping, 2))
            stack.push(list(camping))
            stack.push(Screen.Destination(Dest.LIST_SHARE, camping + MembersArg.LEAVE))
            settle()
            val gate = share.tick.slow(changes("/members/u1"))
            click(s(R.string.slist_leave_button))
            gate.arrived()
            back()
            assertEquals(listOf<Screen>(tasks, list(camping)), stack.screens)
            gate.release()
            until("the screen of the list closes") { list(camping) !in stack.screens }
            assertTrue(runBlocking { share.tick.repo.lists.first() }.none { it.name == camping })
        }
    }

    @Test fun `a new favourite place is the one in hand after turning, and what went wrong is said when the task is closed`() {
        val lines = LinesTick("en")
        app(lines.tick, tasks, Screen.Destination(Dest.TASK, "parcel")) { stack ->
            click(all().first { it.startsWith("When I arrive at Post office") })
            click(s(R.string.map_save_favorite))
            type(s(R.string.map_favorite_name), "Parcel shop")
            val gate = lines.tick.slow(changes("/api/places"))
            click(s(R.string.map_save))
            gate.arrived()
            turn(891)
            gate.release()
            until("saved: the field is closed") { !has(s(R.string.map_favorite_name)) }
            assertTrue(all().toString(), has("Parcel shop"))

            // Without a connection, and the task closed before the app knew.
            click(s(R.string.map_edit_favorite_label, "Parcel shop"))
            type(s(R.string.map_favorite_name), "The parcel shop")
            lines.tick.server.offline = true
            click(s(R.string.map_save))
            gate.arrived()
            repeat(3) { back() }
            assertEquals(listOf<Screen>(tasks), stack.screens)
            gate.release()
            until("the message") { toast() == s(R.string.map_online_only) }
        }
    }

    /** The scope of the screens ([ForLogin]): one name, three logins. */
    @Test fun `an errand is of the login it was started under`() {
        val rig = LegacyRig()
        val heard = ArrayList<String>()
        lateinit var errand: Errand<String>
        runBlocking { rig.repo.load() }
        appStage(SampleTick("en"), content = {
            CompositionLocalProvider(LocalRepository provides rig.repo) { ForLogin { errand = rememberErrand("the same name") { "the screen" } } }
        }) {
            val first = CompletableDeferred<String>()
            var late = "not asked"
            errand.run({ first.await().also { late = rig.sessions.mark()?.userId ?: "nobody" } }) { answer, _, _ -> heard += answer }
            settle()
            assertTrue(errand.busy)

            // The server ends the login, and the same person logs in again under a screen that stayed.
            rig.server.key = "tick_new"
            runBlocking { rig.repo.refresh() }
            assertNull(rig.sessions.current())
            assertTrue(runBlocking { rig.repo.loginWithKey("https://tick.test", "tick_new") } is LoginResult.Ok)
            assertFalse("that of before does not hold this one back", errand.busy)
            val second = CompletableDeferred<String>()
            errand.run({ second.await() + " for " + rig.sessions.mark()?.userId }) { answer, _, _ -> heard += answer }
            first.complete("too late")
            until("the first is over") { late != "not asked" }
            assertEquals("it does nothing any more", "nobody", late)
            assertTrue(errand.busy)
            second.complete("in time")
            until("the answer") { heard.isNotEmpty() }
            assertEquals(listOf("in time for u1"), heard)

            // Somebody else: a screen of the old login does nothing for them.
            rig.server.key = "tick_alex"
            rig.server.answers["GET /config.js"] = HttpResponse(200, "export default {\"userId\":\"u2\",\"userName\":\"Alex\"};\n")
            assertTrue(runBlocking { rig.repo.loginWithKey("https://tick.test", "tick_alex") } is LoginResult.Ok)
            errand.run({ (rig.sessions.mark()?.userId ?: "nobody").also { late = it } }) { answer, _, _ -> heard += answer }
            settle()
            assertEquals("nobody", late)
            assertEquals(listOf("in time for u1"), heard)
        }
    }

    /** Logging in under a login that is over by it, or that the server ended meanwhile. */
    @Test fun `an errand that changes the login always gives its answer, and does not hold back the next login`() {
        val rig = LegacyRig()
        val heard = ArrayList<String>()
        lateinit var errand: Errand<String>
        runBlocking { rig.repo.load() }
        appStage(SampleTick("en"), content = {
            CompositionLocalProvider(LocalRepository provides rig.repo) { ForLogin { errand = rememberLoginErrand("login") { "the screen" } } }
        }) {
            // Somebody else logs in from a screen of the login that is there.
            val answered = CompletableDeferred<Unit>()
            rig.server.answers["GET /config.js"] = HttpResponse(200, "export default {\"userId\":\"u2\",\"userName\":\"Alex\"};\n")
            errand.run({
                rig.server.key = "tick_alex"
                rig.repo.loginWithKey("https://tick.test", "tick_alex").also { answered.await() }
            }) { answer, _, _ -> heard += "${answer is LoginResult.Ok} for ${rig.sessions.current()?.userId}" }
            until("Alex is there") { rig.sessions.current()?.userId == "u2" }
            answered.complete(Unit)
            until("the answer") { heard.isNotEmpty() }
            assertEquals(listOf("true for u2"), heard)
            assertFalse(errand.busy)
        }
        // The server ends the login while another one is tried: why that did not work is said.
        val other = LegacyRig()
        runBlocking { other.repo.load() }
        appStage(SampleTick("en"), content = {
            CompositionLocalProvider(LocalRepository provides other.repo) { ForLogin { errand = rememberLoginErrand("login") { "the screen" } } }
        }) {
            errand.run({
                other.server.key = "tick_new"
                other.repo.refresh()
                other.repo.loginWithKey("https://tick.test", "tick_wrong")
            }) { answer, _, _ -> heard += "${answer is LoginResult.Ok} for ${other.sessions.current()?.userId}" }
            until("the answer") { heard.size == 2 }
            assertEquals("false for null", heard.last())
        }
    }
}
