package nl.detussenpartij.tick.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.LegacyPhone.UpdateAnswer
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.MemoryStore
import nl.detussenpartij.tick.core.store.StoreTx
import nl.detussenpartij.tick.core.taskedit.ForLogin
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.attachments.AttachHub
import nl.detussenpartij.tick.feature.attachments.AttachPaths
import nl.detussenpartij.tick.feature.celebrate.CelebrateSettings
import nl.detussenpartij.tick.feature.devices.DevicesFeature
import nl.detussenpartij.tick.feature.drive.DriveSettings
import nl.detussenpartij.tick.feature.reminders.OverdueSettings
import nl.detussenpartij.tick.feature.settings.SettingsBlocks
import nl.detussenpartij.tick.feature.timeprefs.TimePrefsPart
import nl.detussenpartij.tick.feature.timeprefs.TimePrefsSettings
import nl.detussenpartij.tick.feature.updates.UpdatesSettings
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.screenshots.SettingsTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
 * What the person started in Settings finishes and says how it went, once, also when the phone is turned or the screen
 * is left while the answer is on its way. As [ErrandTest]; the login has its own in [LoginFlowTest], the calendars of
 * the phone in LegacyPhoneCalTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsErrandTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)
    private fun toast(): String? = saidLast()

    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private fun settings(at: String? = null) = Screen.Destination(Dest.SETTINGS, at)

    private fun app(tick: SampleTick, vararg screens: Screen, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(screens.toList())
        appStage(tick, "en", dialogs = true, content = { ForLogin { Shell(tick.features, stack) } }) { act(stack) }
    }

    /** One block of Settings by itself. */
    private fun block(tick: SampleTick, content: @Composable () -> Unit, act: AppStage.() -> Unit) =
        appStage(tick, "en", dialogs = true, content = { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { content() } }, act = act)

    @Before fun fresh() = nothingSaid()

    private fun changes(path: String): (HttpRequest) -> Boolean = { it.method != "GET" && path in it.url }

    // ---------- the settings of the account ----------

    /** Taps [tap] in the block, and [choose] in the window that opens; turns the phone before the server answered, and gives what it says when it has. */
    private fun saves(content: @Composable () -> Unit, tap: String, choose: String? = null, shown: AppStage.() -> Boolean) {
        nothingSaid()
        val sample = SettingsTick("en")
        block(sample.tick, content) {
            val gate = sample.tick.slow(changes("/api/settings"))
            click(tap)
            choose?.let { click(it) }
            gate.arrived()
            turn(891)
            assertTrue("$tap: the turned screen shows what was chosen: ${all()}", shown())
            assertFalse("$tap: and rests until it is saved", canClick(tap))
            gate.release()
            until("$tap: saved") { toast() == s(R.string.set_saved) }
            until("$tap: it can be changed again, and is what was chosen") { shown() }
            assertEquals("asked once", 1, sample.server.asked.count { it.startsWith("PATCH") })
        }
    }

    @Test fun `a setting that is being saved rests on the turned screen, and is not asked for twice`() {
        saves({ TimePrefsSettings(TimePrefsPart.TIME) }, s(R.string.set_week_start), s(R.string.set_week_sun)) { has(s(R.string.set_week_sun)) }
        saves({ OverdueSettings() }, s(R.string.nat_overdue)) { switchedOn(s(R.string.nat_overdue)) == false }
        saves({ DriveSettings() }, s(R.string.set_drive)) { switchedOn(s(R.string.set_drive)) == false }
        saves({ CelebrateSettings() }, s(R.string.set_celebrate), s(R.string.set_celebrate_pixel)) { has(s(R.string.set_celebrate_pixel)) }
    }

    // ---------- devices, and "Log in again" ----------

    private val devices = Screen.Destination(DevicesFeature.SCREEN)

    @Test fun `removing a browser - what went wrong is said once, on the turned phone and after leaving`() {
        val ways: List<Pair<String, AppStage.() -> Unit>> = listOf("turned" to { turn(891) }, "left" to { back() })
        for ((how, away) in ways) {
            nothingSaid()
            val sample = SettingsTick("en") { refuseChange = true }
            app(sample.tick, tasks, devices) {
                val remove = s(R.string.set_remove)
                val row = "Firefox on Linux"
                val gate = sample.tick.slow(changes("/api/push/subscribe"))
                click(row)
                click(remove, last = true)
                gate.arrived()
                away()
                if (how == "turned") {
                    until("the list") { has(row) }
                    assertFalse("still busy: ${all()}", canClick(row))
                }
                gate.release()
                until("$how: the message") { toast() != null }
                assertEquals(how, 1, ShadowToast.shownToastCount())
                if (how == "turned") until("it can be tried again") { canClick(row) }
            }
        }
    }

    @Test fun `a browser that was removed is gone from the turned screen`() {
        val sample = SettingsTick("en")
        app(sample.tick, tasks, devices) {
            val remove = s(R.string.set_remove)
            val row = "Firefox on Linux"
            val gate = sample.tick.slow(changes("/api/push/subscribe"))
            click(row)
            click(remove, last = true)
            gate.arrived()
            turn(891)
            gate.release()
            until("the other one can be removed") { canClick("Safari on iPhone") }
            assertFalse(has(row))
            assertEquals(1, sample.server.asked.count { it.startsWith("DELETE") })
        }
    }

    @Test fun `Log in again opens the login on the turned phone, and nothing once its screen was left`() {
        for (left in listOf(false, true)) {
            val sample = SettingsTick("en", app = false)
            app(sample.tick, tasks, devices) { stack ->
                val gate = sample.tick.slow { it.url.endsWith("/config.js") }
                click(s(R.string.nat_web_relogin_button))
                gate.arrived()
                if (left) back() else turn(891)
                gate.release()
                if (left) {
                    rest(800)
                    assertEquals(listOf<Screen>(tasks), stack.screens)
                } else until("the login") { stack.current == Screen.Destination(Dest.LOGIN, SampleTick.BASE) }
            }
        }
    }

    // ---------- logging out ----------

    /** Logs out while one change waits, and a second one comes while the first is being sent, without success. */
    private fun logsOut(away: AppStage.() -> Unit, then: AppStage.(SampleTick) -> Unit) {
        val tick = SampleTick("en")
        app(tick, tasks, settings(SettingsBlocks.arg(SettingsGroup.Account))) {
            tick.server.offline = true
            runBlocking { tick.repo.addTask("Buy stamps for the cards") }
            settle()
            click(s(R.string.ui_logout))
            assertTrue("one change: ${all()}", has(s(R.string.nat_logout_unsent, s(R.string.nat_unsent_changes, "1"))))
            val gate = tick.slow { it.method == "POST" && it.url.endsWith("/api/tasks") }
            click(s(R.string.ui_logout), last = true)
            gate.arrived()
            runBlocking { tick.repo.addTask("Water the plants") }
            away()
            gate.hold = { false }
            gate.release()
            then(tick)
            assertTrue("still logged in", tick.repo.account.value is AccountState.LoggedIn)
        }
    }

    @Test fun `the question before logging out names the photos that were not sent`() {
        val context = RuntimeEnvironment.getApplication()
        val tick = SampleTick("en")
        val kept = AttachHub.of(context, tick.repo).kept
        val mark = tick.repo.sessions.peek()!!
        fun ask(look: AppStage.() -> Unit) = app(tick, tasks, settings(SettingsBlocks.arg(SettingsGroup.Account))) {
            click(s(R.string.ui_logout))
            until("the question") { has(s(R.string.nat_logout_confirm)) }
            look()
        }
        ask { assertFalse(all().toString(), all().any { "photos (" in it }) }
        kept.expect(mark, "shot", "passport")
        AttachPaths.camera(AttachPaths.root(context.cacheDir), "shot").also { it.parentFile!!.mkdirs() }.writeBytes(ByteArray(9))
        assertNotNull(kept.arrived(mark, "shot"))
        ask { until("the photo") { has(s(R.string.nat_logout_unsent, s(R.string.nat_unsent_photos, "1"))) } }
    }

    @Test fun `logging out that would lose more asks again, on the turned screen too`() {
        logsOut({ turn(891) }) {
            until("asked again, with the right number") { has(s(R.string.nat_logout_unsent, s(R.string.nat_unsent_changes, "2"))) }
            assertNull(toast())
        }
    }

    @Test fun `logging out that would lose more says that it did not happen when Settings was left`() {
        logsOut({ back() }) {
            until("the message") { toast() == s(R.string.nat_logout_stopped) }
            assertFalse(has(s(R.string.nat_logout_confirm)))
        }
    }

    // ---------- changes that were set aside ----------

    /** A phone whose storage takes its time for a write while [wait] is there. */
    private class SlowStore(private val inner: LocalStore = MemoryStore()) : LocalStore by inner {
        @Volatile var wait: CompletableDeferred<Unit>? = null

        override suspend fun <T> write(mark: SessionMark, block: (StoreTx) -> T): T? {
            wait?.await()
            return inner.write(mark, block)
        }
    }

    @Test fun `a change that was set aside is tried again or discarded, also when the screen goes at once`() {
        val ways: List<Pair<String, AppStage.() -> Unit>> = listOf("turned" to { turn(891) }, "left" to { back() })
        for ((how, away) in ways) for (retry in listOf(true, false)) {
            val store = SlowStore()
            val tick = SampleTick("en", store = store)
            tick.server.refuse = true
            tick.tick("parcel")
            app(tick, tasks, settings()) {
                assertTrue("set aside: ${all()}", has(s(R.string.nat_aside_title)))
                tick.server.refuse = false
                val wait = CompletableDeferred<Unit>()
                store.wait = wait
                click(s(if (retry) R.string.render_retry else R.string.nat_aside_drop))
                away()
                store.wait = null
                wait.complete(Unit)
                until("$how, retry $retry: not aside any more") { runBlocking { tick.repo.syncState.first() }.let { it.aside.isEmpty() && it.unsent == 0 } }
            }
        }
    }

    // ---------- the update check ----------

    @Test fun `the update check says what it found, on the turned screen or in a message, once`() {
        for ((answer, said) in listOf(
            UpdateAnswer.Newer("9.9.9") to s(R.string.nat_update_title, "9.9.9"),
            UpdateAnswer.Latest to s(R.string.nat_update_latest, BuildConfig.VERSION_NAME),
            UpdateAnswer.Failed("HTTP 500") to s(R.string.nat_update_failed, "HTTP 500"),
        )) for (left in listOf(false, true)) {
            nothingSaid()
            val found = CompletableDeferred<UpdateAnswer>()
            var asked = 0
            var open by mutableStateOf(true)
            block(SampleTick("en"), { if (open) UpdatesSettings { asked++; found.await() } }) {
                click(s(R.string.nat_update_check))
                assertTrue(has(s(R.string.nat_update_busy)))
                if (left) open = false else turn(891)
                settle()
                if (!left) {
                    assertTrue("still busy: ${all()}", has(s(R.string.nat_update_busy)))
                    click(s(R.string.nat_update_check))
                }
                found.complete(answer)
                if (left) until("the message: $said") { toast() == said } else {
                    until("on the turned screen: $said") { has(said) }
                    assertNull(toast())
                    assertEquals("the question whether to download", answer is UpdateAnswer.Newer, canClick(s(R.string.nat_update_download)))
                }
                assertEquals(1, asked)
            }
        }
    }

    // ---------- a page whose feature goes off ----------

    @Test fun `a page of Settings whose feature goes off closes itself, and not the task that lies over it`() {
        val tick = SampleTick("en")
        val task = Screen.Destination(Dest.TASK, "parcel")
        app(tick, tasks, settings("quickadd"), task) { stack ->
            tick.features.context.user.set("quickadd", false)
            settle()
            assertEquals(listOf<Screen>(tasks, task), stack.screens)
        }
        // The page of a group with a switch of its own stays: that switch is there to turn it on again.
        app(tick, tasks, settings("widget"), task) { stack ->
            tick.features.context.user.set("widget", false)
            settle()
            assertEquals(listOf<Screen>(tasks, settings("widget"), task), stack.screens)
        }
    }
}
