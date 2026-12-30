package nl.detussenpartij.tick.feature.settings

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.settings.SettingsGate
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.feature.manager.TidySwitch
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.screenshots.SettingsTick
import nl.detussenpartij.tick.ui.appStage
import nl.detussenpartij.tick.ui.saidLast
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Tidy up in Settings: its row on the page Tasks and its own page, with the days and the lists. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TidySettingsTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val today = Screen.Destination(Dest.TODAY)
    private val tasks = Screen.Destination(Dest.SETTINGS, SettingsBlocks.arg(SettingsGroup.Tasks))
    private val page = Screen.Destination(Dest.SETTINGS, "manager")
    private val name get() = s(R.string.bb_manager)
    private val use get() = s(R.string.nat_use_tidy)

    private fun app(sample: SettingsTick, lang: String, vararg screens: Screen, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(screens.toList())
        appStage(sample.tick, lang, dialogs = true, content = { Shell(sample.tick.features, stack) }) { act(stack) }
    }

    private fun both(flow: (lang: String) -> Unit) = listOf("en", "nl").forEach(flow)
    private fun patch(body: String) = "PATCH /api/settings $body"
    private fun SettingsTick.follow() = tick.features.setServerConfig(runBlocking { tick.repo.serverConfig.first() })

    @Test fun `it is on when the account and this phone have it on, and the switch puts both right`() {
        fun tidy(account: Boolean, phone: Boolean, gate: SettingsGate = SettingsGate.OPEN) = TidySwitch(account, phone, gate)
        assertEquals(listOf(true, false, false, false), listOf(tidy(true, true), tidy(true, false), tidy(false, true), tidy(false, false)).map { it.on })
        for ((switch, changes) in listOf(tidy(true, false) to (false to true), tidy(false, true) to (true to false), tidy(false, false) to (true to true))) {
            assertEquals("on: $switch", changes, switch.asksAccount(true) to switch.asksPhone(true))
        }
        assertEquals("off is for the account, the phone keeps its choice", true to false, tidy(true, true).let { it.asksAccount(false) to it.asksPhone(false) })
        assertTrue("only this phone: no connection needed", tidy(true, false, SettingsGate.OFFLINE).free)
        assertFalse(tidy(false, false, SettingsGate.OFFLINE).free || tidy(true, true, SettingsGate.OFFLINE).free || tidy(true, true, SettingsGate.NEEDS_LOGIN).free)
    }

    @Test fun `the words of the row open its page, the switch turns it off and on for the account`() = both { lang ->
        val sample = SettingsTick(lang)
        app(sample, lang, today, tasks) { stack ->
            assertTrue(all().toString(), has(s(R.string.nat_tidy_days, 30)))
            assertEquals(true, switchedOn(name))
            click(s(R.string.nat_tidy_days, 30))
            assertEquals(page, stack.current)
            assertEquals("opening changes nothing", emptyList<String>(), sample.server.asked.filter { it.startsWith("PATCH") })
            assertEquals(true, switchedOn(use))
            click(use)
            assertTrue(sample.server.asked.toString(), patch("""{"tickmanager":false}""") in sample.server.asked)
            assertEquals(s(R.string.set_saved), saidLast())
            assertEquals(false, switchedOn(use))
            sample.follow()
            back()
            assertTrue("Off: ${all()}", has(s(R.string.nat_now_off)) && !has(s(R.string.nat_tidy_days, 30)))
            assertEquals(false, switchedOn(name))
            back()
            assertFalse("no entry in the bar: ${all()}", has(name))
            stack.open(Dest.SETTINGS, "manager")
            settle()
            click(use)
            assertTrue(patch("""{"tickmanager":true}""") in sample.server.asked)
            sample.follow()
            back()
            assertTrue("the entry is back: ${all()}", has(name))
        }
    }

    @Test fun `off on this phone it says so, and on again turns on both`() = both { lang ->
        val sample = SettingsTick(lang)
        sample.tick.features.context.user.set(ManagerFeature.id, false)
        app(sample, lang, today, tasks) {
            assertTrue(all().toString(), has(s(R.string.nat_off_here)))
            assertTrue("the foot of the page says it once: ${all()}", has(s(R.string.nat_info_celebrate_tidy)))
            click(s(R.string.nat_off_here))
            assertEquals(false, switchedOn(use))
            click(use)
            assertEquals("the account had it on already", emptyList<String>(), sample.server.asked.filter { it.startsWith("PATCH") })
            assertTrue(sample.tick.features.isEnabled(ManagerFeature.id) && switchedOn(use) == true)
        }
        val off = SettingsTick(lang) { tickmanager = false }
        off.tick.features.context.user.set(ManagerFeature.id, false)
        app(off, lang, today, page) {
            click(use)
            assertTrue(patch("""{"tickmanager":true}""") in off.server.asked)
            assertTrue("and this phone", off.tick.features.isEnabled(ManagerFeature.id))
        }
    }

    @Test fun `refused by the server nothing changes, not on this phone either`() {
        val sample = SettingsTick("en") { tickmanager = false; refuseChange = true }
        sample.tick.features.context.user.set(ManagerFeature.id, false)
        app(sample, "en", today, page) {
            click(use)
            assertEquals(s(R.string.nat_web_only), saidLast())
            assertEquals(false, switchedOn(use))
            assertFalse(sample.tick.features.isEnabled(ManagerFeature.id))
        }
    }

    @Test fun `while it is off everything else on the page is there and rests`() = both { lang ->
        app(SettingsTick(lang) { tickmanager = false }, lang, today, page) {
            for (row in listOf(R.string.nat_tidy_go, R.string.nat_tidy_new, R.string.nat_tidy_seen).map { s(it) } + "Inbox") assertTrue("$row: ${all()}", has(row) && !canTap(row))
            assertTrue(canClick(use))
        }
    }

    @Test fun `without a connection the page shows what the phone has and only the way to Tidy up works`() = both { lang ->
        val sample = SettingsTick(lang)
        sample.tick.server.offline = true
        app(sample, lang, today, page) { stack ->
            for (row in listOf(use, s(R.string.nat_tidy_new), s(R.string.nat_tidy_seen), "Inbox")) assertTrue("$row: ${all()}", has(row) && !canTap(row))
            assertTrue("it says why: ${all()}", all().any { s(R.string.set_online_only) in it })
            click(s(R.string.nat_tidy_go))
            assertEquals(Dest.MANAGER, (stack.current as Screen.Destination).id)
        }
        val phoneOnly = SettingsTick(lang)
        phoneOnly.tick.features.context.user.set(ManagerFeature.id, false)
        phoneOnly.tick.server.offline = true
        app(phoneOnly, lang, today, page) {
            click(use)
            assertEquals("only this phone had it off", true, switchedOn(use))
        }
    }

    @Test fun `the days are chosen in a window, also a number of your own`() = both { lang ->
        val sample = SettingsTick(lang)
        app(sample, lang, today, page) {
            click(s(R.string.nat_tidy_new))
            assertTrue(isSelected(s(R.string.nat_days, 30)))
            click(s(R.string.nat_days, 60))
            assertTrue(sample.server.asked.toString(), patch("""{"reviewNewDays":60}""") in sample.server.asked)
            assertTrue(all().toString(), has(s(R.string.nat_tidy_new_after, 60)))

            click(s(R.string.nat_tidy_seen))
            click(s(R.string.nat_days_other))
            val field = s(R.string.nat_days_field)
            assertEquals("starts with what it is", "90", text(field))
            type(field, "0")
            click(s(R.string.map_save))
            assertTrue("why not: ${all()}", has(s(R.string.err_invalid_review_days)))
            assertEquals("and what was typed stays", "0", text(field))
            type(field, "12a")
            assertEquals("only digits", "0", text(field))
            type(field, "45")
            assertFalse(has(s(R.string.err_invalid_review_days)))
            turn(891)
            assertEquals("kept when the phone is turned", "45", text(field))
            turn(411)
            click(s(R.string.map_save))
            assertTrue(patch("""{"reviewSeenDays":45}""") in sample.server.asked)
            assertTrue(all().toString(), has(s(R.string.nat_tidy_seen_after, 45)))
            click(s(R.string.nat_tidy_seen))
            assertTrue("a number of your own stands in the list: ${all()}", isSelected(s(R.string.nat_days, 45)) && has(s(R.string.nat_days, 30)) && has(s(R.string.nat_days, 60)))
        }
        app(SettingsTick(lang) { newDays = 1; seenDays = 1 }, lang, today, page) { assertTrue(all().toString(), has(s(R.string.nat_tidy_new_after_one)) && has(s(R.string.nat_tidy_seen_after_one))) }
    }

    @Test fun `a number that could not be saved stays in the window`() {
        val sample = SettingsTick("en") { refuseChange = true }
        app(sample, "en", today, page) {
            click(s(R.string.nat_tidy_new))
            click(s(R.string.nat_days_other))
            type(s(R.string.nat_days_field), "45")
            click(s(R.string.map_save))
            assertEquals("45", text(s(R.string.nat_days_field)))
            click(s(R.string.dialog_cancel))
            assertTrue("and what was set still is: ${all()}", has(s(R.string.nat_tidy_new_after, 30)))
        }
    }

    @Test fun `each list has a switch`() = both { lang ->
        val sample = SettingsTick(lang)
        app(sample, lang, today, page) {
            assertEquals(true, switchedOn("Inbox"))
            click("Inbox")
            assertTrue(sample.server.asked.toString(), sample.server.asked.any { it.startsWith("PUT /api/review/lists/") && """"include":false""" in it })
        }
    }

    @Test fun `on a Tick that takes settings from the browser only there is no switch, and the page opens`() {
        app(SettingsTick("en") { appSettings = false }, "en", today, tasks) { stack ->
            assertEquals(null, switchedOn(name))
            click(s(R.string.nat_tidy_days, 30))
            assertEquals(page, stack.current)
            assertFalse(canClick(use) || canClick(s(R.string.nat_tidy_new)))
        }
    }
}
