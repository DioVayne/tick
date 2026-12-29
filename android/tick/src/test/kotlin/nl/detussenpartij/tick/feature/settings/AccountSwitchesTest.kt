package nl.detussenpartij.tick.feature.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.settings.Celebration
import nl.detussenpartij.tick.feature.celebrate.Party
import nl.detussenpartij.tick.feature.drive.DriveFeature
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.screenshots.SettingsTick
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.FeatureList
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
import nl.detussenpartij.tick.ui.saidLast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Three settings of the account (Q-95, milestone 6D): the celebration, driving mode and the Tickmanager, in the whole app on a (Robolectric) screen with the made-up Tick of [SettingsTick]. Tapped by what a
 * screen reader hears, in English and Dutch; checked is what the phone shows and what it asked the server
 * (`celebrationRow`, `driveRow` and `managerRow` of public/settingsview.js do the same in the web app).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AccountSwitchesTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val today = Screen.Destination(Dest.TODAY)
    private fun group(group: SettingsGroup) = Screen.Destination(Dest.SETTINGS, SettingsBlocks.arg(group))
    private val tasks = group(SettingsGroup.Tasks)
    private val places = group(SettingsGroup.Places)

    private fun app(sample: SettingsTick, lang: String, vararg screens: Screen, fontScale: Float = 1f, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(screens.toList())
        appStage(sample.tick, lang, fontScale = fontScale, dialogs = true, content = { Shell(sample.tick.features, stack) }) { act(stack) }
    }

    private fun both(flow: (lang: String) -> Unit) = listOf("en", "nl").forEach(flow)

    /** Chooses [value] in the window of "When you tick off". */
    private fun AppStage.party(value: Int) {
        click(s(R.string.set_celebrate))
        click(s(value))
    }

    /** What stands under "When you tick off". */
    private fun AppStage.partySays(): String = all().let { it[it.indexOf(s(R.string.set_celebrate)) + 1] }
    private fun patch(body: String) = "PATCH /api/settings $body"

    @Test fun `each stands in its group, says what it does, and the page says that they count on all your devices`() = both { lang ->
        app(SettingsTick(lang), lang, today, tasks) {
            assertEquals(s(R.string.set_celebrate_confetti), partySays())
            for (note in listOf(R.string.nat_tidy_row, R.string.nat_info_celebrate_tidy)) assertTrue("${s(note)}: ${all()}", has(s(note)))
            click(s(R.string.set_celebrate))
            assertTrue("what a party is, in its window: ${all()}", has(s(R.string.nat_celebrate_note)))
        }
        app(SettingsTick(lang), lang, today, places) {
            assertTrue(all().toString(), isHeading(s(R.string.nat_head_road)) && has(s(R.string.nat_drive_row)) && all().any { s(R.string.nat_info_places_drive) in it })
        }
    }

    @Test fun `a celebration is chosen in its window, saved on the account and counts at once`() = both { lang ->
        val sample = SettingsTick(lang)
        app(sample, lang, today, tasks) {
            click(s(R.string.set_celebrate))
            assertTrue(isSelected(s(R.string.set_celebrate_confetti)) && !isSelected(s(R.string.set_celebrate_animals)))
            for (choice in listOf(R.string.set_celebrate_confetti, R.string.set_celebrate_animals, R.string.set_celebrate_pixel, R.string.set_celebrate_off)) {
                assertTrue("${s(choice)} is ${touchSize(s(choice))} dp", touchSize(s(choice)) >= 48f)
            }
            click(s(R.string.set_celebrate_animals))
            assertTrue(sample.server.asked.toString(), patch("""{"celebration":"animals"}""") in sample.server.asked)
            assertEquals(s(R.string.set_celebrate_animals), partySays())
            assertEquals("the party reads this", "animals", runBlocking { sample.tick.repo.celebration.first() })
            assertEquals(s(R.string.set_saved), saidLast())
            party(R.string.set_celebrate_off)
            assertEquals("off", sample.server.celebration)
            // "Try it" shows the choice that is on (PartyTest holds what is shown).
            click(s(R.string.set_celebrate))
            assertTrue(canClick(s(R.string.set_celebrate_try)) && touchSize(s(R.string.set_celebrate_try)) >= 48f)
            val tried = ArrayList<Celebration>()
            val job = CoroutineScope(Dispatchers.Unconfined).launch { Party.tries.collect { tried += it } }
            click(s(R.string.set_celebrate_try))
            job.cancel()
            assertEquals(listOf(Celebration.OFF), tried)
            assertFalse("the window makes room for the party: ${all()}", has(s(R.string.set_celebrate_try)))
        }
    }

    @Test fun `driving mode goes off and on for the account, and its block stays to bring it back`() = both { lang ->
        val sample = SettingsTick(lang)
        app(sample, lang, today, places) {
            val name = s(R.string.set_drive)
            assertEquals(true, switchedOn(name))
            assertTrue("$name is ${touchSize(name)} dp", touchSize(name) >= 48f)
            click(name)
            assertTrue(sample.server.asked.toString(), patch("""{"driveMode":false}""") in sample.server.asked)
            assertEquals(false, switchedOn(name))
            assertFalse("the account has it off", runBlocking { sample.tick.repo.serverConfig.first() }.flag("driveMode"))
            sample.tick.features.setServerConfig(runBlocking { sample.tick.repo.serverConfig.first() })
            settle()
            assertTrue("the feature stays, for its switch: ${all()}", sample.tick.features.isEnabled(DriveFeature.id) && switchedOn(name) == false)
            click(name)
            assertTrue(patch("""{"driveMode":true}""") in sample.server.asked)
            assertEquals(true, switchedOn(name))
            // Tick may not use the location here: it says where to allow that, and asks nothing itself.
            assertEquals(s(R.string.set_drive_no_location), saidLast())
        }
    }

    @Test fun `the Tickmanager off takes Tidy up out of the bar, and on brings it back`() = both { lang ->
        val sample = SettingsTick(lang)
        app(sample, lang, today, tasks) { stack ->
            val name = s(R.string.nat_tidy_row)
            val entry = s(R.string.bb_manager)
            assertEquals(true, switchedOn(name))
            click(name)
            assertTrue(sample.server.asked.toString(), patch("""{"tickmanager":false}""") in sample.server.asked)
            assertEquals(false, switchedOn(name))
            sample.tick.features.setServerConfig(runBlocking { sample.tick.repo.serverConfig.first() })
            back()
            assertEquals(today, stack.current)
            assertFalse("no entry any more: ${all()}", has(entry))
            assertTrue("the feature itself stays on, for its switch", sample.tick.features.isEnabled(ManagerFeature.id))
            stack.open(Dest.SETTINGS, SettingsBlocks.arg(SettingsGroup.Tasks))
            settle()
            click(name)
            assertEquals(true, switchedOn(name))
            sample.tick.features.setServerConfig(runBlocking { sample.tick.repo.serverConfig.first() })
            back()
            assertTrue("the entry is back: ${all()}", has(entry))
        }
    }

    @Test fun `a change the server refuses is put back, and the app says why`() {
        val sample = SettingsTick("en") { refuseChange = true }
        app(sample, "en", today, places) {
            click(s(R.string.set_drive))
            assertEquals(true, switchedOn(s(R.string.set_drive)))
            assertEquals(s(R.string.nat_web_only), saidLast())
        }
        app(sample, "en", today, tasks) {
            party(R.string.set_celebrate_pixel)
            assertEquals(s(R.string.set_celebrate_confetti), partySays())
        }
    }

    @Test fun `without a connection the three show what the phone has and cannot be changed`() = both { lang ->
        val sample = SettingsTick(lang) { celebration = "pixel" }
        sample.tick.server.offline = true
        app(sample, lang, today, tasks) {
            assertEquals(s(R.string.set_celebrate_pixel) + " · " + s(R.string.set_online_only), partySays())
            assertFalse("not to tap: ${all()}", canClick(s(R.string.set_celebrate)) || canClick(s(R.string.set_online_only)))
            assertTrue("it says why: ${all()}", all().count { s(R.string.set_online_only) in it } == 2)
        }
        app(sample, lang, today, places) {
            assertFalse(canClick(s(R.string.set_drive)))
            assertTrue("it says why: ${all()}", all().any { s(R.string.set_online_only) in it })
        }
        assertEquals(emptyList<String>(), sample.server.asked.filter { it.startsWith("PATCH") })
    }

    @Test fun `an older login sees them and is asked to log in again`() {
        val sample = SettingsTick("en", app = false)
        app(sample, "en", today, tasks) {
            assertTrue("once: ${all()}", all().count { it == s(R.string.nat_set_relogin) } == 1 && canClick(s(R.string.nat_web_relogin_button)))
            assertEquals(true, switchedOn(s(R.string.nat_tidy_row)))
            assertFalse(canClick(s(R.string.nat_tidy_row)) || canClick(s(R.string.set_celebrate)))
        }
        app(sample, "en", today, places) {
            assertTrue(all().toString(), has(s(R.string.nat_set_relogin)))
            assertFalse(canClick(s(R.string.set_drive)))
        }
    }

    @Test fun `on a Tick that takes settings from the browser only, the page says so and offers nothing to tap`() {
        val sample = SettingsTick("en") { appSettings = false }
        app(sample, "en", today, tasks) {
            assertTrue(all().toString(), has(s(R.string.set_celebrate)) && all().count { it == s(R.string.nat_web_only) } == 1)
            assertFalse("no value it does not know: ${all()}", canClick(s(R.string.set_celebrate)) || has(s(R.string.set_celebrate_confetti)))
            assertEquals("nothing that switches", null, switchedOn(s(R.string.nat_tidy_row)))
        }
        app(sample, "en", today, places) {
            assertTrue(all().toString(), has(s(R.string.set_drive)) && has(s(R.string.nat_web_only)))
            assertEquals("nothing that switches", null, switchedOn(s(R.string.set_drive)))
        }
    }

    @Test fun `in large text the rows and the window keep their size`() = both { lang ->
        app(SettingsTick(lang), lang, today, tasks, fontScale = 1.5f) {
            assertTrue(canClick(s(R.string.nat_tidy_row)))
            click(s(R.string.set_celebrate))
            for (choice in listOf(R.string.set_celebrate_confetti, R.string.set_celebrate_animals, R.string.set_celebrate_pixel, R.string.set_celebrate_off)) {
                assertTrue(touchSize(s(choice)) >= 48f)
            }
            assertTrue(canClick(s(R.string.set_celebrate_try)))
        }
    }

    // ---------- where the features exist ----------

    private fun context(flags: Map<String, Boolean>) = FeatureContext(FeatureList.buildFlags(playStore = false), ServerConfig(flags = flags), MemoryUserSwitches())

    @Test fun `driving mode and Tidy up follow the account, and stay where the app can switch them on again`() {
        // An older Tick: there when the account has it on, gone when it has not (the browser changes it).
        assertTrue(DriveFeature.available(context(mapOf("driveMode" to true))))
        assertFalse(DriveFeature.available(context(mapOf("driveMode" to false))))
        assertFalse("nobody logged in", DriveFeature.available(context(emptyMap())))
        assertTrue(ManagerFeature.available(context(emptyMap())))
        assertFalse(ManagerFeature.available(context(mapOf("tickmanager" to false))))
        // A Tick that takes settings from the app: the feature stays for its switch in Settings.
        assertTrue(DriveFeature.available(context(mapOf("driveMode" to false, "appSettings" to true))))
        assertTrue(ManagerFeature.available(context(mapOf("tickmanager" to false, "appSettings" to true))))
        // But what the feature does follows the account.
        assertFalse(DriveFeature.on(ServerConfig(flags = mapOf("driveMode" to false, "appSettings" to true))))
        assertFalse(ManagerFeature.shown(ServerConfig(flags = mapOf("tickmanager" to false, "appSettings" to true))))
        assertTrue(ManagerFeature.shown(ServerConfig.NONE))
    }
}
