package nl.detussenpartij.tick.feature.settings

import android.app.NotificationManager
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.feature.devices.DevicesFeature
import nl.detussenpartij.tick.feature.help.HelpFeature
import nl.detussenpartij.tick.feature.webpages.WebPagesFeature
import nl.detussenpartij.tick.screenshots.SettingsTick
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.FeatureList
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Nothing got lost when Settings was ordered anew (Q-95): every setting and every page Settings had before, with the
 * place it had, is on the screen of its group now and is found by its name, and the search opens it there. A setting
 * that goes away or moves fails here; a new one gets a line.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsEverythingTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val today = Screen.Destination(Dest.TODAY)

    /**
     * @property was the block it stood in before.
     * @property id what the search opens.
     * @property name what it is called.
     * @property shows what is there once it is open: its controls (by what a screen reader hears), and values.
     * @property page it is a page of its own; its row is on the screen of [group].
     * @property screen the row and the search open a screen of its feature.
     */
    private inner class Setting(val was: String, val group: SettingsGroup, val id: String, val name: Int, val page: Boolean = false, val screen: String? = null, val shows: () -> List<String>)

    private fun choices(setting: Int, vararg values: Int) = values.map { s(R.string.nat_choice, s(setting), s(it)) }

    private val settings: List<Setting> = listOf(
        // Display
        Setting("display", SettingsGroup.Display, "display.theme", R.string.set_theme) { choices(R.string.set_theme, R.string.set_theme_auto, R.string.set_theme_light, R.string.set_theme_dark) },
        Setting("display", SettingsGroup.Display, "display.palette", R.string.set_palette) { choices(R.string.set_palette, R.string.set_palette_default, R.string.set_palette_retro) },
        Setting("display", SettingsGroup.Display, "display.font", R.string.set_font) { choices(R.string.set_font, R.string.set_font_s, R.string.set_font_m, R.string.set_font_l, R.string.set_font_xl) },
        Setting("display", SettingsGroup.Display, "display.density", R.string.set_density) { choices(R.string.set_density, R.string.set_density_compact, R.string.set_density_normal, R.string.set_density_roomy) },
        Setting("display", SettingsGroup.Display, "display.language", R.string.set_language) { listOf(s(R.string.set_language)) },
        Setting("display", SettingsGroup.Tasks, "celebrate", R.string.set_celebrate) {
            choices(R.string.set_celebrate, R.string.set_celebrate_confetti, R.string.set_celebrate_animals, R.string.set_celebrate_pixel, R.string.set_celebrate_off) + s(R.string.set_celebrate_try)
        },
        Setting("display", SettingsGroup.Notify, "drive", R.string.set_drive) { listOf(s(R.string.set_drive)) },
        Setting("display", SettingsGroup.Tasks, "manager", R.string.set_tickmanager) { listOf(s(R.string.set_tickmanager)) },
        // Notifications
        Setting("reminders", SettingsGroup.Notify, "reminders", R.string.set_notifications) { listOf(s(R.string.set_push_on_and_test), s(R.string.reminders_exact_open)) },
        Setting("reminders", SettingsGroup.Notify, "overdue", R.string.set_overdue) { listOf(s(R.string.set_overdue)) },
        Setting("reminders", SettingsGroup.Notify, "overdue.time", R.string.set_overdue_time) { listOf(s(R.string.set_overdue_time)) },
        // The number at Today in the bottom bar.
        Setting("notifications", SettingsGroup.Notify, "counter", R.string.set_badge) { listOf(s(R.string.set_badge)) },
        // Places, on the road, battery, test notification
        Setting("places", SettingsGroup.Notify, "places", R.string.nat_loc_channel) { listOf(s(R.string.nat_loc_button)) },
        Setting("places", SettingsGroup.Notify, "placelist", R.string.set_places) { listOf(s(R.string.set_place_add)) },
        Setting("places", SettingsGroup.Advanced, "geolog", R.string.nat_geolog_title, page = true) { listOf(s(R.string.nat_geolog_copy), s(R.string.nat_geolog_help)) },
        Setting("road", SettingsGroup.Notify, "road", R.string.nat_road_dialog_title) { listOf(s(R.string.nat_road_dialog_title)) },
        Setting("battery", SettingsGroup.Advanced, "battery", R.string.nat_battery_title, page = true) { listOf(s(R.string.nat_battery_button), s(R.string.nat_battery_open_settings)) },
        Setting("placecheck", SettingsGroup.Advanced, "placecheck", R.string.nat_placecheck_title, page = true) { listOf(s(R.string.nat_placecheck_button)) },
        // Quick add, speaking tasks, the widget
        Setting("quickadd", SettingsGroup.Tasks, "quickadd", R.string.nat_quick_title) { listOf(s(R.string.nat_quick_open)) },
        Setting("quickadd", SettingsGroup.Tasks, "quickadd.keepopen", R.string.nat_quick_keep_open) { listOf(s(R.string.nat_quick_keep_open)) },
        Setting("voice", SettingsGroup.Tasks, "voice", R.string.voice_button) { listOf(s(R.string.nat_voice_help)) },
        Setting("widget", SettingsGroup.Tasks, "widget", R.string.nat_name_widget) { listOf(s(R.string.nat_widget_help)) },
        // Calendars and time
        Setting("phonecal", SettingsGroup.Time, "phonecal", R.string.nat_phonecal_title) { listOf(s(R.string.nat_phonecal_button)) },
        Setting("timeprefs", SettingsGroup.Notify, "remindertime", R.string.set_reminder_time) { listOf(s(R.string.set_reminder_time)) },
        Setting("timeprefs", SettingsGroup.Time, "timeprefs.week", R.string.set_week_start) { listOf(s(R.string.set_week_mon), s(R.string.set_week_sun)) },
        Setting("timeprefs", SettingsGroup.Time, "timeprefs.reset", R.string.set_day_reset) { listOf(s(R.string.set_day_reset)) },
        Setting("timeprefs", SettingsGroup.Time, "timeprefs.zone", R.string.set_timezone) { listOf(s(R.string.set_timezone)) },
        // The account
        Setting("account", SettingsGroup.Account, "account", R.string.set_account) { listOf(s(R.string.nat_phone_user), s(R.string.set_address), "Sam", "tick.example.com") },
        Setting("account", SettingsGroup.Account, "logout", R.string.ui_logout) { listOf(s(R.string.ui_logout)) },
        Setting("devices", SettingsGroup.Account, "devices", R.string.set_devices, screen = DevicesFeature.SCREEN) { listOf(s(R.string.nat_dev_browsers)) },
        // More settings: the pages of the web app
        Setting("webpages", SettingsGroup.Account, "web.account", R.string.nat_web_account, screen = WebPagesFeature.WEB) { emptyList() },
        Setting("webpages", SettingsGroup.Account, "web.data", R.string.nat_web_data, screen = WebPagesFeature.WEB) { emptyList() },
        Setting("webpages", SettingsGroup.Time, "web.calendars", R.string.nat_web_calendars, screen = WebPagesFeature.WEB) { emptyList() },
        Setting("webpages", SettingsGroup.Time, "web.calendar", R.string.nat_web_calendar, screen = WebPagesFeature.WEB) { emptyList() },
        Setting("webpages", SettingsGroup.Advanced, "web.hatrigger", R.string.nat_web_hatrigger, screen = WebPagesFeature.WEB) { emptyList() },
        Setting("webpages", SettingsGroup.Advanced, "web.advanced", R.string.nat_web_advanced, screen = WebPagesFeature.WEB) { emptyList() },
        Setting("ai", SettingsGroup.Tasks, "ai", R.string.nat_web_ai, page = true) { listOf(s(R.string.nat_ai_phone), s(R.string.voice_button)) },
        // The administrator's row leaves the app; WebPagesFlowTest taps it.
        Setting("webpages", SettingsGroup.Advanced, "web.admin", R.string.nat_web_admin) { listOf(s(R.string.nat_web_admin)) },
        // Tick on this phone
        Setting("phone", SettingsGroup.Advanced, "phone", R.string.nat_phone_perms_title, screen = LegacyPhone.SCREEN) { listOf(s(R.string.nat_phone_perm_allow), s(R.string.nat_phone_perm_location)) },
        Setting("phone", SettingsGroup.Advanced, "sync", R.string.nat_phone_sync_title, page = true) { listOf(s(R.string.nat_phone_refresh)) },
        // The rest
        Setting("features", SettingsGroup.Advanced, "features", R.string.nat_features, page = true) { listOf(s(R.string.nat_features_note), s(R.string.nat_line_places)) },
        Setting("news", SettingsGroup.Help, "news", R.string.news_title, page = true) { emptyList() },
        Setting("help", SettingsGroup.Help, "help", R.string.help_title, screen = HelpFeature.HELP) { listOf(s(R.string.help_guide)) },
        Setting("about", SettingsGroup.Help, "about", R.string.nat_about, page = true) { listOf(s(R.string.nat_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toString())) },
    )

    private val everything = ServerConfig(
        testFeatures = setOf("placecheck", "voicetasks"),
        flags = listOf("webLogin", "appSettings", "calendarFeeds", "voiceTasks", "driveMode", "tickmanager", "isAdmin").associateWith { true },
    )

    /** Not in this build of the app. */
    private val absent = if (BuildConfig.PLAY_STORE) setOf("road", "voice", "ai") else emptySet()

    private fun app(lang: String, vararg screens: Screen, act: AppStage.(BackStack) -> Unit) {
        // A phone that allows nothing yet, so every button that asks for something is there.
        shadowOf(RuntimeEnvironment.getApplication().getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        val tick = SettingsTick(lang).tick.also { it.features.setServerConfig(everything) }
        val stack = BackStack(screens.toList())
        appStage(tick, lang, dialogs = true, content = { Shell(tick.features, stack) }) { act(stack) }
    }

    @Test fun `every setting is on the screen of its group, and its page or screen opens from there`() {
        for (lang in listOf("en", "nl")) for ((group, here) in settings.filter { it.id !in absent }.groupBy { it.group }) {
            app(lang, today, Screen.Destination(Dest.SETTINGS, SettingsBlocks.arg(group))) { stack ->
                val at = stack.current
                for (it in here) {
                    if (it.page || it.screen != null) {
                        assertTrue("$lang: the row of ${it.id}: ${all()}", canClick(s(it.name)))
                        click(s(it.name), last = true, menu = false)
                        assertEquals(it.id, if (it.page) Screen.Destination(Dest.SETTINGS, it.id) else it.screen, if (it.page) stack.current else (stack.current as Screen.Destination).id)
                    }
                    // Some blocks read how the phone stands on a thread of their own first.
                    for (thing in it.shows()) until("$lang: ${it.id} shows \"$thing\"") { has(thing) }
                    if (stack.current != at) back()
                    assertEquals(at, stack.current)
                }
            }
        }
    }

    @Test fun `every setting is found by its name, and opens where it is and in view`() {
        for (lang in listOf("en", "nl")) app(lang, today, Screen.Destination(Dest.SETTINGS)) { stack ->
            for (it in settings.filter { it.id !in absent }) {
                val search = s(R.string.nat_set_search)
                type(search, s(it.name))
                assertTrue("$lang: \"${s(it.name)}\" is found: ${all()}", canTap(s(it.name)))
                click(s(it.name), last = true, menu = false)
                when {
                    it.screen != null -> assertEquals(it.id, it.screen, (stack.current as Screen.Destination).id)
                    else -> {
                        assertEquals(Screen.Destination(Dest.SETTINGS, it.id), stack.current)
                        for (thing in it.shows().take(1)) until("$lang: \"$thing\" of ${it.id} is in view") { inView(thing) }
                    }
                }
                back()
                assertEquals("$lang: Back from ${it.id} is the search", s(it.name), text(search))
            }
        }
    }

    @Test fun `the list knows every setting there is`() {
        val found = SettingsBlocks.of(FeatureList.all, everything).flatMap { it.finds }.map { it.id }.toSet()
        // The way to "This phone" is new, and the check for a new version is not in Tick Next itself.
        assertEquals(settings.map { it.id }.toSet(), found - OwnSettings.NO_NOTICE - "updates")
    }
}
