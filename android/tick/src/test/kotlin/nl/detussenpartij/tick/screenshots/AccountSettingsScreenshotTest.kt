package nl.detussenpartij.tick.screenshots

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.TimeChooser
import nl.detussenpartij.tick.core.design.TickDialogInScreen
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.notify.PushState
import nl.detussenpartij.tick.core.settings.AccountPrefs
import nl.detussenpartij.tick.core.settings.BrowserDevice
import nl.detussenpartij.tick.core.settings.DevicesAnswer
import nl.detussenpartij.tick.core.settings.PhoneDevice
import nl.detussenpartij.tick.core.settings.PhoneStatus
import nl.detussenpartij.tick.core.settings.SettingsGate
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.devices.DevicesFeature
import nl.detussenpartij.tick.feature.devices.DevicesScreenContent
import nl.detussenpartij.tick.feature.devices.DevicesSettingsContent
import nl.detussenpartij.tick.feature.devices.DevicesText
import nl.detussenpartij.tick.feature.devices.DevicesView
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.feature.reminders.OverdueContent
import nl.detussenpartij.tick.feature.reminders.OverdueView
import nl.detussenpartij.tick.feature.reminders.RemindersSettingsContent
import nl.detussenpartij.tick.feature.reminders.RemindersStatus
import nl.detussenpartij.tick.feature.timeprefs.TimePrefsActions
import nl.detussenpartij.tick.feature.timeprefs.TimePrefsContent
import nl.detussenpartij.tick.feature.timeprefs.TimePrefsFeature
import nl.detussenpartij.tick.feature.timeprefs.TimePrefsView
import nl.detussenpartij.tick.feature.timeprefs.ZoneChooser
import nl.detussenpartij.tick.logic.WeekStart
import nl.detussenpartij.tick.ui.Screen
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * Milestone 6A drawn to PNG files: the block "Time" of Settings in its states, the daily reminder of overdue tasks in
 * the Notifications block, the screen "Devices" (in the app's shell as it opens, and whole) with its block in
 * Settings, the windows to choose a time zone and a time, and Tidy up for a login that must log in again. For people
 * to look at; see [ScreenshotTest] for how to run it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class AccountSettingsScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))
    private val shots = ScreenshotTest()
    private val looks = listOf("en" to false, "en" to true, "nl" to false, "nl" to true)

    private val prefs = AccountPrefs("Europe/Amsterdam", LocalTime.of(9, 0), LocalTime.of(4, 0), WeekStart.MON, LocalTime.of(9, 0))

    // ---------- Time ----------

    @Test fun `Time - as it opens, and with the phone in another zone than the setting`() {
        for ((lang, night) in looks) capture("timeprefs", lang, night, height = 1250) {
            Block(TimePrefsFeature.settingsSection.title()) { TimePrefsContent(TimePrefsView(prefs, SettingsGate.OPEN, phoneZone = "Europe/Amsterdam"), TimePrefsActions()) }
            Block(TimePrefsFeature.settingsSection.title()) {
                TimePrefsContent(
                    TimePrefsView(prefs.copy(timeZone = "America/Argentina/Buenos_Aires", reminderTime = LocalTime.of(7, 30), weekStart = WeekStart.SUN), SettingsGate.OPEN, phoneZone = "Europe/Amsterdam"),
                    TimePrefsActions(),
                )
            }
        }
    }

    @Test fun `Time - large text`() {
        capture("timeprefs", "nl", false, height = 1150, fontScale = 1.5f) {
            Block(TimePrefsFeature.settingsSection.title()) {
                TimePrefsContent(TimePrefsView(prefs.copy(timeZone = "America/Argentina/Buenos_Aires"), SettingsGate.OPEN, phoneZone = "Europe/Amsterdam"), TimePrefsActions())
            }
        }
        capture("timeprefs", "en", true, height = 1150, fontScale = 1.5f) {
            Block(TimePrefsFeature.settingsSection.title()) { TimePrefsContent(TimePrefsView(prefs, SettingsGate.NEEDS_LOGIN, phoneZone = "Europe/Amsterdam"), TimePrefsActions()) }
        }
    }

    @Test fun `Time - without a connection, for an older login, and while a change is on its way`() {
        for ((lang, night) in looks) capture("timeprefs-closed", lang, night, height = 1900) {
            val title = TimePrefsFeature.settingsSection.title()
            Block(title) { TimePrefsContent(TimePrefsView(prefs, SettingsGate.OFFLINE, phoneZone = "Asia/Tokyo"), TimePrefsActions()) }
            Block(title) { TimePrefsContent(TimePrefsView(prefs, SettingsGate.NEEDS_LOGIN, phoneZone = "Asia/Tokyo"), TimePrefsActions()) }
            Block(title) { TimePrefsContent(TimePrefsView(prefs.copy(weekStart = WeekStart.SUN), SettingsGate.OPEN, saving = true, phoneZone = "Asia/Tokyo"), TimePrefsActions()) }
        }
    }

    @Test fun `the window to choose a time zone - the list and a search`() {
        val zones = listOf(
            "America/Argentina/Buenos_Aires", "America/New_York", "Asia/Tokyo", "Europe/Amsterdam", "Europe/Berlin", "Europe/Brussels", "Europe/London", "Europe/Paris",
            "Pacific/Auckland", "UTC",
        )
        for ((lang, night) in looks) shots.shot("timeprefs-zone", lang, night, SettingsTick(lang).tick) {
            TickDialogInScreen(onDismiss = {}, title = stringResource(R.string.set_timezone)) { ZoneChooser("Europe/Amsterdam", zones, onDismiss = {}) {} }
        }
        shots.shot("timeprefs-zone", "nl", false, SettingsTick("nl").tick, fontScale = 1.5f) {
            TickDialogInScreen(onDismiss = {}, title = stringResource(R.string.set_timezone)) { ZoneChooser("Europe/Amsterdam", zones, onDismiss = {}) {} }
        }
    }

    @Test fun `the window to choose a time`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) shots.shot("timeprefs-time", lang, night, SettingsTick(lang).tick) {
            TickDialogInScreen(onDismiss = {}, title = stringResource(R.string.set_reminder_time)) { TimeChooser(LocalTime.of(9, 0), onDismiss = {}) {} }
        }
        shots.shot("timeprefs-time", "nl", false, SettingsTick("nl").tick, fontScale = 1.5f) {
            TickDialogInScreen(onDismiss = {}, title = stringResource(R.string.set_day_reset)) { TimeChooser(LocalTime.of(4, 0), onDismiss = {}) {} }
        }
    }

    // ---------- the overdue reminder, in the Notifications block ----------

    @Test fun `Notifications - with the daily reminder of overdue tasks, on and off`() {
        val status = RemindersStatus(allowed = true, exact = true, push = PushState.ON)
        for ((lang, night) in looks) capture("overdue", lang, night, height = 1250) {
            Notifications(status) { OverdueContent(OverdueView(LocalTime.of(9, 0), SettingsGate.OPEN), onChange = {}, onLogin = {}) }
            Notifications(status) { OverdueContent(OverdueView(null, SettingsGate.OPEN), onChange = {}, onLogin = {}) }
        }
        capture("overdue", "nl", false, height = 1100, fontScale = 1.5f) {
            Notifications(status) { OverdueContent(OverdueView(LocalTime.of(18, 45), SettingsGate.OPEN), onChange = {}, onLogin = {}) }
        }
    }

    @Test fun `Notifications - the overdue reminder without a connection and for an older login`() {
        val status = RemindersStatus(allowed = true, exact = true, push = PushState.ON)
        for ((lang, night) in listOf("en" to false, "nl" to true)) capture("overdue-closed", lang, night, height = 1350) {
            Notifications(status) { OverdueContent(OverdueView(LocalTime.of(9, 0), SettingsGate.OFFLINE), onChange = {}, onLogin = {}) }
            Notifications(status) { OverdueContent(OverdueView(LocalTime.of(9, 0), SettingsGate.NEEDS_LOGIN), onChange = {}, onLogin = {}) }
        }
    }

    /** The Notifications block as Settings draws it: the rows of the phone, then the rows of the account. */
    @Composable private fun Notifications(status: RemindersStatus, account: @Composable () -> Unit) {
        Block(stringResource(R.string.set_notifications)) {
            RemindersSettingsContent(status, onTest = {}, onOpenNotificationSettings = {}, onOpenExactSetting = {})
            account()
        }
    }

    // ---------- Devices ----------

    @Test fun `the Devices screen in the app, as its block in Settings opens it`() {
        val stack = arrayOf(Screen.Destination(Dest.TODAY), Screen.Destination(Dest.SETTINGS), Screen.Destination(DevicesFeature.SCREEN))
        shots.everyLook { lang, night -> shots.shell("devices-shell", lang, night, *stack, sample = { SettingsTick(it).tick }) }
        shots.shell("devices-shell", "nl", false, *stack, fontScale = 1.5f, sample = { SettingsTick(it).tick })
    }

    @Test fun `the Devices screen, whole`() {
        for ((lang, night) in looks) capture("devices", lang, night, height = 640) { DevicesScreenContent(listed(lang), {}, {}, {}) }
        capture("devices", "nl", false, height = 960, fontScale = 1.5f) { DevicesScreenContent(listed("nl"), {}, {}, {}) }
    }

    @Test fun `the Devices screen while it loads, without a connection, when it failed, for an older login, and with a phone alone`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) capture("devices-states", lang, night, height = 1500) {
            Part(90) { DevicesScreenContent(DevicesView.Loading, {}, {}, {}) }
            Part(190) { DevicesScreenContent(DevicesView.Offline, {}, {}, {}) }
            Part(190) { DevicesScreenContent(DevicesView.Failed(if (lang == "nl") "Er ging iets mis op de server" else "Something went wrong on the server"), {}, {}, {}) }
            Part(260) { DevicesScreenContent(DevicesView.NeedsLogin, {}, {}, {}) }
            Part(120) { DevicesScreenContent(DevicesView.WebOnly, {}, {}, {}) }
            Part(260) { DevicesScreenContent(listed(lang).let { it.copy(phones = it.phones.filter { p -> p.current }, browsers = emptyList()) }, {}, {}, {}) }
        }
    }

    @Test fun `the Devices block in Settings`() {
        for ((lang, night) in looks) capture("devices-block", lang, night, height = 300) {
            Block(DevicesFeature.settingsSection.title()) { DevicesSettingsContent(onOpen = {}) }
        }
    }

    @Composable private fun listed(lang: String): DevicesView.Listed {
        val nl = lang == "nl"
        val context: Context = LocalContext.current
        val firefox = BrowserDevice("https://push.example/firefox", "Firefox", "Linux", Instant.parse("2029-11-18T09:30:00Z"))
        val safari = BrowserDevice("https://push.example/safari", "Safari", "iPhone", Instant.parse("2029-12-02T17:05:00Z"))
        val phones = listOf(
            PhoneDevice("k-old", if (nl) "Telefoon van Alex" else "Alex's phone", Instant.parse("2030-01-08T19:42:00Z"), PhoneStatus("Galaxy A55", false, "foreground", "1.15.22"), current = false),
            PhoneDevice("k-mine", "Pixel 9 (Tick Next)", Instant.parse("2030-01-09T10:10:00Z"), PhoneStatus("Pixel 9", true, "always", "2.0.0"), current = true),
            PhoneDevice("k-setup", null, null, null, current = false),
        )
        return DevicesText.listed(context, DevicesAnswer.Ok(listOf(firefox, safari), phones), Instant.ofEpochMilli(NOW), TaskTimes(ZoneId.of("Europe/Amsterdam"), lang))
    }

    // ---------- Tidy up for a login that must log in again ----------

    @Test fun `Tidy up - the days only show for an older login, with Log in again`() {
        val stack = arrayOf(Screen.Destination(Dest.TASKS, TaskView.All.arg), Screen.Destination(ManagerFeature.DEST))
        fun sample(): (String) -> SampleTick = { lang ->
            RuntimeEnvironment.getApplication().getSharedPreferences("tick.manager", Context.MODE_PRIVATE).edit().putBoolean("introSeen", true).commit()
            PlanTick(lang, setup = { appSettings = true }).tick
        }
        shots.shell("manager-relogin", "en", false, *stack, sample = sample())
        shots.shell("manager-relogin", "nl", true, *stack, sample = sample())
        shots.shell("manager-relogin", "nl", false, *stack, fontScale = 1.5f, sample = sample())
    }

    // ---------- how these are drawn ----------

    /** A screen that fills its window, in a piece of the picture of [height] dp. */
    @Composable private fun Part(height: Int, content: @Composable () -> Unit) {
        Box(Modifier.fillMaxWidth().height(height.dp)) { content() }
    }

    /** A block as the Settings screen draws one: its title, then its content on a card. */
    @Composable private fun Block(title: String, content: @Composable () -> Unit) {
        Column(Modifier.fillMaxWidth().padding(TickTheme.spacing.page), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.gap)) {
            Text(title, style = TickTheme.type.heading, color = TickTheme.colors.text)
            Column(
                Modifier.fillMaxWidth().background(TickTheme.colors.fill, TickTheme.shapes.card).padding(TickTheme.spacing.block),
                verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad),
            ) { content() }
        }
    }

    private fun capture(name: String, lang: String, night: Boolean, height: Int = 891, fontScale: Float = 1f, content: @Composable () -> Unit) {
        // With -PlargeText: the largest text, into its own folder (LargeText); higher, as these are whole blocks.
        val height = if (LargeText.on) height * 9 / 4 else height
        RuntimeEnvironment.setQualifiers("+$lang-w411dp-h${height}dp-${if (night) "night" else "notnight"}-420dpi")
        RuntimeEnvironment.setFontScale(LargeText.fontScale(fontScale))
        val font = if (fontScale == 1f || LargeText.on) "" else "-font${(fontScale * 100).toInt()}"
        try {
            captureRoboImage(File(LargeText.dir(dir), "$name-$lang-${if (night) "dark" else "light"}$font.png")) {
                TickTheme(textSize = LargeText.size) {
                    Column(Modifier.fillMaxWidth().background(TickTheme.colors.bg)) { content() }
                }
            }
        } finally {
            RuntimeEnvironment.setFontScale(1f)
        }
    }
}
