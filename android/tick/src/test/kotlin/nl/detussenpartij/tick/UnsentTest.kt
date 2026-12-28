package nl.detussenpartij.tick

import android.app.Application
import android.content.Context
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.feature.Unsent
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.taskedit.ComposerDraft
import nl.detussenpartij.tick.core.taskedit.ComposerDrafts
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * What a person typed or spoke on this phone and did not add yet is only here: somebody else who logs in is asked
 * about it as about a change that was not sent, also when the server ended the login before.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UnsentTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val rig = LegacyRig()

    @Before fun start() = ComposerDrafts.clear()

    @After fun end() {
        ComposerDrafts.clear()
        app.getSharedPreferences("tick", Context.MODE_PRIVATE).edit().clear().commit()
        rig.end()
    }

    private fun draft(title: String, savedAt: Long = System.currentTimeMillis()) =
        QuickAddPlan.Draft().also { it.title = title; it.savedAt = savedAt }.toJson().toString()

    private fun ended() = runBlocking {
        rig.server.key = "tick_other"
        rig.repo.refresh()
        assertEquals("the server ended the login", null, rig.accounts.load())
    }

    private fun somebodyElse(): LoginResult = runBlocking {
        rig.server.answers["GET /config.js"] = HttpResponse(200, "export default {\"userId\":\"u2\",\"userName\":\"Alex\"};\n")
        rig.repo.loginWithKey("https://tick.test", "tick_other")
    }

    private fun kept(): List<Unsent> = runBlocking { rig.repo.unsentBesides() }

    @Test fun `a typed task and a recording are asked about, also after the server ended the login`() {
        Prefs.setQuickDraft(app, draft("Call the plumber"))
        ComposerDrafts.keep(rig.repo.sessions.current(), ComposerDraft(title = "Order the cake"))
        val recording = File(Prefs.voiceDir(app).also { it.mkdirs() }, "one.m4a").also { it.writeBytes(ByteArray(9)) }
        Prefs.setVoiceKept(app, rig.repo.sessions.current(), """{"file":"one.m4a","fallback":"Inbox"}""")
        ended()
        val question = somebodyElse() as LoginResult.WouldLose
        assertEquals(0, question.unsent)
        assertEquals(setOf(Unsent(2, R.string.nat_unsent_typed), Unsent(1, R.string.nat_unsent_spoken)), question.besides.toSet())
        val says = UnsentText.lose(app, question)
        assertTrue(says, "tasks not added yet (2)" in says && "recordings (1)" in says)
        assertTrue(says, "plumber" !in says && "cake" !in says)
        runBlocking { rig.repo.loginCancel() }
        assertTrue(recording.isFile)
        assertEquals(3, kept().sumOf { it.count })
    }

    /** The server ended the login, and then the app was ended too: the half-typed task is only in the phone's store. */
    @Test fun `a typed task is asked about in a next start of the app as well`() {
        ComposerDrafts.keep(rig.repo.sessions.current(), ComposerDraft(title = "Order the cake"))
        ended()
        ComposerDrafts.clear()
        assertEquals(listOf(Unsent(1, R.string.nat_unsent_typed)), (somebodyElse() as LoginResult.WouldLose).besides)
        runBlocking { rig.repo.loginAnyway(agreed = 0, others = 1) }
        assertEquals("u2", rig.repo.sessions.current()?.account?.userId)
        assertEquals("it was Sam's", emptyList<Unsent>(), kept())
        assertFalse(ComposerDrafts.waits)
    }

    @Test fun `what would not come back by itself is not asked about`() {
        Prefs.setQuickDraft(app, draft("Too old", savedAt = 0))
        Prefs.setVoiceKept(app, rig.repo.sessions.current(), """{"file":"gone.m4a","fallback":"Inbox"}""")
        assertEquals(emptyList<Unsent>(), kept())
        Prefs.setQuickDraft(app, draft("  "))
        assertEquals(emptyList<Unsent>(), kept())
        ended()
        assertTrue(somebodyElse() is LoginResult.Ok)
    }
}
