package nl.detussenpartij.tick.feature.settings

import android.content.Intent
import androidx.compose.material3.Text
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.AppLanguage
import nl.detussenpartij.tick.core.design.RowDensity
import nl.detussenpartij.tick.core.design.TextSize
import nl.detussenpartij.tick.core.design.ThemeMode
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsLine
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.news.News
import nl.detussenpartij.tick.core.news.NewsSeenStore
import nl.detussenpartij.tick.feature.help.HelpCards
import nl.detussenpartij.tick.feature.news.NewsList
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.screenshots.SettingsTick
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.FeatureList
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import android.content.ClipboardManager
import nl.detussenpartij.tick.BuildConfig
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Settings in the whole app on a (Robolectric) screen, with the app's real texts, shell and data layer: the start
 * screen, the groups and pages as screens of their own, Display, Features, What's new and Help. (What stands where:
 * SettingsBlocksTest and SettingsEverythingTest; the search, the lines and the warning: SettingsStartTest.) A tap is the action a screen
 * reader would do on the element with that name, so these tests also hold the screens to their names and states.
 * Each flow runs in English and in Dutch. How it looks: SettingsScreenshotTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsScreenTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val today = Screen.Destination(Dest.TODAY)
    private fun settings(block: String? = null) = Screen.Destination(Dest.SETTINGS, block)

    private fun app(tick: SampleTick, lang: String, vararg screens: Screen, width: Int = 411, features: FeatureRegistry = tick.features, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(screens.toList())
        appStage(tick, lang, width = width, features = features, dialogs = true, content = { Shell(features, stack) }) { act(stack) }
    }

    private fun both(flow: (lang: String) -> Unit) = listOf("en", "nl").forEach(flow)

    /** "Color theme: Retro 70s": what a screen reader says for one choice of a setting. */
    private fun choice(setting: Int, value: Int) = s(R.string.nat_choice, s(setting), s(value))

    /** A choice only Display has. */
    private val theme: String get() = choice(R.string.set_theme, R.string.set_theme_dark)

    // ---------- the start screen ----------

    @Test fun `the start screen has the search and a row per subject, each with a line that says how it stands`() = both { lang ->
        val tick = SettingsTick(lang).tick.also { it.features.setServerConfig(ServerConfig(flags = listOf("webLogin", "appSettings", "calendarFeeds").associateWith { true })) }
        app(tick, lang, today, settings()) {
            assertTrue("the search: ${all()}", has(s(R.string.nat_set_search)))
            val rows = listOf("Sam") + (SettingsGroup.entries - SettingsGroup.Account).map { s(SettingsBlocks.title(it)) }
            for (row in rows) {
                assertTrue("a row \"$row\": ${all()}", canClick(row) && isButton(row))
                // "Help" is in the menu too, on a lower row.
                val said = if (row == s(R.string.help_title)) s(R.string.nat_about_help) else row
                assertTrue("$row is ${touchSize(said)} dp high", touchSize(said) >= 64f)
            }
            assertEquals("in this order", rows, all().filter { it in rows }.distinct())
            assertTrue("the look: ${all()}", has(s(R.string.nat_now_theme_auto)))
            assertTrue("the account", has("tick.example.com"))
            // Nothing of a group itself is on it: the theme and the text size are on Display.
            assertFalse(has(theme) || has(s(R.string.set_theme)) || has(s(R.string.set_font)) || has(s(R.string.ui_logout)))
        }
    }

    @Test fun `a row opens its group as a screen of its own, and Back returns to the start`() = both { lang ->
        app(SampleTick(lang), lang, today, settings()) { stack ->
            click(s(R.string.set_display))
            assertEquals(settings(SettingsBlocks.arg(SettingsGroup.Display)), stack.current)
            assertTrue("the group: ${all()}", has(theme) && isHeading(s(R.string.set_display)) && has(s(R.string.set_font)))
            assertFalse("the start screen is gone", has(s(R.string.nat_set_search)))
            back()
            assertEquals(settings(), stack.current)
            click("Sam")
            assertTrue("the account: ${all()}", canTap(s(R.string.ui_logout)) && has(s(R.string.nat_account_foot, "Sam", "tick.example.com")))
            back()
            click(s(R.string.nat_about_help))
            click(s(R.string.nat_about))
            assertEquals("a tap copies which app this is and stays here", settings(SettingsBlocks.arg(SettingsGroup.Help)), stack.current)
            val copied = RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
            for (fact in listOf(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toString(), s(if (BuildConfig.PLAY_STORE) R.string.nat_phone_build_play else R.string.nat_phone_build_general))) assertTrue("$fact: $copied", fact in copied)
            assertFalse("not who or where", "Sam" in copied || "example.com" in copied)
            back()
            back()
            assertEquals("one more Back leaves Settings", today, stack.current)
        }
    }

    @Test fun `the headings of a group are announced as headings`() = both { lang ->
        app(SampleTick(lang), lang, today, settings(SettingsBlocks.arg(SettingsGroup.Notify))) {
            for (heading in listOf(R.string.reminders_channel, R.string.nat_head_in_tick, R.string.nat_head_check)) assertTrue("${s(heading)}: ${all()}", isHeading(s(heading)))
        }
    }

    @Test fun `what is not there leads back to the start`() {
        app(SampleTick("en"), "en", today, settings(), settings("no-such-block")) { stack ->
            assertEquals(settings(), stack.current)
            assertTrue(has(s(R.string.nat_set_search)))
        }
    }

    /** A feature the screens never heard of: it says its group, heading and words, and stands there, is found and opens. */
    @Test fun `a new feature brings its settings itself - its place, its line and its search words`() {
        val extra = object : Feature {
            override val id = "extra"
            override val userSwitchable = false
            override fun settings(server: ServerConfig) = listOf(
                SettingsSection("extra", R.string.set_time_block, SettingsGroup.Tasks, 5, R.string.nat_find_week, line = { SettingsLine.Says("EXTRA LINE") }) { Text("Inside the extra block") },
                SettingsSection("extrapage", R.string.nat_quick_title, SettingsGroup.Tasks, 6, R.string.nat_find_data, place = SettingsPlace.Page, icon = TickIcons.Bell, subtitle = { "Its second line" }) { Text("Inside the extra page") },
            )
        }
        val tick = SampleTick("en")
        val features = FeatureRegistry(FeatureList.all + extra, FeatureList.buildFlags(playStore = false), MemoryUserSwitches())
        app(tick, "en", today, settings(), features = features) { stack ->
            assertTrue("the line of its group: ${all()}", has("EXTRA LINE"))
            click(s(R.string.nat_group_tasks))
            assertTrue(has("Inside the extra block") && has("Its second line"))
            click(s(R.string.nat_quick_title))
            assertEquals(settings("extrapage"), stack.current)
            assertTrue(has("Inside the extra page"))
        }
    }

    @Test fun `in a wide window the start screen and the group stand next to each other`() = both { lang ->
        app(SampleTick(lang), lang, today, settings(), width = 900) { stack ->
            assertTrue("the start screen and Display at once: ${all()}", has(s(R.string.nat_set_search)) && has(s(R.string.set_density)))
            assertEquals(true, selected(s(R.string.set_display)))
            click(s(R.string.set_advanced))
            assertTrue("Advanced next to it: ${all()}", isHeading(s(R.string.set_advanced)) && has(s(R.string.nat_set_search)))
            assertFalse(has(s(R.string.set_density)))
            click(s(R.string.nat_features))
            assertTrue("a page too: ${all()}", all().any { s(R.string.nat_features_note) in it } && has(s(R.string.nat_set_search)))
            assertEquals("no screen was opened for it", settings(), stack.current)
            back()
            assertTrue("Back from the page is its group: ${all()}", isHeading(s(R.string.set_advanced)))
            assertEquals(settings(), stack.current)
            back()
            assertEquals("and then Back leaves Settings in one step", today, stack.current)
        }
    }

    // ---------- Display ----------

    @Test fun `Display changes the look at once, and says which choice is on`() = both { lang ->
        val tick = SampleTick(lang)
        app(tick, lang, today, settings(OwnSettings.DISPLAY)) {
            // Opens the row, sees which one is on, and picks another.
            fun pick(setting: Int, was: Int, next: Int) {
                assertTrue("$setting says how it stands: ${all()}", has(s(was)))
                click(s(setting))
                assertTrue("the one that is on: ${all()}", isSelected(s(was)))
                click(s(next), last = true)
                assertTrue("and says the new one: ${all()}", has(s(next)))
            }
            pick(R.string.set_palette, R.string.set_palette_default, R.string.set_palette_retro)
            assertEquals("retro", tick.look.look.value.palette)
            pick(R.string.set_font, R.string.set_font_m, R.string.set_font_xl)
            assertEquals(TextSize.XL, tick.look.look.value.textSize)
            pick(R.string.set_density, R.string.set_density_normal, R.string.set_density_roomy)
            assertEquals(RowDensity.Roomy, tick.look.look.value.density)
            click(choice(R.string.set_theme, R.string.set_theme_dark))
            assertEquals(ThemeMode.Dark, tick.look.look.value.mode)
            assertEquals(ThemeMode.Dark, tick.look.mode.value)
            // The language: a row that says it, and a tap opens the choice.
            click(s(R.string.set_language))
            assertTrue("the one that is on", isSelected(s(R.string.set_lang_auto)))
            click(s(R.string.set_lang_nl))
            assertEquals(AppLanguage.Dutch, tick.look.look.value.language)
            click(s(R.string.set_language))
            click(s(R.string.set_lang_auto), last = true)
            assertEquals(AppLanguage.Auto, tick.look.look.value.language)
            click(s(R.string.set_language))
            click(s(R.string.dialog_cancel))
            assertEquals("Cancel leaves it", AppLanguage.Auto, tick.look.look.value.language)
            for (name in listOf(s(R.string.set_language), choice(R.string.set_theme, R.string.set_theme_light), s(R.string.set_font), s(R.string.set_density))) {
                assertTrue("$name is ${touchSize(name)} dp", touchSize(name) >= 48f)
            }
        }
    }

    @Test fun `the theme and the text size are the first on Display, and the row of Display says the theme`() = both { lang ->
        val tick = SampleTick(lang)
        // Both are kept on the phone: a connection is not needed.
        tick.server.offline = true
        runBlocking { tick.repo.refresh() }
        app(tick, lang, today, settings()) {
            click(s(R.string.set_display))
            val order = listOf(choice(R.string.set_theme, R.string.set_theme_auto), choice(R.string.set_theme, R.string.set_theme_light), theme) + listOf(R.string.set_font, R.string.set_palette, R.string.set_density, R.string.set_language).map { s(it) }
            assertEquals("a screen reader hears them in this order: ${all()}", order, all().filter { it in order }.distinct())
            for ((mode, says) in listOf(R.string.set_theme_dark to R.string.nat_now_theme_dark, R.string.set_theme_light to R.string.nat_now_theme_light, R.string.set_theme_auto to R.string.nat_now_theme_auto)) {
                click(choice(R.string.set_theme, mode))
                assertEquals(true, selected(choice(R.string.set_theme, mode)))
                back()
                assertTrue("${s(says)}: ${all()}", has(s(says)))
                click(s(R.string.set_display))
            }
            click(s(R.string.set_font))
            turn(411)
            assertTrue("the window stays when the phone is turned: ${all()}", has(s(R.string.set_font_xl)))
            click(s(R.string.set_font_xl))
            assertEquals(TextSize.XL, tick.look.look.value.textSize)
        }
    }

    @Test fun `the search has the theme and the text size once, on Display`() = both { lang ->
        for ((name, id) in listOf(R.string.set_theme to OwnSettings.THEME, R.string.set_font to OwnSettings.FONT)) app(SampleTick(lang), lang, today, settings()) { stack ->
            type(s(R.string.nat_set_search), s(name).lowercase())
            assertEquals("${s(name)} once: ${all()}", 1, tappable(s(name)))
            click(s(name))
            assertEquals(settings(id), stack.current)
            assertTrue("${all()}", isHeading(s(R.string.set_display)) && has(theme))
        }
    }

    // ---------- Features ----------

    @Test fun `every switch has a real name and a line, never an id`() = both { lang ->
        val tick = SampleTick(lang)
        app(tick, lang, today, settings(OwnSettings.FEATURES)) {
            val said = all()
            assertTrue("Tidy up with its line: $said", has(s(R.string.bb_manager)) && has(s(R.string.nat_line_manager)))
            assertTrue(has(s(R.string.bb_today)) && has(s(R.string.nat_line_today)) && has(s(R.string.bb_calendar)) && has(s(R.string.nat_line_calendar)))
            val ids = tick.features.switchable().map { it.id }
            assertTrue("something to switch: $ids", ids.size >= 5)
            assertEquals("no id on the screen", emptyList<String>(), said.filter { it in ids })
            // No switch for what the app cannot do without.
            assertFalse(has(s(R.string.nat_line_settings)) || has(s(R.string.nat_line_tasks)) || has(s(R.string.nat_line_account)))
        }
    }

    @Test fun `a switch turns its feature off and on, and says its state`() = both { lang ->
        val tick = SampleTick(lang)
        app(tick, lang, today, settings(OwnSettings.FEATURES)) {
            // The line under the name: only the switch says it (the bar has an entry "Tidy up" too).
            val tidy = s(R.string.nat_line_manager)
            assertTrue(has(s(R.string.bb_manager)))
            assertEquals(true, switchedOn(tidy))
            assertTrue("${touchSize(tidy)} dp", touchSize(tidy) >= 48f)
            click(tidy)
            assertFalse(tick.features.isEnabled("manager"))
            assertEquals(false, switchedOn(tidy))
            click(tidy)
            assertTrue(tick.features.isEnabled("manager"))
            assertEquals(true, switchedOn(tidy))
        }
    }

    /** Robolectric's phone allows nothing by itself: location notifications are switched on, but the phone does not allow them. */
    @Test fun `a feature that is on and cannot work says what the phone does not allow yet, and its switch is off`() = both { lang ->
        val tick = SampleTick(lang).also { it.phone = null }
        app(tick, lang, today, settings(OwnSettings.FEATURES)) {
            val name = tick.features.all.first { it.id == "places" }.let { s(R.string.nat_loc_channel) }
            assertTrue("why: ${all()}", all().any { s(R.string.nat_phone_perm_location) in it })
            assertEquals(false, switchedOn(name))
            // A tap says why, and there it can be turned off.
            click(name)
            click(s(R.string.nat_master_off))
            assertFalse(tick.features.isEnabled("places"))
            assertTrue("off: nothing is needed, so what it does: ${all()}", has(s(R.string.nat_line_places)))
        }
    }

    // ---------- What's new ----------

    @Test fun `a dot says there is news until it was opened on this phone`() = both { lang ->
        val tick = SampleTick(lang).also { it.newsSeen = null }
        val app = RuntimeEnvironment.getApplication()
        val newest = News.visible(NewsList.versions, NewsList.SHOWN) { false }.first()
        app(tick, lang, today) { stack ->
            val more = s(R.string.bb_more)
            val marked = "$more: ${s(R.string.set_title)}, ${s(R.string.nat_news_new)}"
            assertTrue("the dot at More: ${all()}", has(marked))
            click(marked)
            click("${s(R.string.set_title)}, ${s(R.string.nat_news_new)}", last = true)
            assertEquals(settings(), stack.current)
            assertTrue("the dot at the row of Help: ${all()}", has(s(R.string.nat_news_new)))
            click(s(R.string.nat_about_help))
            assertTrue("and at its own row: ${all()}", has(s(R.string.nat_news_new)))
            click(s(R.string.news_title))
            assertEquals(settings("news"), stack.current)
            assertTrue("the newest version: ${all()}", isHeading(News.day(newest.date, lang)) && has(s(newest.items.first().text)))
            assertEquals(newest.date, app.getSharedPreferences(NewsSeenStore.FILE, 0).getString(NewsSeenStore.KEY, null))
            back()
            assertFalse("seen: no dot at its row", has(s(R.string.nat_news_new)))
            back()
            assertFalse("nor at the group", has(s(R.string.nat_news_new)))
            back()
            assertTrue("and none at More: ${all()}", has(more) && !has(marked))
        }
    }

    @Test fun `news that was seen has no dot`() {
        app(SampleTick("en"), "en", today, settings()) {
            assertFalse(has(s(R.string.nat_news_new)))
            click(s(R.string.nat_about_help))
            assertTrue(canTap(s(R.string.news_title)))
            assertFalse(has(s(R.string.nat_news_new)))
        }
    }

    // ---------- Help ----------

    @Test fun `Help is in the menu and shows the cards of what is on`() = both { lang ->
        val tick = SampleTick(lang)
        app(tick, lang, today) { stack ->
            click(s(R.string.bb_more))
            click(s(R.string.help_title))
            assertEquals(Screen.Destination("help"), stack.current)
            assertTrue("the groups are headings: ${all()}", isHeading(s(R.string.help_group_basic)) && isHeading(s(R.string.help_group_back)))
            assertTrue(has(s(R.string.help_bar_h)) && has(s(R.string.help_bar)) && has(s(R.string.help_manager_h)))
            assertFalse("no keyboard shortcuts on a phone", all().any { it == "Enter" || it == "Esc" })
            // The user guide opens in the phone's browser.
            click(s(R.string.help_guide))
            val opened = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
            assertEquals(Intent.ACTION_VIEW, opened.action)
            assertEquals(HelpCards.GUIDE_URL, opened.dataString)
        }
        tick.features.context.user.set("manager", false)
        app(tick, lang, today, Screen.Destination("help")) {
            assertFalse("Tidy up is off: no card about it", has(s(R.string.help_manager_h)))
            assertTrue(has(s(R.string.help_swipe_h)))
        }
    }

    @Test fun `the look the phone keeps is what a screen is drawn in`() {
        val tick = SampleTick("en")
        tick.look.change { it.copy(palette = "retro", textSize = TextSize.XL) }
        app(tick, "en", today, settings(OwnSettings.DISPLAY)) {
            assertTrue(all().toString(), has(s(R.string.set_palette_retro)) && has(s(R.string.set_font_xl)))
            assertNull("a heading is no choice", selected(s(R.string.set_display)))
        }
    }
}
