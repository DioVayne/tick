package nl.detussenpartij.tick.feature.settings

import android.Manifest
import android.app.NotificationManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import java.time.LocalTime
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TextSize
import nl.detussenpartij.tick.core.design.ThemeMode
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.logic.WeekStart
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.screenshots.SettingsTick
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.TickLinks
import nl.detussenpartij.tick.ui.appStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/**
 * The start screen of Settings in the whole app: the lines under the groups say how things really are and follow what
 * changes, the warning is there only while something that is on is held back by the phone, and the search opens a
 * setting and is still there on the way back. Plus what the groups say on an older login and an older Tick.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsStartTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val today = Screen.Destination(Dest.TODAY)
    private fun settings(at: String? = null) = Screen.Destination(Dest.SETTINGS, at)
    private fun group(group: SettingsGroup) = settings(SettingsBlocks.arg(group))

    private fun app(tick: SampleTick, lang: String, vararg screens: Screen, width: Int = 411, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(screens.toList())
        tick.phone = null // the phone itself is asked: these tests change what it allows
        appStage(tick, lang, width = width, dialogs = true, content = { Shell(tick.features, stack) }) { act(stack) }
    }

    private fun both(flow: (lang: String) -> Unit) = listOf("en", "nl").forEach(flow)

    private fun line(vararg parts: String) = parts.joinToString(", ").replaceFirstChar { it.uppercase() }

    /** The phone allows everything Tick asks for. */
    private fun allowEverything() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(
            Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_BACKGROUND_LOCATION, Manifest.permission.ACTIVITY_RECOGNITION, Manifest.permission.READ_CALENDAR,
        )
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(true)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(app.getSystemService(android.os.PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, true)
    }

    // ---------- the lines ----------

    @Test fun `the lines say how it is now, and change with it`() = both { lang ->
        shadowOf(RuntimeEnvironment.getApplication().getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        val sample = SettingsTick(lang) { overdueTime = "07:30"; weekStart = "mon" }
        app(sample.tick, lang, today, settings()) {
            val small = s(R.string.set_font_m).lowercase()
            assertTrue("look: ${all()}", has(line(s(R.string.nat_now_look, s(R.string.nat_now_theme_auto), small))))
            assertTrue("notifications: ${all()}", has(line(s(R.string.nat_now_notify_off), s(R.string.nat_now_overdue, "07:30"))))
            assertTrue("calendar and time: ${all()}", all().any { it.endsWith(s(R.string.nat_now_week_mon)) || it == line(s(R.string.nat_now_week_mon)) })
            assertTrue("account: ${all()}", has(s(R.string.nat_now_account, "Sam", "tick.example.com")))

            sample.tick.look.change { it.copy(mode = ThemeMode.Dark, textSize = TextSize.XL) }
            runBlocking {
                sample.tick.repo.settings.setOverdueTime(LocalTime.of(18, 45))
                sample.tick.repo.settings.setWeekStart(WeekStart.SUN)
            }
            settle()
            assertTrue("look: ${all()}", has(line(s(R.string.nat_now_look, s(R.string.nat_now_theme_dark), s(R.string.set_font_xl).lowercase()))))
            assertTrue("overdue: ${all()}", has(line(s(R.string.nat_now_notify_off), s(R.string.nat_now_overdue, "18:45"))))
            assertTrue("week: ${all()}", all().any { it.endsWith(s(R.string.nat_now_week_sun)) || it == line(s(R.string.nat_now_week_sun)) })

            runBlocking { sample.tick.repo.settings.setOverdueTime(null) }
            settle()
            assertTrue("no overdue reminder, so no word about it: ${all()}", has(line(s(R.string.nat_now_notify_off))))
        }
    }

    @Test fun `what the phone does not know yet is not said`() {
        val sample = SettingsTick("en") { overdueTime = "07:30" }
        sample.tick.server.offline = true
        app(sample.tick, "en", today, settings()) {
            assertFalse("a guess about the overdue tasks: ${all()}", all().any { s(R.string.nat_now_overdue, "").trim() in it })
            assertFalse("a guess about calendars: ${all()}", all().any { s(R.string.nat_now_cal_none) in it.lowercase() })
        }
    }

    @Test fun `a feature that is switched off leaves the line of its group, and the last one takes the group along`() {
        val tick = SampleTick("en")
        app(tick, "en", today, settings()) {
            assertTrue(all().toString(), has(line(s(R.string.nat_now_quickadd), s(R.string.nat_now_celebrate), s(R.string.nat_now_manager), s(R.string.nat_now_widget))))
            tick.features.context.user.set("widget", false)
            settle()
            assertTrue(all().toString(), has(line(s(R.string.nat_now_quickadd), s(R.string.nat_now_celebrate), s(R.string.nat_now_manager))))
            for (id in listOf("quickadd", "celebrate", "manager")) tick.features.context.user.set(id, false)
            settle()
            val left = SettingsBlocks.of(tick.features.enabled(), tick.features.context.server).any { it.group == SettingsGroup.Tasks }
            assertEquals("a group with nothing in it is not there: ${all()}", left, canTap(s(R.string.nat_group_tasks)))
        }
    }

    @Test fun `the notifications say on once the phone shows them`() {
        allowEverything()
        app(SampleTick("nl"), "nl", today, settings()) {
            assertTrue(all().toString(), all().any { it == "Aan" || it.startsWith("Aan, ") })
        }
    }

    // ---------- the warning ----------

    /** Robolectric's phone allows nothing by itself. */
    @Test fun `the warning names what the phone does not allow, and opens the list`() = both { lang ->
        app(SampleTick(lang), lang, today, settings()) { stack ->
            val title = all().firstOrNull { it.startsWith(s(R.string.nat_phone_missing_many, "9").substringBefore("9")) }
            assertTrue("the warning: ${all()}", title != null)
            assertTrue("with names: ${all()}", all().any { s(R.string.nat_phone_perm_notifications) + ", " in it })
            assertFalse("not for a calendar nobody ticked", all().any { it.startsWith(s(R.string.nat_phone_perm_notifications)) && it.endsWith(s(R.string.nat_phone_perm_calendar)) })
            // Location is not given at all: named once, not once more for "all the time", and counted once.
            val names = all().first { it.startsWith(s(R.string.nat_phone_perm_notifications) + ", ") }
            assertEquals(names, 1, names.split(s(R.string.nat_phone_perm_location)).size - 1)
            assertEquals("as many things as names", s(R.string.nat_phone_missing_many, names.split(", ").size.toString()), title)
            click(s(R.string.nat_phone_open))
            assertEquals(Screen.Destination(LegacyPhone.SCREEN), stack.current)
        }
    }

    @Test fun `one thing that is missing is asked for on the spot, and with nothing missing there is no warning`() = both { lang ->
        allowEverything()
        val app = RuntimeEnvironment.getApplication()
        app(SampleTick(lang), lang, today, settings()) {
            assertFalse("all is well: ${all()}", has(s(R.string.nat_phone_missing_one)) || has(s(R.string.nat_phone_open)))
        }
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        app(SampleTick(lang), lang, today, settings()) { stack ->
            assertTrue("one thing: ${all()}", has(s(R.string.nat_phone_missing_one)))
            assertTrue("what and why", has(s(R.string.nat_phone_perm_always) + ". " + s(R.string.nat_phone_perm_always_for)))
            click(s(R.string.nat_phone_perm_allow))
            assertEquals("asked here", settings(), stack.current)
        }
        // Location notifications off: nothing needs it, so nothing is wrong.
        val off = SampleTick(lang).also { it.features.context.user.set("places", false) }
        app(off, lang, today, settings()) {
            assertFalse("switched off: ${all()}", has(s(R.string.nat_phone_missing_one)))
        }
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    }

    private fun battery(allowed: Boolean) {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.getSystemService(android.os.PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, allowed)
    }

    @Test fun `the battery alone can be left as it is, and then only counts again after it was allowed once`() = both { lang ->
        allowEverything()
        battery(false)
        val sample = SampleTick(lang)
        app(sample, lang, today, settings()) { stack ->
            assertTrue("the battery: ${all()}", has(s(R.string.nat_phone_missing_one)) && has(s(R.string.nat_phone_perm_battery) + ". " + s(R.string.nat_phone_perm_battery_for)))
            assertTrue("${touchSize(s(R.string.nat_phone_leave))} dp", canTap(s(R.string.nat_phone_leave)) && touchSize(s(R.string.nat_phone_leave)) >= 48f)
            click(s(R.string.nat_phone_leave))
            assertFalse("gone at once: ${all()}", has(s(R.string.nat_phone_missing_one)) || has(s(R.string.nat_phone_leave)))
            assertEquals(settings(), stack.current)
            // The list still says it, with the button that asks for it.
            click(s(R.string.set_advanced))
            assertTrue("its row names it: ${all()}", has(s(R.string.nat_feature_needs, s(R.string.nat_phone_perm_battery))))
            click(s(R.string.nat_phone_perms_title))
            assertTrue(all().toString(), has(s(R.string.nat_phone_perm_battery)) && has(s(R.string.nat_phone_perm_missing)) && canTap(s(R.string.nat_phone_perm_allow)))
        }
        app(SampleTick(lang), lang, today, settings()) { assertFalse("the next time too: ${all()}", has(s(R.string.nat_phone_missing_one))) }
        // Something else warns as always, without the battery and without a way to leave it.
        val phone = shadowOf(RuntimeEnvironment.getApplication())
        phone.denyPermissions(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        app(SampleTick(lang), lang, today, settings()) {
            assertTrue("the location: ${all()}", has(s(R.string.nat_phone_missing_one)) && has(s(R.string.nat_phone_perm_always) + ". " + s(R.string.nat_phone_perm_always_for)))
            assertFalse("location cannot be left: ${all()}", has(s(R.string.nat_phone_leave)))
        }
        phone.grantPermissions(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        // Allowed once, and taken away later: that is news.
        battery(true)
        app(SampleTick(lang), lang, today, settings()) { assertFalse(has(s(R.string.nat_phone_missing_one))) }
        battery(false)
        app(SampleTick(lang), lang, today, settings()) { assertTrue("warns again: ${all()}", has(s(R.string.nat_phone_missing_one)) && has(s(R.string.nat_phone_leave))) }
    }

    @Test fun `with more things missing the battery cannot be left yet`() = both { lang ->
        allowEverything()
        battery(false)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        app(SampleTick(lang), lang, today, settings()) {
            assertTrue("two things: ${all()}", has(s(R.string.nat_phone_missing_many, "2")) && has(s(R.string.nat_phone_open)))
            assertFalse(has(s(R.string.nat_phone_leave)))
        }
    }

    // ---------- the search ----------

    @Test fun `a word finds the setting with its group, a tap opens it there, and Back is the search again`() = both { lang ->
        val sample = SettingsTick(lang)
        app(sample.tick, lang, today, settings()) { stack ->
            val search = s(R.string.nat_set_search)
            val word = if (lang == "nl") "zondag" else "sunday"
            type(search, word)
            assertTrue("found: ${all()}", canTap(s(R.string.set_week_start)) && has(s(R.string.nat_group_time)))
            assertFalse("only what was found", canTap(s(R.string.set_display)))
            assertTrue("a result is ${touchSize(s(R.string.set_week_start))} dp", touchSize(s(R.string.set_week_start)) >= 48f)
            click(s(R.string.set_week_start))
            assertEquals(settings("timeprefs.week"), stack.current)
            assertTrue("the screen of its group: ${all()}", isHeading(s(R.string.nat_group_time)) && inView(s(R.string.set_week_sun)))
            back()
            assertEquals("the search is still there", word, text(search))
            assertTrue(canTap(s(R.string.set_week_start)))
            // Back ends the search first, then leaves Settings.
            back()
            assertEquals(settings(), stack.current)
            assertTrue("the groups again: ${all()}", canTap(s(R.string.set_display)))
            back()
            assertEquals(today, stack.current)
            // Opened again it starts afresh.
            stack.open(Dest.SETTINGS, null)
            settle()
            assertEquals("", text(search))
        }
    }

    private val everything = ServerConfig(
        testFeatures = setOf("placecheck", "voicetasks"),
        flags = listOf("webLogin", "appSettings", "calendarFeeds", "voiceTasks", "driveMode", "tickmanager", "isAdmin").associateWith { true },
    )

    /** What each feature is called at its switch. */
    private fun names(lang: String): Map<String, String> {
        val names = HashMap<String, String>()
        val tick = SampleTick(lang)
        appStage(tick, lang, content = { for (feature in tick.features.all) names[feature.id] = featureName(feature) }) {}
        return names
    }

    /** Is the switch of the feature [name] among the results: its name with the page it is on under it? */
    private fun AppStage.found(name: String) = all().zipWithNext().any { (first, second) -> first == name && second == s(R.string.nat_features) }

    /** Every feature there is, not a list of some: a new one is found by itself. */
    @Test fun `a feature that is switched off is found by its name and words, and a tap opens its switch`() = both { lang ->
        val names = names(lang)
        val foreign = names(if (lang == "nl") "en" else "nl")
        val sample = SettingsTick(lang).tick
        sample.features.setServerConfig(everything)
        app(sample, lang, today, settings()) { stack ->
            val search = s(R.string.nat_set_search)
            for (feature in sample.features.switchable()) {
                val name = names.getValue(feature.id)
                val word = feature.settings(everything).firstOrNull()?.let { s(it.words).split(' ').first() }
                sample.features.context.user.set(feature.id, false)
                settle()
                for (typed in listOfNotNull(name, foreign.getValue(feature.id), word)) {
                    type(search, typed)
                    assertTrue("$lang: \"$typed\" finds ${feature.id}, which is off: ${all()}", found(name))
                }
                type(search, name)
                click(name, last = true)
                assertEquals(settings("feature-" + feature.id), stack.current)
                assertTrue("$lang: the switch of ${feature.id}: ${all()}", switchedOn(name) == false && inView(name))
                click(name)
                assertTrue("$lang: ${feature.id} can go on again there", sample.features.isEnabled(feature.id) && switchedOn(name) == true)
                back()
                assertEquals("the search is still there", name, text(search))
            }
        }
    }

    @Test fun `a switched off feature this Tick or this build does not have is not found`() {
        val sample = SampleTick("nl")
        sample.features.setServerConfig(ServerConfig.NONE)
        app(sample, "nl", today, settings()) {
            for (id in listOf("voice", "placecheck")) {
                assertFalse("$id is not there", sample.features.switchable().any { it.id == id })
                sample.features.context.user.set(id, false)
            }
            settle()
            for (name in listOf(R.string.voice_button, R.string.nat_placecheck_title)) {
                type(s(R.string.nat_set_search), s(name))
                assertFalse("${s(name)}: ${all()}", found(s(name)))
            }
        }
    }

    @Test fun `nothing found says so, and the cross empties the field`() = both { lang ->
        app(SampleTick(lang), lang, today, settings()) {
            val search = s(R.string.nat_set_search)
            type(search, "xyzzy")
            assertTrue(all().toString(), has(s(R.string.nat_set_search_none)))
            assertTrue(touchSize(s(R.string.dp_clear)) >= 48f)
            click(s(R.string.dp_clear))
            assertEquals("", text(search))
            assertTrue(canTap(s(R.string.set_display)))
        }
    }

    @Test fun `the search that was left by opening something else in Settings does not come back later`() {
        app(SampleTick("en"), "en", today, settings()) { stack ->
            type(s(R.string.nat_set_search), "battery")
            stack.switchTo(today)
            settle()
            stack.open(Dest.SETTINGS, null)
            settle()
            assertEquals("", text(s(R.string.nat_set_search)))
        }
    }

    /** As Android does it: what is on the screen is saved, thrown away and made again from that. */
    @Test fun `after a turn of the phone, or when Android stopped the app, the search is still there, also under a setting`() {
        val sample = SettingsTick("en")
        val stack = BackStack(listOf(today, settings()))
        var saved: Map<String, List<Any?>> = emptyMap()
        var open by mutableStateOf(true)
        lateinit var registry: SaveableStateRegistry
        val content: @Composable () -> Unit = {
            if (open) {
                registry = remember { SaveableStateRegistry(saved) { true } }
                CompositionLocalProvider(LocalSaveableStateRegistry provides registry) { Shell(sample.tick.features, stack) }
            }
        }
        appStage(sample.tick, "en", dialogs = true, content = content) {
            val search = s(R.string.nat_set_search)
            fun turn() {
                saved = registry.performSave()
                open = false
                settle()
                assertFalse(has(search))
                open = true
                settle()
            }
            type(search, "sunday")
            turn()
            assertEquals("sunday", text(search))
            click(s(R.string.set_week_start))
            turn()
            assertEquals(settings("timeprefs.week"), stack.current)
            assertTrue(all().toString(), inView(s(R.string.set_week_sun)))
            back()
            assertEquals("sunday", text(search))
        }
    }

    @Test fun `in a wide window a result opens next to the search`() {
        val sample = SettingsTick("en")
        app(sample.tick, "en", today, settings(), width = 900) { stack ->
            type(s(R.string.nat_set_search), "sunday")
            click(s(R.string.set_week_start))
            assertTrue(all().toString(), inView(s(R.string.set_week_sun)) && text(s(R.string.nat_set_search)) == "sunday")
            assertEquals(settings(), stack.current)
        }
    }

    @Test fun `a setting that is there only on some Ticks is not found on others`() {
        // An older server: no settings of the account in the app, no web pages.
        app(SampleTick("en"), "en", today, settings()) {
            type(s(R.string.nat_set_search), "sunday")
            assertTrue(all().toString(), has(s(R.string.nat_set_search_none)))
            type(s(R.string.nat_set_search), "backup")
            assertTrue(all().toString(), has(s(R.string.nat_set_search_none)))
        }
    }

    // ---------- where ids lead ----------

    @Test fun `ids from outside open the right screen at the right place`() {
        val sample = SettingsTick("en")
        val server = sample.tick.features.context.server
        sample.tick.features.setServerConfig(server.copy(flags = server.flags + ("calendarFeeds" to true)))
        app(sample.tick, "en", today, settings(TickLinks.PHONECAL)) {
            assertTrue(all().toString(), isHeading(s(R.string.nat_group_time)) && inView(s(R.string.nat_phonecal_help)))
        }
        app(sample.tick, "en", today, settings("places")) {
            assertTrue(all().toString(), isHeading(s(R.string.nat_group_notify)) && inView(s(R.string.nat_loc_button)))
        }
        app(sample.tick, "en", today, settings("news")) {
            assertTrue(all().toString(), isHeading(s(R.string.news_title)))
        }
    }

    // ---------- the settings of the account ----------

    @Test fun `what counts for all devices says so, once in a card`() = both { lang ->
        val sample = SettingsTick(lang)
        app(sample.tick, lang, today, group(SettingsGroup.Notify)) {
            assertEquals("with the notifications, with the places and with driving mode: ${all()}", 3, all().count { it == s(R.string.nat_display_account) })
            assertFalse("not above what is only of this phone", all().indexOf(s(R.string.nat_display_account)) < all().indexOf(s(R.string.set_push_on_and_test)))
        }
        app(sample.tick, lang, today, group(SettingsGroup.Tasks)) {
            assertEquals("the party and Tidy up: ${all()}", 2, all().count { it == s(R.string.nat_display_account) })
        }
        app(sample.tick, lang, today, group(SettingsGroup.Time)) {
            assertEquals(all().toString(), 1, all().count { it == s(R.string.nat_display_account) })
        }
        app(sample.tick, lang, today, group(SettingsGroup.Display)) {
            assertEquals(all().toString(), 0, all().count { it == s(R.string.nat_display_account) })
            assertTrue(has(s(R.string.set_this_device)))
        }
    }

    @Test fun `an older login is asked to log in again where it matters, and only there`() {
        val old = SettingsTick("en", app = false)
        app(old.tick, "en", today, group(SettingsGroup.Time)) { stack ->
            assertTrue(all().toString(), has(s(R.string.nat_set_relogin)))
            click(s(R.string.nat_web_relogin_button))
            assertEquals(Dest.LOGIN, (stack.current as Screen.Destination).id)
        }
        app(old.tick, "en", today, group(SettingsGroup.Display)) { assertFalse(all().toString(), has(s(R.string.nat_set_relogin))) }
    }

    @Test fun `on an older Tick the app has what it always had, and says what is only in the browser`() {
        val old = SettingsTick("en") { appSettings = false }
        app(old.tick, "en", today, group(SettingsGroup.Tasks)) {
            assertEquals("the party and Tidy up: ${all()}", 2, all().count { it == s(R.string.nat_web_only) })
        }
        app(old.tick, "en", today, group(SettingsGroup.Notify)) {
            assertFalse(all().toString(), has(s(R.string.set_reminder_time)) || has(s(R.string.set_overdue)))
            assertTrue(has(s(R.string.nat_no_notice)))
        }
        app(old.tick, "en", today, group(SettingsGroup.Account)) {
            assertFalse(all().toString(), has(s(R.string.set_devices)))
            assertTrue(canTap(s(R.string.ui_logout)))
        }
    }

    @Test fun `a notification that does not come leads to what the phone allows and what Tick did`() = both { lang ->
        app(SampleTick(lang), lang, today, group(SettingsGroup.Notify)) { stack ->
            click(s(R.string.nat_no_notice))
            assertEquals(group(SettingsGroup.Advanced), stack.current)
            assertTrue(canTap(s(R.string.nat_phone_perms_title)) && canClick(s(R.string.nat_geolog_title)))
        }
        val quiet = SampleTick(lang).also { tick -> for (id in listOf("reminders", "places")) tick.features.context.user.set(id, false) }
        app(quiet, lang, today, settings()) { assertFalse("no notifications, no question about them: ${all()}", OwnSettings.NO_NOTICE in SettingsBlocks.of(quiet.features.enabled(), ServerConfig.NONE).map { it.id }) }
    }
}
