package nl.detussenpartij.tick.screenshots

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.location.LocationManager
import android.os.PowerManager
import android.provider.CalendarContract
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File
import nl.detussenpartij.tick.FakeCalendars
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.BOX_GAP
import nl.detussenpartij.tick.core.design.ChoiceRow
import nl.detussenpartij.tick.core.design.FactRow
import nl.detussenpartij.tick.core.design.InfoLine
import nl.detussenpartij.tick.core.design.LargeSwitch
import nl.detussenpartij.tick.core.design.OpenRow
import nl.detussenpartij.tick.core.design.RowButton
import nl.detussenpartij.tick.core.design.RowDensity
import nl.detussenpartij.tick.core.design.RowGroup
import nl.detussenpartij.tick.core.design.RowHeading
import nl.detussenpartij.tick.core.design.RowIcon
import nl.detussenpartij.tick.core.design.RowTint
import nl.detussenpartij.tick.core.design.SplitRow
import nl.detussenpartij.tick.core.design.SwitchRow
import nl.detussenpartij.tick.core.design.TextSize
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.WarningCard
import nl.detussenpartij.tick.core.design.WarningGroup
import nl.detussenpartij.tick.core.design.WarningRow
import nl.detussenpartij.tick.core.design.settingsPage
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.settings.SettingsBlocks
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowContentResolver

