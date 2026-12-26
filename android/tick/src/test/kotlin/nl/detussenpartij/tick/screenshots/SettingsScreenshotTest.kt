package nl.detussenpartij.tick.screenshots

import android.Manifest
import android.app.NotificationManager
import android.os.PowerManager
import androidx.compose.material3.DrawerValue
import java.io.File
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.RowDensity
import nl.detussenpartij.tick.core.design.TextSize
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

/**
 * Settings as a whole and how the app looks (milestone 6): the start screen, the seven groups and the pages in them,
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
        shadowOf(app.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, true)
        return SettingsTick(lang).tick.also { tick ->
            val flags = listOf("webLogin", "appSettings", "calendarFeeds", "makeSmaller", "voiceTasks", "driveMode", "tickmanager", "isAdmin")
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
        act: AppStage.() -> Unit = {},
    ) {
        val tick = sample(lang)
        val stack = BackStack(screens.toList())
        appStage(tick, lang, night, fontScale, width = width, content = { Shell(tick.features, stack) }) {
            act()
            dir.mkdirs()
            val font = if (fontScale == 1f) "" else "-font${(fontScale * 100).toInt()}"
            capture(File(dir, "$name-$lang-${if (night) "dark" else "light"}$font.png"))
        }
    }

    @Test fun `the start screen - all is well`() {
        shots.everyLook { lang, night -> shot("set-start", lang, night, today, settings()) }
        shot("set-start", "nl", false, today, settings(), fontScale = 1.5f)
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

    @Test fun `the seven groups`() {
        for (group in SettingsGroup.entries) {
            val name = "set-" + group.name.lowercase()
            shots.everyLook { lang, night -> shot(name, lang, night, today, settings(), group(group)) }
            // The ones that are longer than this screen, further down.
            if (group in listOf(SettingsGroup.Notify, SettingsGroup.Tasks)) shot("$name-low", "nl", false, today, settings(), group(group)) { scroll(600f) }
            shot(name, "nl", false, today, settings(), group(group), fontScale = 1.5f)
        }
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
        for (page in listOf("features", "about", "battery", "geolog", "placecheck", "sync")) for ((lang, night) in listOf("en" to false, "nl" to true)) {
            shot("set-page-$page", lang, night, today, settings(), settings(page))
        }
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
