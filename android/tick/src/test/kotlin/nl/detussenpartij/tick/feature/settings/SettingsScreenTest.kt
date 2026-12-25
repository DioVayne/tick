package nl.detussenpartij.tick.feature.settings

import android.content.Intent
import androidx.compose.material3.Text
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.AppLanguage
import nl.detussenpartij.tick.core.design.RowDensity
import nl.detussenpartij.tick.core.design.TextSize
import nl.detussenpartij.tick.core.design.ThemeMode
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.news.News
import nl.detussenpartij.tick.core.news.NewsSeenStore
import nl.detussenpartij.tick.feature.help.HelpCards
import nl.detussenpartij.tick.feature.news.NewsList
import nl.detussenpartij.tick.screenshots.SampleTick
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Settings in the whole app on a (Robolectric) screen, with the app's real texts, shell and data layer: the list in
 * groups, every block as a screen of its own, Display, Features, What's new and Help. A tap is the action a screen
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
        appStage(tick, lang, width = width, features = features, content = { Shell(features, stack) }) { act(stack) }
    }

    private fun both(flow: (lang: String) -> Unit) = listOf("en", "nl").forEach(flow)

    /** "Color theme: Retro 70s": what a screen reader says for one choice of a setting. */
    private fun choice(setting: Int, value: Int) = s(R.string.nat_choice, s(setting), s(value))

    /** A choice only Display has. */
    private val language: String get() = choice(R.string.set_language, R.string.set_lang_auto)

    // ---------- the list ----------

    @Test fun `Settings is a list of blocks in the groups of the web app`() = both { lang ->
        app(SampleTick(lang), lang, today, settings()) {
            for (group in listOf(R.string.set_group_use, R.string.set_group_you, R.string.set_group_admin)) {
                assertTrue("${s(group)} is announced as a heading: ${all()}", isHeading(s(group)))
            }
            for (row in listOf(R.string.news_title, R.string.set_display, R.string.set_notifications, R.string.set_account, R.string.nat_phone_title, R.string.nat_features, R.string.nat_about)) {
                assertTrue("a row \"${s(row)}\": ${all()}", canClick(s(row)))
                assertTrue("${s(row)} is ${touchSize(s(row))} dp high", touchSize(s(row)) >= 48f)
            }
            // The second line says what is behind a row.
            assertTrue(has(s(R.string.set_this_device)) && has(s(R.string.nat_features_sub)))
            // Nothing of a block itself is on the list.
            assertFalse(has(language) || has(s(R.string.ui_logout)))
        }
    }

    @Test fun `a row opens its block as a screen of its own, and Back returns to the list`() = both { lang ->
        app(SampleTick(lang), lang, today, settings()) { stack ->
            click(s(R.string.set_display))
            assertEquals(settings(SettingsBlocks.DISPLAY), stack.current)
            assertTrue("the block: ${all()}", has(language) && isHeading(s(R.string.set_this_device)))
            assertFalse("the list is gone", has(s(R.string.set_group_admin)))
            back()
            assertEquals(settings(), stack.current)
            click(s(R.string.set_account))
            assertTrue("the account: ${all()}", has(s(R.string.ui_logout)) && has("tick.example.com"))
            back()
            click(s(R.string.nat_about))
            assertTrue("about: ${all()}", has(s(R.string.nat_version, nl.detussenpartij.tick.BuildConfig.VERSION_NAME, nl.detussenpartij.tick.BuildConfig.VERSION_CODE.toString())))
            back()
            back()
            assertEquals("one more Back leaves Settings", today, stack.current)
        }
    }

    @Test fun `Tick on this phone opens its own screen`() {
        app(SampleTick("en"), "en", today, settings()) { stack ->
            click(s(R.string.nat_phone_title))
            assertEquals(Screen.Destination(LegacyPhone.SCREEN), stack.current)
        }
    }

    @Test fun `a block that is not there leads back to the list`() {
        app(SampleTick("en"), "en", today, settings(), settings("no-such-block")) { stack ->
            assertEquals(settings(), stack.current)
            assertTrue(has(s(R.string.set_group_use)))
        }
    }

    /** A feature of before the groups: it says an id, a title and its content, and nothing else. */
    @Test fun `a feature that only says what it always said gets a row under Use`() {
        val extra = object : Feature {
            override val id = "extra"
            override val userSwitchable = false
            override val settingsSection = SettingsSection(id = "extra", title = { "Extra block" }, content = { Text("Inside the extra block") })
        }
        val tick = SampleTick("en")
        val features = FeatureRegistry(FeatureList.all + extra, FeatureList.buildFlags(playStore = false), MemoryUserSwitches())
        assertEquals(SettingsGroup.Use, extra.settingsSection.group)
        app(tick, "en", today, settings(), features = features) { stack ->
            click("Extra block")
            assertEquals(settings("extra"), stack.current)
            assertTrue(has("Inside the extra block"))
        }
    }

    @Test fun `in a wide window the list and the block stand next to each other`() = both { lang ->
        app(SampleTick(lang), lang, today, settings(), width = 900) { stack ->
            assertTrue("the list and Display at once: ${all()}", has(s(R.string.set_group_admin)) && has(language))
            assertEquals(true, selected(s(R.string.set_display)))
            click(s(R.string.nat_features))
            assertTrue("Features next to the list: ${all()}", has(s(R.string.nat_features_note)) && has(s(R.string.set_group_use)))
            assertFalse(has(language))
            assertEquals("no screen was opened for it", settings(), stack.current)
            back()
            assertEquals("Back leaves Settings in one step", today, stack.current)
        }
    }

    // ---------- Display ----------

    @Test fun `Display changes the look at once, and says which choice is on`() = both { lang ->
        val tick = SampleTick(lang)
        app(tick, lang, today, settings(SettingsBlocks.DISPLAY)) {
            assertTrue("kept on this phone: ${all()}", isHeading(s(R.string.set_this_device)))
            assertEquals(true, selected(choice(R.string.set_palette, R.string.set_palette_default)))
            assertEquals(false, selected(choice(R.string.set_palette, R.string.set_palette_retro)))
            click(choice(R.string.set_palette, R.string.set_palette_retro))
            assertEquals("retro", tick.look.look.value.palette)
            assertEquals(true, selected(choice(R.string.set_palette, R.string.set_palette_retro)))
            click(choice(R.string.set_font, R.string.set_font_xl))
            assertEquals(TextSize.XL, tick.look.look.value.textSize)
            click(choice(R.string.set_density, R.string.set_density_roomy))
            assertEquals(RowDensity.Roomy, tick.look.look.value.density)
            click(choice(R.string.set_theme, R.string.set_theme_dark))
            assertEquals(ThemeMode.Dark, tick.look.look.value.mode)
            assertEquals(ThemeMode.Dark, tick.look.mode.value)
            click(choice(R.string.set_language, R.string.set_lang_nl))
            assertEquals(AppLanguage.Dutch, tick.look.look.value.language)
            click(choice(R.string.set_language, R.string.set_lang_auto))
            assertEquals(AppLanguage.Auto, tick.look.look.value.language)
            for (name in listOf(choice(R.string.set_language, R.string.set_lang_en), choice(R.string.set_font, R.string.set_font_s), choice(R.string.set_density, R.string.set_density_compact))) {
                assertTrue("$name is ${touchSize(name)} dp", touchSize(name) >= 48f)
            }
            // What is saved on the account comes after it, each under its own name (DisplayAccountTest taps them).
            assertTrue("on the account: ${all()}", isHeading(s(R.string.nat_display_account)) && isHeading(s(R.string.set_celebrate)))
        }
    }

    @Test fun `what a feature saves on the account about the look stands inside Display`() {
        val party = object : Feature {
            override val id = "party"
            override val userSwitchable = false
            override val settingsSection = SettingsSection(id = "party", title = { "Celebration" }, group = SettingsGroup.Display, content = { Text("Confetti or fireworks") })
        }
        val tick = SampleTick("en")
        val features = FeatureRegistry(FeatureList.all + party, FeatureList.buildFlags(playStore = false), MemoryUserSwitches())
        app(tick, "en", today, settings(), features = features) {
            assertFalse("no row of its own", has("Celebration"))
            click(s(R.string.set_display))
            assertTrue("inside Display: ${all()}", isHeading(s(R.string.nat_display_account)) && has("Celebration") && has("Confetti or fireworks"))
        }
    }

    // ---------- Features ----------

    @Test fun `every switch has a real name and a line, never an id`() = both { lang ->
        val tick = SampleTick(lang)
        app(tick, lang, today, settings(SettingsBlocks.FEATURES)) {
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
        app(tick, lang, today, settings(SettingsBlocks.FEATURES)) {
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

    /** Robolectric's phone allows nothing by itself: location notifications are on, but the phone does not allow them. */
    @Test fun `a feature that is on says what the phone does not allow yet`() = both { lang ->
        val tick = SampleTick(lang)
        app(tick, lang, today, settings(SettingsBlocks.FEATURES)) {
            val line = s(R.string.nat_feature_needs, listOf(R.string.nat_phone_perm_notifications, R.string.nat_phone_perm_location).joinToString(", ") { s(it) })
            assertTrue("\"$line\": ${all()}", has(line))
            click(s(R.string.nat_line_places))
            assertFalse(tick.features.isEnabled("places"))
            assertFalse("off: nothing is needed", has(line))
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
            click("${s(R.string.set_title)}, ${s(R.string.nat_news_new)}")
            assertEquals(settings(), stack.current)
            assertTrue("the dot at the row: ${all()}", has(s(R.string.nat_news_new)))
            click(s(R.string.news_title))
            assertEquals(settings("news"), stack.current)
            assertTrue("the newest version: ${all()}", isHeading(News.day(newest.date, lang)) && has(s(newest.items.first().text)))
            assertEquals(newest.date, app.getSharedPreferences(NewsSeenStore.FILE, 0).getString(NewsSeenStore.KEY, null))
            back()
            assertFalse("seen: no dot at the row", has(s(R.string.nat_news_new)))
            back()
            assertTrue("and none at More: ${all()}", has(more) && !has(marked))
        }
    }

    @Test fun `news that was seen has no dot`() {
        app(SampleTick("en"), "en", today, settings()) {
            assertFalse(has(s(R.string.nat_news_new)))
            assertTrue(has(s(R.string.news_title)))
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
        app(tick, "en", today, settings(SettingsBlocks.DISPLAY)) {
            assertEquals(true, selected(choice(R.string.set_palette, R.string.set_palette_retro)))
            assertEquals(true, selected(choice(R.string.set_font, R.string.set_font_xl)))
            assertNull("a heading is no choice", selected(s(R.string.set_this_device)))
        }
    }
}