/**
 * Settings as a whole and how the app looks (milestone 6): the start screen, the groups and the pages in them,
 * the search, What's new, Help, the wide window, and the colour theme Retro on the screens a person sees
 * most. Light and dark, in English and Dutch. Run with `./gradlew :tick:testDebugUnitTest -Pscreenshots`.
 *
 * The start screen on an older Tick is `settings-*` in [ScreenshotTest].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class SettingsScreenshotTest {
    private val shots = ScreenshotTest()

    private val today = Screen.Destination(Dest.TODAY)
    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private fun settings(block: String? = null) = Screen.Destination(Dest.SETTINGS, block)
    private val help = Screen.Destination("help")

    private fun retro(lang: String) = SampleTick(lang).also { tick -> tick.look.change { it.copy(palette = "retro") } }
    private fun unseen(lang: String) = SampleTick(lang).also { it.newsSeen = null }

    // ---------- the start screen, the groups and the pages ----------

    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))

    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun group(group: SettingsGroup) = settings(SettingsBlocks.arg(group))

    /** A Tick that has everything, on a phone that allows everything Tick asks for but what [refuse] names. */
    private fun full(lang: String, vararg refuse: String): SampleTick {
        val app = RuntimeEnvironment.getApplication()
        val all = listOf(
            Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION,
            Manifest.permission.ACTIVITY_RECOGNITION, Manifest.permission.READ_CALENDAR, "android.permission.RECORD_AUDIO",
        )
        shadowOf(app).grantPermissions(*all.toTypedArray())
        shadowOf(app).denyPermissions(*refuse)
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(true)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
        shadowOf(app.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, true)
        shadowOf(android.appwidget.AppWidgetManager.getInstance(app)).setRequestPinAppWidgetSupported(true)
        val nl = lang == "nl"
        val calendars = FakeCalendars().calendar(1, if (nl) "Werk" else "Work", "sam@example.com").calendar(2, if (nl) "Thuis" else "Home", "sam@example.com").calendar(3, if (nl) "Feestdagen" else "Holidays", "")
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, calendars)
        app.getSharedPreferences("tick", Context.MODE_PRIVATE).edit().putString("phoneCals", "1,2").putLong("phoneCalsSent", NOW).commit()
        return SettingsTick(lang) {
            places = listOf((if (nl) "Thuis" else "Home") to 200, (if (nl) "Supermarkt" else "Supermarket") to 150)
            aiUsage = 4200 to 20000
        }.tick.also { tick ->
            val flags = listOf("webLogin", "appSettings", "calendarFeeds", "makeSmaller", "aiDuration", "aiManager", "voiceTasks", "driveMode", "tickmanager", "isAdmin")
            tick.phone = null // the phone itself is asked, which [refuse] and the lines above set up
            tick.features.setServerConfig(ServerConfig(testFeatures = setOf("placecheck", "voicetasks"), flags = flags.associateWith { true }))
        }
    }

    /** [screens] of a Tick that has everything, after [act]. */
    private fun shot(
        name: String,
        lang: String,
        night: Boolean,
        vararg screens: Screen,
        fontScale: Float = 1f,
        width: Int = 411,
        sample: (String) -> SampleTick = { full(it) },
        /** With the windows over the screen: a question, a window to choose in. */
        windows: Boolean = false,
        act: AppStage.() -> Unit = {},
    ) {
        val tick = sample(lang)
        val stack = BackStack(screens.toList())
        appStage(tick, lang, night, fontScale, width = width, dialogs = windows, content = { Shell(tick.features, stack) }) {
            act()
            dir.mkdirs()
            val font = if (fontScale == 1f) "" else "-font${(fontScale * 100).toInt()}"
            val file = File(dir, "$name-$lang-${if (night) "dark" else "light"}$font.png")
            if (windows) captureScreen(file) else capture(file)
        }
    }

    @Test fun `the windows of the rows - a choice, a time and the question before notifications go off`() {
        for ((lang, night) in listOf("nl" to false, "en" to true)) for (font in listOf(1f, 1.5f)) {
            val width = if (font == 1f) 411 else 360
            shot("set-window-celebrate", lang, night, today, settings(), group(SettingsGroup.Tasks), fontScale = font, width = width, windows = true) { click(s(R.string.set_celebrate)) }
            shot("set-window-overdue", lang, night, today, settings(), group(SettingsGroup.Notify), fontScale = font, width = width, windows = true) { click(s(R.string.nat_every_day_at, "09:00")) }
            shot("set-window-off", lang, night, today, settings(), group(SettingsGroup.Notify), fontScale = font, width = width, windows = true) { click(s(R.string.nat_use_notify)) }
            shot("set-window-zone", lang, night, today, settings(), group(SettingsGroup.Time), fontScale = font, width = width, windows = true) { click(s(R.string.set_timezone)) }
        }
    }

    @Test fun `the pages of the account without a connection, with an older login and on an older Tick`() {
        for ((lang, night) in listOf("nl" to false, "en" to true)) for (group in listOf(SettingsGroup.Notify, SettingsGroup.Places, SettingsGroup.Tasks, SettingsGroup.Time)) {
            val name = group.name.lowercase()
            shot("set-offline-$name", lang, night, today, settings(), group(group), sample = { full(it).also { tick -> tick.server.offline = true } })
            shot("set-relogin-$name", lang, night, today, settings(), group(group), sample = { full(it); SettingsTick(it, app = false).tick })
        }
    }

    @Test fun `the start screen - all is well`() {
        shots.everyLook { lang, night -> shot("set-start", lang, night, today, settings()) }
        shot("set-start", "nl", false, today, settings(), fontScale = 1.5f)
        shot("set-start-narrow", "en", true, today, settings(), fontScale = 1.5f, width = 360)
    }

    /** The list with the row whose page stands beside it. */
    @Test fun `the start screen on a tablet, with a page beside it`() {
        for (palette in listOf("default", "retro")) shots.everyLook { lang, night ->
            shot("set-wide-$palette", lang, night, today, group(SettingsGroup.Advanced), width = 900, sample = { full(it).also { tick -> tick.look.change { look -> look.copy(palette = palette) } } })
        }
    }

    @Test fun `the start screen - the phone does not allow something`() = shots.everyLook { lang, night ->
        shot("set-start-missing", lang, night, today, settings(), sample = { full(it, Manifest.permission.ACCESS_BACKGROUND_LOCATION) })
    }

    @Test fun `the search`() {
        for ((lang, word) in listOf("en" to "loc", "nl" to "agenda")) for (night in listOf(false, true)) shot("set-search", lang, night, today, settings()) { type(s(R.string.nat_set_search), word) }
        for ((lang, word) in listOf("en" to "gps", "nl" to "locatie")) shot("set-search-off", lang, lang == "nl", today, settings(), sample = { full(it).also { tick -> tick.features.context.user.set("places", false) } }) {
            type(s(R.string.nat_set_search), word)
        }
        shot("set-feature-at", "nl", false, today, settings(), settings("feature-widget"), sample = { full(it).also { tick -> tick.features.context.user.set("widget", false) } })
        shot("set-search-none", "nl", false, today, settings()) { type(s(R.string.nat_set_search), "xyzzy") }
        shot("set-search", "nl", false, today, settings(), fontScale = 1.5f) { type(s(R.string.nat_set_search), "melding") }
    }

    @Test fun `the groups`() {
        for (group in SettingsGroup.entries) {
            val name = "set-" + group.name.lowercase()
            shots.everyLook { lang, night -> shot(name, lang, night, today, settings(), group(group)) }
            shot(name, "nl", false, today, settings(), group(group), fontScale = 1.5f)
        }
    }

    @Test fun `a page of which the switch is off, or cannot be on`() {
        for ((lang, night) in listOf("nl" to false, "en" to true)) {
            for ((id, group) in listOf("reminders" to SettingsGroup.Notify, "places" to SettingsGroup.Places, "widget" to SettingsGroup.Widget)) {
                shot("set-off-$id", lang, night, today, settings(), group(group), sample = { full(it).also { tick -> tick.features.context.user.set(id, false) } })
            }
            val refused = { it: String -> full(it, Manifest.permission.ACCESS_BACKGROUND_LOCATION).also { shadowOf(RuntimeEnvironment.getApplication().getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false) } }
            // The start screen says it in the colour of a warning; places that the person switched off stay calm.
            shot("set-start-off", lang, night, today, settings(), sample = { full(it).also { tick -> for (id in listOf("reminders", "places")) tick.features.context.user.set(id, false) } })
            shot("set-start-refused", lang, night, today, settings(), sample = refused)
            shot("set-refused-reminders", lang, night, today, settings(), group(SettingsGroup.Notify), sample = refused)
            shot("set-refused-places", lang, night, today, settings(), group(SettingsGroup.Places), sample = refused)
        }
    }

    @Test fun `what is wrong on top of Notifications and Places`() {
        val no = ALLOWED.copy(notifications = false, notificationPermission = false)
        val far = ALLOWED.copy(locationAlways = false)
        val states = listOf(
            Triple("notify-ask", SettingsGroup.Notify, no),
            Triple("notify-open", SettingsGroup.Notify, ALLOWED.copy(notifications = false, exactAlarms = false)),
            Triple("notify-late", SettingsGroup.Notify, ALLOWED.copy(exactAlarms = false)),
            Triple("places-ask", SettingsGroup.Places, far),
            Triple("places-open", SettingsGroup.Places, far.copy(refused = setOf(PhoneCheck.LOCATION_ALWAYS))),
        )
        for ((name, group, facts) in states) {
            shots.everyLook { lang, night -> shot("set-warn-$name", lang, night, today, settings(), group(group), sample = { full(it).also { tick -> tick.phone = facts } }) }
            shot("set-warn-$name", "nl", false, today, settings(), group(group), fontScale = 1.5f, width = 360, sample = { full(it).also { tick -> tick.phone = facts } })
        }
        val retro = { it: String -> full(it).also { tick -> tick.phone = no; tick.look.change { look -> look.copy(palette = "retro") } } }
        for (night in listOf(false, true)) {
            shot("set-warn-retro", "nl", night, today, settings(), group(SettingsGroup.Notify), sample = retro)
            shot("set-warn-retro-permissions", "nl", night, today, settings(), Screen.Destination(LegacyPhone.SCREEN), sample = retro)
        }
        shot("set-warn-wide", "nl", false, today, settings(), group(SettingsGroup.Notify), width = 900, sample = { full(it).also { tick -> tick.phone = no } })
        shot("set-warn-places-phone-off", "nl", false, today, settings(), group(SettingsGroup.Places), sample = {
            full(it).also { shadowOf(RuntimeEnvironment.getApplication().getSystemService(LocationManager::class.java)).setLocationEnabled(false) }
        })
    }

    /** Every building block of Settings (core/design/SettingRows.kt) once, for who draws a page with them. */
    @Test fun `the building blocks`() {
        for ((name, night, palette) in listOf(Triple("rows", false, "default"), Triple("rows", true, "default"), Triple("rows-retro", false, "retro"))) {
            val tick = SampleTick("nl").also { it.look.change { look -> look.copy(palette = palette) } }
            appStage(tick, "nl", night, content = { Rows() }) {
                dir.mkdirs()
                capture(File(dir, "set-$name-${if (night) "dark" else "light"}.png"))
            }
            for (font in listOf(1f, 1.5f)) appStage(tick, "nl", night, font, width = 360, content = { Warnings() }) {
                capture(File(dir, "set-$name-warn-${if (night) "dark" else "light"}${if (font == 1f) "" else "-font150"}.png"))
            }
        }
    }

    /** What must not be overlooked: one thing, and several. */
    @Composable private fun Warnings() = Column(Modifier.fillMaxSize().background(TickTheme.settingsPage).padding(16.dp), verticalArrangement = Arrangement.spacedBy(BOX_GAP)) {
        WarningCard(TickIcons.Bell, "Meldingen staan uit", "Je krijgt geen herinneringen op deze telefoon.", RowButton("Aanzetten") {})
        RowHeading("Dit moet nog aan")
        WarningGroup {
            WarningRow(TickIcons.Bell, "Je krijgt geen meldingen", "Sta meldingen toe.", RowButton("Toestaan") {}, about = "meldingen")
            WarningRow(TickIcons.Clock, "Herinneringen kunnen te laat komen", "Sta wekkers en herinneringen toe.", RowButton("Open telefooninstellingen", outside = true) {}, filled = false)
            WarningRow(TickIcons.Battery, "Android remt Tick af", "Wijzigingen komen soms later binnen.", RowButton("Toestaan") {}, filled = false, about = "batterij", other = RowButton("Zo laten") {})
        }
    }

    @Composable private fun Rows() = Column(Modifier.fillMaxSize().background(TickTheme.settingsPage).padding(16.dp), verticalArrangement = Arrangement.spacedBy(BOX_GAP)) {
        LargeSwitch("Meldingen gebruiken", on = true) {}
        LargeSwitch("Locatiemeldingen gebruiken", on = false, warning = "Nog nodig: locatie altijd toestaan") {}
        RowHeading("Herinneringen")
        RowGroup {
            SplitRow("Verlopen taken", "Elke dag om 09:00", on = true, onOpen = {}) {}
            ChoiceRow("Herinnering zonder tijd", listOf(9 to "Om 09:00"), 9, close = "Annuleren") {}
            SwitchRow("Rijmodus", on = false, state = "Een groot, eenvoudig scherm") {}
            OpenRow("Batterij", "Android remt Tick niet af", RowIcon.Plain(TickIcons.Battery)) {}
        }
        RowGroup {
            FactRow("Sam", "tick.voorbeeld.nl", RowIcon.Letter("Sam"))
            OpenRow("Help", "Uitleg en wat er nieuw is", RowIcon.Circle(TickIcons.Book, RowTint.Amber), dot = "Nieuw") {}
            OpenRow("Rust", "Kan alleen online", enabled = false) {}
            OpenRow("Uitloggen", danger = true) {}
        }
        InfoLine("Bij afvinken en Opruimen gelden op al je apparaten.")
    }

    @Test fun `opened at a setting from the search`() {
        shot("set-at", "nl", false, today, settings(), settings("drive"))
        shot("set-at", "en", true, today, settings(), settings("web.admin"))
    }

    @Test fun `a small phone with the largest text of the app and of the phone`() {
        val large = { lang: String -> full(lang, Manifest.permission.ACCESS_BACKGROUND_LOCATION).also { tick -> tick.look.change { it.copy(textSize = TextSize.XL) } } }
        shot("set-small-start", "nl", false, today, settings(), fontScale = 1.5f, width = 360, sample = large)
        for (group in SettingsGroup.entries) shot("set-small-${group.name.lowercase()}", "nl", false, today, settings(), group(group), fontScale = 1.5f, width = 360, sample = large)
    }

    @Test fun `the pages`() {
        for (page in listOf("features", "manager", "battery", "geolog", "placecheck", "news")) {
            shots.everyLook { lang, night -> shot("set-page-$page", lang, night, today, settings(), settings(page)) }
            shot("set-page-$page", "nl", false, today, settings(), settings(page), fontScale = 1.5f, width = 360)
        }
    }

    @Test fun `Tidy up - the days, off, off on this phone and without a connection`() {
        val page = settings("manager")
        for ((lang, night) in listOf("en" to false, "nl" to true)) {
            shot("set-tidy-days", lang, night, today, settings(), page, windows = true) { click(s(R.string.nat_tidy_new_after, 30)) }
            shot("set-tidy-off", lang, night, today, settings(), page) { click(s(R.string.nat_use_tidy)) }
            val here = { it: String -> full(it).also { tick -> tick.features.context.user.set("manager", false) } }
            shot("set-tidy-phone-off", lang, night, today, settings(), group(SettingsGroup.Tasks), sample = here)
            shot("set-tidy-offline", lang, night, today, settings(), page, sample = { full(it).also { tick -> tick.server.offline = true } })
        }
        shot("set-tidy-days", "nl", false, today, settings(), page, fontScale = 1.5f, width = 360, windows = true) { click(s(R.string.nat_tidy_new_after, 30)) }
        shot("set-wide-tidy", "nl", false, today, page, width = 900)
    }

    @Test fun `the new pages in Retro, and AI features beside the list on a tablet`() {
        val retro = { lang: String -> full(lang).also { tick -> tick.look.change { it.copy(palette = "retro") } } }
        for (night in listOf(false, true)) {
            for (group in listOf(SettingsGroup.Ai, SettingsGroup.Phone, SettingsGroup.Tasks)) shot("set-retro-${group.name.lowercase()}", "nl", night, today, settings(), group(group), sample = retro)
            shot("set-retro-manager", "nl", night, today, settings(), settings("manager"), sample = retro)
        }
        for (group in listOf(SettingsGroup.Ai, SettingsGroup.Phone)) shot("set-wide-${group.name.lowercase()}", "en", false, today, group(group), width = 900)
    }

    @Test fun `Permissions while the phone does not allow three things`() = shots.everyLook { lang, night ->
        shot("set-phone-missing", lang, night, today, settings(), group(SettingsGroup.Phone), sample = { full(it, Manifest.permission.ACCESS_BACKGROUND_LOCATION, Manifest.permission.POST_NOTIFICATIONS, "android.permission.RECORD_AUDIO") })
    }

    @Test fun `Display with the largest text and the most room`() {
        shots.shell("settings-display-xl-roomy", "nl", false, today, settings("display"), sample = { lang ->
            SampleTick(lang).also { tick -> tick.look.change { it.copy(textSize = TextSize.XL, density = RowDensity.Roomy) } }
        })
        shots.shell("settings-display-s-compact", "en", true, today, settings("display"), sample = { lang ->
            SampleTick(lang).also { tick -> tick.look.change { it.copy(textSize = TextSize.S, density = RowDensity.Compact) } }
        })
    }

    // ---------- What's new ----------

    @Test fun `What's new`() = shots.everyLook { lang, night -> shots.shell("news", lang, night, today, settings(), settings("news"), sample = ::unseen) }

    @Test fun `the dot that says there is news, at More, in the menu and in Settings`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) {
            shot("news-dot-settings", lang, night, today, settings(), sample = { full(it).also { tick -> tick.newsSeen = null } })
            shots.shell("news-dot-menu", lang, night, today, drawer = DrawerValue.Open, sample = ::unseen)
        }
    }

    // ---------- Help ----------

    @Test fun `Help`() = shots.everyLook { lang, night -> shots.shell("help", lang, night, today, help) }

    @Test fun `the menu with Help`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) shots.shell("menu-help", lang, night, today, drawer = DrawerValue.Open)
    }

    // ---------- a wide window ----------

    @Test fun `Settings in a wide window`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) {
            shots.shell("settings-wide", lang, night, today, settings(), width = 900)
            shots.shell("settings-wide-features", lang, night, today, settings("features"), width = 900)
            shots.shell("help-wide", lang, night, today, help, width = 900)
        }
    }

    // ---------- the colour theme Retro ----------

    @Test fun `Retro, the tasks`() {
        for (night in listOf(false, true)) {
            shots.shell("retro-tasks", "en", night, tasks, sample = ::retro)
            shots.shell("retro-today", "nl", night, today, sample = ::retro)
        }
    }

    @Test fun `Retro, an open task`() {
        for (night in listOf(false, true)) shots.shell("retro-task", "en", night, tasks, Screen.Destination(Dest.TASK, "bill"), sample = ::retro)
    }

    @Test fun `Retro, Settings and Display`() {
        for (night in listOf(false, true)) {
            shot("retro-settings", "nl", night, today, settings(), sample = { full(it).also { tick -> tick.look.change { look -> look.copy(palette = "retro") } } })
            shots.shell("retro-display", "en", night, today, settings("display"), sample = ::retro)
            shots.shell("retro-features", "en", night, today, settings("features"), sample = ::retro)
        }
    }

    @Test fun `Retro, the sheet for a new task and the menu`() {
        for (night in listOf(false, true)) {
            shots.shell("retro-add", "en", night, today, Screen.Destination(Dest.ADD, TaskView.Today.arg), sample = ::retro)
            shots.shell("retro-menu", "nl", night, today, drawer = DrawerValue.Open, sample = ::retro)
        }
    }

    // ---------- large text ----------

    @Test fun `large text, one and a half times`() {
        shots.shell("settings-display", "nl", false, today, settings("display"), fontScale = 1.5f)
        shots.shell("settings-features", "en", true, today, settings("features"), fontScale = 1.5f)
        shots.shell("help", "nl", false, today, help, fontScale = 1.5f)
        shots.shell("news", "en", false, today, settings("news"), fontScale = 1.5f, sample = ::unseen)
    }
}
