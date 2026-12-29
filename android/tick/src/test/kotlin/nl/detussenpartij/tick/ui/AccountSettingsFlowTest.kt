package nl.detussenpartij.tick.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.design.TickDialogInScreen
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.nav.Navigator
import nl.detussenpartij.tick.core.settings.TimeZones
import nl.detussenpartij.tick.feature.settings.AccountNote
import nl.detussenpartij.tick.feature.devices.DevicesScreen
import nl.detussenpartij.tick.feature.reminders.OverdueSettings
import nl.detussenpartij.tick.feature.timeprefs.TimePrefsPart
import nl.detussenpartij.tick.feature.timeprefs.TimePrefsSettings
import nl.detussenpartij.tick.feature.timeprefs.ZoneChooser
import nl.detussenpartij.tick.logic.WeekStart
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.screenshots.SettingsTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalTime
import java.time.ZoneId

/**
 * The settings that live on the account, on a (Robolectric) screen with the app's real texts, data layer and sync,
 * against a small Tick server in memory ([SettingsTick]): the settings of time, the overdue reminder and the screen
 * "Devices", in the groups of Settings and by themselves. What a tap does, on the screen, in what the rest of the app reads, and on the
 * server. The rules without a screen: AccountSettingsTest, TimeZonesTest and DevicesTest in `:core`.
 *
 * A tap is the action a screen reader would do on the element with that name, so these also hold the rows to their
 * labels and their state (a row that cannot be changed is not offered as a button).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AccountSettingsFlowTest {
    private val webOnly = "For now this can only be changed in Tick in your browser."
    private val onlineOnly = "Can only be changed while online"
    private val relogin = "Log in again to change this."
    private val reminderAt = "%s, if you only pick a date"

    /** Where the screens asked the app to go. */
    private val opened = ArrayList<Pair<String, String?>>()
    private val navigator = object : Navigator {
        override fun open(id: String, arg: String?) {
            opened += id to arg
        }

        override fun back(): Boolean = false
    }

    @Before fun fresh() {
        nothingSaid()
        opened.clear()
    }

    private fun toast(): String? = saidLast()

    /** A block of Settings, as that screen holds it: in a column that scrolls. */
    private fun stage(s: SettingsTick, lang: String = "en", content: @Composable () -> Unit, act: AppStage.() -> Unit) =
        screen(s, lang, content = { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { content() } }, act = act)

    /** A screen of its own, which fills the window and scrolls itself. */
    private fun screen(s: SettingsTick, lang: String = "en", content: @Composable () -> Unit, act: AppStage.() -> Unit) =
        appStage(s.tick, lang, dialogs = true, content = { CompositionLocalProvider(LocalNavigator provides navigator) { content() } }, act = act)

    /** Everything about time under each other, as "Notifications and places" and "Calendar and time" draw it. */
    @Composable private fun Time() {
        AccountNote()
        TimePrefsSettings(TimePrefsPart.REMINDER)
        TimePrefsSettings(TimePrefsPart.TIME)
    }

    @Composable private fun Overdue() {
        AccountNote()
        OverdueSettings()
    }

    /** Opens the window of [row] and chooses [value] in it. */
    private fun AppStage.pick(row: String, value: String) {
        click(row)
        click(value)
    }

    // ── Time ──

    @Test fun `Time - the rows show what the server has, and another first day of the week is saved at once`() {
        val s = SettingsTick(setup = { reminderTime = "07:30"; dayReset = "05:00" })
        stage(s, content = { Time() }) {
            assertTrue(all().toString(), has("Europe/Amsterdam"))
            assertTrue(has(reminderAt.format("07:30")))
            assertTrue("the sentence of the web app: After 05:00", has("After 05:00"))
            assertTrue(has("Monday") && !has("Sunday"))
            assertFalse(has(relogin))
            assertFalse(has(onlineOnly))

            click("Week starts on")
            assertTrue(isSelected("Monday") && !isSelected("Sunday"))
            click("Sunday")
            assertEquals("Saved", toast())
            assertEquals("sun", s.server.weekStart)
            assertEquals("""PATCH /api/settings {"weekStart":"sun"}""", s.server.asked.single())
            assertTrue(has("Sunday") && !has("Monday"))
            assertEquals("the pickers follow at once", WeekStart.SUN, runBlocking { s.tick.repo.dayPrefs.first().weekStart })
            // Choosing what is chosen already asks nothing.
            click("Week starts on")
            assertTrue(isSelected("Sunday"))
            click("Cancel")
            click("Week starts on")
            click(all().last { it == "Sunday" })
            assertEquals(1, s.server.asked.size)
        }
    }

    @Test fun `Time - the zone of this phone on top of the window, or another from the list`() {
        val phone = TimeZones.ofPhone()
        val far = if (phone == "Asia/Tokyo") "America/Lima" else "Asia/Tokyo"
        val s = SettingsTick(setup = { timeZone = far })
        stage(s, content = { Time() }) {
            assertTrue(has(far))
            click("Time zone")
            assertTrue("with the zone it is: ${all()}", has("From this device") && has(phone))
            click("From this device")
            assertEquals("Saved", toast())
            assertEquals(phone, s.server.timeZone)
            assertEquals(ZoneId.of(phone), runBlocking { s.tick.repo.timeZone.first() })
            assertFalse("the window closed", has("From this device"))
            assertTrue(has(phone))

            // The list, in a window of its own: search by place.
            click("Time zone")
            type("Search for a place", "atlantis")
            assertTrue(has("No time zone found."))
            type("Search for a place", "new york")
            assertTrue(has("America/New_York"))
            assertFalse(has("Europe/Amsterdam") && phone != "Europe/Amsterdam")
            click("America/New_York")
            assertFalse("the window closed", has("Search for a place"))
            assertEquals("America/New_York", s.server.timeZone)
            assertTrue(has("America/New_York"))
            assertEquals(ZoneId.of("America/New_York"), runBlocking { s.tick.repo.timeZone.first() })

            // Cancel asks nothing.
            val before = s.server.asked.size
            click("Time zone")
            click("Cancel")
            assertFalse(has("Search for a place"))
            assertEquals(before, s.server.asked.size)
        }
    }

    @Test fun `Time - a time is picked in a window - the hour, then the minutes`() {
        val s = SettingsTick()
        stage(s, content = { Time() }) {
            click("Reminder without a time")
            click("7 o’clock")
            click("07:15")
            assertFalse("the window closed", has("7 o’clock"))
            assertEquals("Saved", toast())
            assertEquals("07:15", s.server.reminderTime)
            assertTrue(has(reminderAt.format("07:15")))
            assertEquals(LocalTime.of(7, 15), runBlocking { s.tick.repo.dayPrefs.first().defaultTime })

            click("When does a task expire?")
            assertTrue("what it is, in the window", has("A repeating task with “and” that is still waiting then moves on to its next time"))
            click("3 o’clock")
            click("03:30")
            assertEquals("03:30", s.server.dayReset)
            assertTrue(has("After 03:30"))
            assertEquals(listOf("""PATCH /api/settings {"reminderTime":"07:15"}""", """PATCH /api/settings {"dayReset":"03:30"}"""), s.server.asked)
        }
    }

    @Test fun `Time - a change the server refuses puts the old value back and says why`() {
        val s = SettingsTick(setup = { refuseChange = true })
        stage(s, content = { Time() }) {
            pick("Week starts on", "Sunday")
            assertEquals(webOnly, toast())
            assertTrue(has("Monday") && !has("Sunday"))
            assertEquals(WeekStart.MON, runBlocking { s.tick.repo.dayPrefs.first().weekStart })
            assertTrue("the server was reached: the rows stay open", canClick("Week starts on"))
        }
    }

    @Test fun `Time - without a connection the rows show what the phone has and cannot be changed`() {
        val s = SettingsTick(setup = { reminderTime = "07:30" })
        s.tick.server.offline = true
        stage(s, content = { Time() }) {
            for (value in listOf("Europe/Amsterdam", reminderAt.format("07:30"), "Monday", "After 04:00")) assertTrue("$value: ${all()}", has("$value · $onlineOnly"))
            for (row in listOf("Time zone", "Reminder without a time", "When does a task expire?", "Week starts on")) assertFalse(row, canClick(row))
            assertFalse(has(relogin))
            assertEquals(emptyList<String>(), s.server.asked)
        }
    }

    @Test fun `Time - the connection drops while the block is open - the change comes back and the rows close`() {
        val s = SettingsTick()
        stage(s, content = { Time() }) {
            click("Week starts on")
            s.tick.server.offline = true
            click("Sunday")
            assertEquals("Saving failed: $onlineOnly", toast())
            assertTrue(all().toString(), has("Monday · $onlineOnly"))
            assertFalse(canClick("Week starts on"))
        }
    }

    @Test fun `Time - an older login reads the settings and is asked to log in again`() {
        val s = SettingsTick(app = false, setup = { reminderTime = "07:30" })
        stage(s, content = { Time() }) {
            assertTrue(has(relogin))
            assertTrue(has("What you changed on this phone is sent first."))
            assertTrue("what the sync brought is shown", has(reminderAt.format("07:30")))
            for (row in listOf("Time zone", "Reminder without a time", "When does a task expire?", "Week starts on")) assertFalse(row, canClick(row))
            assertFalse(has(onlineOnly))

            click("Log in again")
            assertEquals("the app's own login, for the same Tick", listOf(Dest.LOGIN to SampleTick.BASE), opened)
            assertEquals(emptyList<String>(), s.server.asked)
        }
    }

    @Test fun `Time - in Dutch`() {
        val s = SettingsTick("nl")
        stage(s, lang = "nl", content = { Time() }) {
            assertTrue(all().toString(), has("Tijdzone"))
            assertTrue(has("Herinnering zonder tijd"))
            assertTrue("Na 04:00 uur", has("Na 04:00 uur"))
            assertTrue(has("Maandag"))
            pick("Week begint op", "Zondag")
            assertEquals("Opgeslagen", toast())
        }
    }

    @Test fun `the list of time zones - the one that is set is marked, and picking it again is a pick like any other`() {
        val picked = ArrayList<String>()
        var closed = 0
        val zones = listOf("America/New_York", "Asia/Tokyo", "Europe/Amsterdam")
        screen(SettingsTick(), content = { TickDialogInScreen(onDismiss = {}, title = "Time zone") { ZoneChooser("Asia/Tokyo", "Europe/Amsterdam", zones, onDismiss = { closed++ }) { picked += it } } }) {
            assertTrue(isSelected("Asia/Tokyo"))
            assertFalse(isSelected("Europe/Amsterdam"))
            type("Search for a place", "EUROPE ams")
            assertFalse(has("Asia/Tokyo"))
            click("Europe/Amsterdam", last = true)
            click("From this device")
            assertEquals(listOf("Europe/Amsterdam", "Europe/Amsterdam"), picked)
            click("Cancel")
            assertEquals(1, closed)
        }
    }

    // ── The overdue reminder ──

    @Test fun `the overdue reminder - off and on again with the time it had, and another time`() {
        val s = SettingsTick(setup = { overdueTime = "07:30" })
        val name = "Overdue tasks"
        stage(s, content = { Overdue() }) {
            assertTrue(all().toString(), isOn(name))
            assertTrue(has("Every day at 07:30"))

            click(name)
            assertEquals("Saved", toast())
            assertEquals(null, s.server.overdueTime)
            assertFalse(isOn(name))
            assertTrue(has("Off"))

            click(name)
            assertEquals("07:30", s.server.overdueTime)
            assertTrue(isOn(name))

            click("Every day at 07:30")
            assertTrue("what it is, in the window", has("Check off or move to tomorrow, straight from the notification"))
            click("18 o’clock")
            click("18:45")
            assertEquals("18:45", s.server.overdueTime)
            assertTrue(has("Every day at 18:45"))
            assertEquals(
                listOf("""PATCH /api/settings {"overdueTime":null}""", """PATCH /api/settings {"overdueTime":"07:30"}""", """PATCH /api/settings {"overdueTime":"18:45"}"""),
                s.server.asked,
            )
        }
    }

    @Test fun `the overdue reminder - a time that is picked while it is off turns it on`() {
        val s = SettingsTick(setup = { overdueTime = null })
        stage(s, content = { Overdue() }) {
            assertFalse(isOn("Overdue tasks"))
            click("Off")
            click("Cancel")
            assertEquals("Cancel changes nothing", emptyList<String>(), s.server.asked)
            click("Off")
            click("18 o’clock")
            turn(891)
            click("18:45")
            assertEquals("18:45", s.server.overdueTime)
            assertTrue(isOn("Overdue tasks") && has("Every day at 18:45"))
        }
    }

    @Test fun `the overdue reminder - refused, offline, an older login and an older Tick`() {
        val name = "Overdue tasks"
        val refused = SettingsTick(setup = { refuseChange = true })
        stage(refused, content = { Overdue() }) {
            click(name)
            assertEquals(webOnly, toast())
            assertTrue("back on", isOn(name))
        }

        val offline = SettingsTick()
        offline.tick.server.offline = true
        stage(offline, content = { Overdue() }) {
            assertTrue(isOn(name))
            assertFalse(canClick(name))
            assertTrue(has("Every day at 09:00 · $onlineOnly"))
        }

        val old = SettingsTick(app = false)
        stage(old, content = { Overdue() }) {
            assertTrue(has(relogin))
            assertFalse(canClick(name))
            assertTrue(canClick("Log in again"))
        }

        // A Tick from before the app could change settings: the rows are not there (the web app has them).
        val olderTick = SettingsTick(setup = { appSettings = false })
        stage(olderTick, content = { Overdue() }) {
            assertFalse(all().toString(), has(name))
            assertFalse(has(relogin))
        }
    }

    // ── Devices ──

    // ── In the app ──

    @Test fun `Settings has them in their groups - the notifications, the time, the devices - and asks the server for what it shows`() {
        val s = SettingsTick()
        appStage(s.tick, dialogs = true, content = { Settings(s) }) {
            assertTrue("nothing of a group itself on the start screen", "Week starts on" !in all() && "Every day at 09:00" !in all())
            assertEquals("the line about overdue tasks asks once: a sync does not bring that", 1, s.server.reads)

            click("Date and time")
            assertTrue(all().toString(), has("Week starts on") && has("Monday") && has("When does a task expire?") && has("Time zone"))
            assertFalse("that is with the notifications", has("Reminder without a time"))
            back()

            click("Overdue tasks at 09:00")
            assertTrue(all().toString(), has("Overdue tasks") && has("Reminder without a time"))
            back()
            assertEquals("the screens did not ask again", 1, s.server.reads)

            // The row of Devices opens the screen itself.
            click("tick.example.com")
            click("Devices")
            assertTrue(all().toString(), has("Android phones") && all().any { it.startsWith("This phone · ") })
            back()
            back()
            assertTrue(has("Date and time"))
        }
    }

    @Test fun `Settings on a Tick from before the app could change settings has none of it`() {
        val s = SettingsTick(setup = { appSettings = false })
        appStage(s.tick, dialogs = true, content = { Settings(s) }) {
            assertFalse("nothing under Date and time, so it is not there: ${all()}", has("Date and time"))
            click("tick.example.com")
            assertFalse("no row for Devices", has("Devices"))
            back()
            click("Reminders and counter")
            assertFalse(all().toString(), has("Overdue tasks") || has("Reminder without a time"))
            assertEquals(0, s.server.reads)
        }
    }

    /** The app's shell with Settings open. */
    @Composable private fun Settings(s: SettingsTick) {
        val backStack = remember { BackStack(Screen.Destination(Dest.TODAY)).also { it.push(Screen.Destination(Dest.SETTINGS)) } }
        Shell(s.tick.features, backStack, remember { DrawerState(DrawerValue.Closed) })
    }

    @Test fun `Devices - this phone first and marked, what each phone told, and a browser is removed after a question`() {
        val s = SettingsTick()
        screen(s, content = { DevicesScreen() }) {
            val said = all()
            assertTrue(said.toString(), has("Android phones"))
            assertTrue("this phone first: $said", said.indexOf("Pixel 9 (Tick Next) (Pixel 9)") < said.indexOf("Alex's phone (Galaxy A55)"))
            assertTrue(has("This phone · last seen Wed, 9 Jan, 11:10 · notifications on · location: always · app 2.0.0"))
            assertTrue(has("last seen Tue, 8 Jan, 20:42 · notifications off · location: only while in use · app 1.15.22"))
            assertTrue(said.any { "Notifications are off for Tick. Open Settings → Apps → Tick → Notifications and turn them on." in it })
            assertTrue(has("Phone (from the setup)"))
            assertTrue(has("not seen yet · status needs the Tick Android app 1.2 or newer"))
            assertTrue(has("Browsers with notifications"))
            assertTrue(has("Firefox on Linux"))
            assertTrue(has("Signed up on 18 Nov 2029"))
            assertTrue(has("Safari on iPhone"))

            // Cancel leaves it.
            click("Firefox on Linux")
            assertTrue(has("Remove this browser?"))
            click("Cancel")
            assertEquals(2, s.server.browsers.size)

            click("Firefox on Linux")
            click("Remove")
            assertFalse(has("Remove this browser?"))
            assertEquals(listOf("https://push.example/safari"), s.server.browsers.map { it.first })
            assertEquals("""DELETE /api/push/subscribe {"endpoint":"https://push.example/firefox"}""", s.server.asked.single())
            assertFalse("the list was asked again", has("Firefox on Linux"))
            assertTrue(has("Safari on iPhone"))
        }
    }

    @Test fun `Devices - without browsers that block is not there, and removing that fails says so`() {
        val none = SettingsTick(setup = { browsers.clear(); phones = false })
        screen(none, content = { DevicesScreen() }) {
            assertTrue(has("No phone linked yet."))
            assertFalse(has("Browsers with notifications"))
        }

        val refused = SettingsTick(setup = { refuseChange = true })
        screen(refused, content = { DevicesScreen() }) {
            click("Safari on iPhone")
            click("Remove")
            assertEquals("not allowed with this sign-in", toast())
            assertTrue(has("Safari on iPhone"))
        }
    }

    @Test fun `Devices - only with a connection, and Try again asks again`() {
        val s = SettingsTick()
        s.tick.server.offline = true
        screen(s, content = { DevicesScreen() }) {
            assertTrue(all().toString(), has(onlineOnly))
            assertFalse(has("Android phones"))
            s.tick.server.offline = false
            click("Try again")
            assertTrue(has("Android phones"))
            assertFalse(has(onlineOnly))
        }
    }

    @Test fun `Devices - an older login is asked to log in again, and an older Tick keeps the list in the web app`() {
        val old = SettingsTick(app = false)
        screen(old, content = { DevicesScreen() }) {
            assertTrue(has("Log in again to open this page."))
            assertFalse(has("Android phones"))
            click("Log in again")
            assertEquals(listOf(Dest.LOGIN to SampleTick.BASE), opened)
        }
        val olderTick = SettingsTick(setup = { appSettings = false })
        screen(olderTick, content = { DevicesScreen() }) {
            assertTrue(has(webOnly))
            assertFalse(has("Android phones"))
        }
    }
}
