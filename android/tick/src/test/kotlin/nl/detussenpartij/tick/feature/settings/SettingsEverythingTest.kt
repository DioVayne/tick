package nl.detussenpartij.tick.feature.settings

import android.app.NotificationManager
import nl.detussenpartij.tick.BuildConfig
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Nothing got lost when Settings was ordered anew (Q-95, Q-126): every setting and every page Settings had before is on
 * the page of its subject now, is found by its name and by the name it had, and the search opens it there. A setting
 * that goes away or moves fails here; a new one gets a line.
 *
 * [settings] goes page by page, in the order they have in the app. Who draws a page anew changes only its own lines:
 * what [Setting.shows] says that must be on the screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsEverythingTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val today = Screen.Destination(Dest.TODAY)

    /**
     * @property id what the search opens.
     * @property name what it is called.
     * @property was the names it had before, in English and in Dutch, when they were different.
     * @property own it is a page of its own; its row is on the page of its group.
     * @property screen the row and the search open a screen of its feature.
     * @property window what is to choose from in the window its row opens.
     * @property tap what on its row opens that window; null: its name (which is its switch where the row has both).
     * @property row what its row is called where that is not its name.
     * @property shows what is there once it is open: its controls (by what a screen reader hears), and values.
     */
    private inner class Setting(val id: String, val name: Int, val was: List<Pair<String, String>> = emptyList(), val own: Boolean = false, val screen: String? = null, val window: List<Int> = emptyList(), val tap: (() -> String)? = null, val row: Int? = null, val shows: () -> List<String> = { emptyList() })

    private fun choices(setting: Int, vararg values: Int) = values.map { s(R.string.nat_choice, s(setting), s(it)) }

    private val settings: Map<SettingsGroup, List<Setting>> = mapOf(
        SettingsGroup.Account to listOf(
            Setting("web.account", R.string.nat_web_account, screen = WebPagesFeature.WEB),
            Setting("devices", R.string.set_devices, screen = DevicesFeature.SCREEN) { listOf(s(R.string.nat_dev_browsers)) },
            Setting("web.data", R.string.nat_web_data, screen = WebPagesFeature.WEB),
            Setting("sync", R.string.nat_phone_refresh, listOf("Refreshing" to "Verversen")) { listOf(s(R.string.nat_phone_refresh)) },
            Setting("logout", R.string.ui_logout) { listOf(s(R.string.ui_logout), s(R.string.nat_account_foot, "Sam", "tick.example.com")) },
        ),
        SettingsGroup.Display to listOf(
            Setting("display.theme", R.string.set_theme) { choices(R.string.set_theme, R.string.set_theme_auto, R.string.set_theme_light, R.string.set_theme_dark) },
            Setting("display.palette", R.string.set_palette, window = listOf(R.string.set_palette_default, R.string.set_palette_retro)) { listOf(s(R.string.set_palette), s(R.string.set_palette_default)) },
            Setting("display.font", R.string.set_font, window = listOf(R.string.set_font_s, R.string.set_font_m, R.string.set_font_l, R.string.set_font_xl)) { listOf(s(R.string.set_font), s(R.string.set_font_m)) },
            Setting("display.density", R.string.set_density, window = listOf(R.string.set_density_compact, R.string.set_density_normal, R.string.set_density_roomy)) { listOf(s(R.string.set_density), s(R.string.set_density_normal)) },
            Setting("display.language", R.string.set_language) { listOf(s(R.string.set_language)) },
            // The background photo needs a Tick that keeps files; WebPagesFeatureTest has it.
        ),
        SettingsGroup.Notify to listOf(
            Setting("reminders", R.string.nat_use_notify, listOf("Notifications" to "Meldingen")) { listOf(s(R.string.nat_use_notify), s(R.string.nat_notify_refused)) },
            Setting("overdue", R.string.nat_overdue, listOf("Daily reminder for overdue tasks" to "Dagelijks herinneren aan verlopen taken"), window = listOf(R.string.set_overdue_note, R.string.set_overdue_time), tap = { s(R.string.nat_every_day_at, "09:00") }) { listOf(s(R.string.nat_overdue)) },
            Setting("overdue.time", R.string.set_overdue_time) { listOf(s(R.string.nat_every_day_at, "09:00")) },
            Setting("remindertime", R.string.set_reminder_time) { listOf(s(R.string.set_reminder_time)) },
            Setting("counter", R.string.nat_counter, listOf("Counter on the icon" to "Teller op het icoon")) { listOf(s(R.string.nat_counter)) },
            Setting("reminders.test", R.string.set_push_test) { listOf(s(R.string.set_push_test), s(R.string.nat_test_off)) },
            Setting("nonotice", R.string.nat_no_notice, screen = Dest.SETTINGS),
        ),
        SettingsGroup.Places to listOf(
            Setting("places", R.string.nat_use_places, listOf("Location notifications" to "Locatiemeldingen")) { listOf(s(R.string.nat_use_places)) },
            Setting("placelist", R.string.nat_head_your_places, listOf("Places" to "Locaties")) { listOf(s(R.string.nat_place_add)) },
            Setting("road", R.string.nat_road_dialog_title) { listOf(s(R.string.nat_road_dialog_title)) },
            Setting("drive", R.string.set_drive) { listOf(s(R.string.set_drive)) },
            Setting("placecheck", R.string.nat_placecheck_button, listOf("Test notification" to "Proefmelding")) { listOf(s(R.string.nat_placecheck_button)) },
            Setting("geolog", R.string.nat_geolog_page, listOf("Location notification log" to "Logboek locatiemeldingen"), own = true) { listOf(s(R.string.nat_geolog_copy), s(R.string.nat_info_geolog)) },
        ),
        SettingsGroup.Calendars to listOf(
            Setting("phonecal", R.string.nat_phonecal_title) { listOf(s(R.string.nat_phonecal_button)) },
            // Two rows to the same page became one.
            Setting(
                "web.calendar", R.string.nat_linked_cal, screen = WebPagesFeature.WEB,
                was = listOf("Colors, and Blocking or Info" to "Kleuren, en Blokkerend of Info", "Link a calendar with its address" to "Agenda koppelen met een adres"),
            ),
        ),
        SettingsGroup.Tasks to listOf(
            Setting(
                "celebrate", R.string.set_celebrate,
                window = listOf(R.string.set_celebrate_confetti, R.string.set_celebrate_animals, R.string.set_celebrate_pixel, R.string.set_celebrate_off, R.string.set_celebrate_try, R.string.nat_celebrate_note),
            ) { listOf(s(R.string.set_celebrate)) },
            Setting("manager", R.string.bb_manager, listOf("Tickmanager" to "Tickmanager", "Show Tickmanager" to "Tickmanager tonen", "days" to "dagen", "skip lists" to "lijsten overslaan"), own = true, tap = { s(R.string.nat_tidy_days, 30) }) {
                listOf(s(R.string.nat_use_tidy), s(R.string.nat_tidy_new), s(R.string.nat_tidy_seen), "Inbox", s(R.string.nat_tidy_foot))
            },
            Setting("quickadd", R.string.nat_quick_stay, listOf("Quick add" to "Snel toevoegen", "Add another one after this" to "Hierna nog een toevoegen")) { listOf(s(R.string.nat_quick_stay)) },
        ),
        SettingsGroup.Ai to listOf(
            Setting("voice", R.string.voice_button, listOf("microphone" to "microfoon")) { listOf(s(R.string.voice_button)) },
            Setting("makesmaller", R.string.ai_f_smaller) { listOf(s(R.string.ai_f_smaller)) },
            Setting("aiduration", R.string.ai_f_duration) { listOf(s(R.string.ai_f_duration)) },
            Setting("aimanager", R.string.ai_f_manager, listOf("Tickmanager" to "Tickmanager")) { listOf(s(R.string.ai_f_manager)) },
            Setting("ai.budget", R.string.ai_today, listOf("tokens" to "tokens", "budget" to "tegoed")) { listOf(s(R.string.ai_today), s(R.string.nat_info_ai)) },
        ),
        SettingsGroup.Widget to listOf(
            Setting("widget", R.string.nat_use_widget, listOf("Widget" to "Widget")) { listOf(s(R.string.nat_use_widget)) },
            Setting("widget.settings", R.string.nat_widget_settings) { listOf(s(R.string.nat_now_widget_none)) },
        ),
        SettingsGroup.Time to listOf(
            Setting("timeprefs.week", R.string.set_week_start, window = listOf(R.string.set_week_mon, R.string.set_week_sun)) { listOf(s(R.string.set_week_start)) },
            Setting("timeprefs.reset", R.string.set_day_reset, window = listOf(R.string.set_day_reset_note)) { listOf(s(R.string.set_day_reset)) },
            Setting("timeprefs.zone", R.string.set_timezone, window = listOf(R.string.set_timezone_device, R.string.nat_tz_search)) { listOf(s(R.string.set_timezone)) },
        ),
        SettingsGroup.Phone to listOf(
            Setting("phone", R.string.nat_phone_perms_title, listOf("What the phone must allow" to "Wat de telefoon moet toestaan")) { listOf(s(R.string.nat_phone_perm_missing), s(R.string.nat_phone_perm_location)) },
            Setting("battery", R.string.nat_battery_title, own = true, row = R.string.nat_battery_show) { listOf(s(R.string.nat_battery_button), s(R.string.nat_battery_open_settings)) },
        ),
        SettingsGroup.Advanced to listOf(
            Setting("web.hatrigger", R.string.nat_web_hatrigger, screen = WebPagesFeature.WEB),
            Setting("web.advanced", R.string.nat_web_advanced, screen = WebPagesFeature.WEB),
            Setting("features", R.string.nat_features, own = true) { listOf(s(R.string.nat_line_drive), s(R.string.nat_info_phone) + " " + s(R.string.nat_features_note)) },
            // This row leaves the app; WebPagesFlowTest taps it.
            Setting("web.admin", R.string.nat_web_admin) { listOf(s(R.string.nat_web_admin)) },
        ),
        SettingsGroup.Help to listOf(
            Setting("help", R.string.help_title, screen = HelpFeature.HELP) { listOf(s(R.string.help_guide)) },
            Setting("news", R.string.news_title, own = true),
            // "Check for updates" is not in Tick Next itself.
            Setting("about", R.string.nat_about) { listOf(s(R.string.nat_about_copy, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toString())) },
        ),
    )

    /** What the groups were called before, and where what was in them is now. */
    private val groupsBefore = listOf(
        ("Notifications and places" to "Meldingen en plekken") to setOf(SettingsGroup.Notify, SettingsGroup.Places),
        ("Tasks and widget" to "Taken en widget") to setOf(SettingsGroup.Tasks, SettingsGroup.Widget),
        ("Calendar and time" to "Agenda en tijd") to setOf(SettingsGroup.Calendars, SettingsGroup.Time),
        ("Account and devices" to "Account en apparaten") to setOf(SettingsGroup.Account),
        ("This phone" to "Deze telefoon") to setOf(SettingsGroup.Phone),
        ("AI features" to "AI-functies") to setOf(SettingsGroup.Ai),
    )

    private val everything = ServerConfig(
        testFeatures = setOf("placecheck", "voicetasks"),
        flags = listOf("webLogin", "appSettings", "calendarFeeds", "voiceTasks", "makeSmaller", "aiDuration", "aiManager", "driveMode", "tickmanager", "isAdmin").associateWith { true },
    )

    /** Not in this build of the app. */
    private val absent = if (BuildConfig.PLAY_STORE) setOf("road", "voice") else emptySet()

    private fun app(lang: String, vararg screens: Screen, act: AppStage.(BackStack) -> Unit) {
        // A phone that allows nothing yet, so every button that asks for something is there.
        shadowOf(RuntimeEnvironment.getApplication().getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        val tick = SettingsTick(lang).tick.also { it.features.setServerConfig(everything); it.phone = null }
        val stack = BackStack(screens.toList())
        appStage(tick, lang, dialogs = true, content = { Shell(tick.features, stack) }) { act(stack) }
    }

    private val here = settings.mapValues { (_, all) -> all.filter { it.id !in absent } }

    /** What the second line of a result starts with: the name of the page. */
    private fun under(it: Setting) = s(SettingsBlocks.title(settings.entries.first { (_, all) -> it in all }.key))

    private fun opened(it: Setting, group: SettingsGroup) = when {
        it.id == "nonotice" -> Screen.Destination(Dest.SETTINGS, SettingsBlocks.arg(SettingsGroup.Phone))
        it.own -> Screen.Destination(Dest.SETTINGS, it.id)
        else -> Screen.Destination(Dest.SETTINGS, SettingsBlocks.arg(group))
    }

    @Test fun `every setting is on the page of its group, and its page or screen opens from there`() {
        for (lang in listOf("en", "nl")) for ((group, all) in here) {
            app(lang, today, Screen.Destination(Dest.SETTINGS, SettingsBlocks.arg(group))) { stack ->
                val at = stack.current
                for (it in all) {
                    if (it.own || it.screen != null) {
                        val row = s(it.row ?: it.name)
                        assertTrue("$lang: the row of ${it.id}: ${all()}", all().any { said -> said == row || said.startsWith("$row, ") })
                        click(it.tap?.invoke() ?: all().last { said -> said == row || said.startsWith("$row, ") }, last = true, menu = false)
                        if (it.screen != null && it.screen != Dest.SETTINGS) assertEquals(it.id, it.screen, (stack.current as Screen.Destination).id) else assertEquals(it.id, opened(it, group), stack.current)
                    }
                    // Some blocks read how the phone stands on a thread of their own first.
                    for (thing in it.shows()) until("$lang: ${it.id} shows \"$thing\": ${all()}") { has(thing) }
                    if (it.window.isNotEmpty()) {
                        click(it.tap?.invoke() ?: s(it.name))
                        for (thing in it.window) assertTrue("$lang: the window of ${it.id} has \"${s(thing)}\": ${all()}", has(s(thing)))
                        click(s(R.string.dialog_cancel))
                    }
                    if (stack.current != at) back()
                    assertEquals(at, stack.current)
                }
            }
        }
    }

    @Test fun `every setting is found by its name, and opens where it is and in view`() {
        for (lang in listOf("en", "nl")) app(lang, today, Screen.Destination(Dest.SETTINGS)) { stack ->
            for (it in here.values.flatten()) {
                val search = s(R.string.nat_set_search)
                type(search, s(it.name))
                assertTrue("$lang: \"${s(it.name)}\" is found: ${all()}", canTap(s(it.name)))
                // The bar at the bottom has "Tidy up" too, and the menu "Help"; the result says its page as well.
                if (s(it.name) == under(it)) click(s(it.name), last = true, menu = false) else click(all().zipWithNext().first { (first, second) -> first == s(it.name) && second.startsWith(under(it)) }.second, menu = false)
                when {
                    it.id == "nonotice" -> assertEquals(opened(it, SettingsGroup.Notify), stack.current)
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

    @Test fun `what had another name is still found by it, in both languages`() {
        for (lang in listOf("en", "nl")) {
            RuntimeEnvironment.setQualifiers("+$lang")
            val context = RuntimeEnvironment.getApplication()
            val entries = SettingsSearch.entries(SettingsBlocks.of(FeatureList.all, everything), emptyList(), context::getString, SettingsSearch.everyLanguage(context))
            fun ids(query: String) = SettingsSearch.find(query, entries).filter { it.rank < 2 }.map { it.entry.id }
            for (it in settings.values.flatten()) for ((en, nl) in it.was) for (name in listOf(en, nl)) assertTrue("$lang: \"$name\" finds ${it.id}: ${ids(name)}", it.id in ids(name))
            for ((names, groups) in groupsBefore) for (name in names.toList()) for (group in groups) {
                // The page is one block with the name of its group; the two are one result.
                val id = if (group == SettingsGroup.Phone) "phone" else SettingsBlocks.arg(group)
                assertTrue("$lang: \"$name\" finds $group: ${ids(name)}", id in ids(name))
            }
        }
    }

    @Test fun `the list knows every setting there is, and in which group it is`() {
        val found = SettingsBlocks.of(FeatureList.all, everything).flatMap { section -> section.finds.map { it.id to section.group } }.filter { it.first != "updates" }
        assertEquals(settings.flatMap { (group, all) -> all.map { it.id to group } }.toMap(), found.toMap())
    }

    @Test fun `what an id was before still opens what it became`() {
        val sections = SettingsBlocks.of(FeatureList.all, everything)
        // Of the version before, also those a link or a saved screen may have.
        for (id in listOf(
            "display", "display.theme", "reminders", "overdue", "overdue.time", "counter", "nonotice", "places", "placelist", "geolog", "road", "battery", "placecheck", "quickadd", "quickadd.keepopen", "voice", "widget",
            "phonecal", "remindertime", "timeprefs", "timeprefs.week", "account", "logout", "devices", "web.account", "web.data", "web.calendars", "web.calendar", "web.hatrigger", "web.advanced", "ai", "web.admin", "phone", "sync",
            "features", "news", "help", "about", "celebrate", "drive", "manager", "group-notify", "group-tasks", "group-time", "group-account", "group-display", "group-advanced", "group-help",
        )) assertNotNull(id, SettingsBlocks.find(id, sections))
    }
}
