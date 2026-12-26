package nl.detussenpartij.tick.ui

import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TextSize
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.calendar.CalendarFeature
import nl.detussenpartij.tick.feature.drive.DriveFeature
import nl.detussenpartij.tick.feature.help.HelpFeature
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.feature.settings.OwnSettings
import nl.detussenpartij.tick.feature.settings.SettingsBlocks
import nl.detussenpartij.tick.screenshots.LinesTick
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The gear in the top bar, held to `#btn-gear` of the web app (public/app.js, sidebar.js and style.css): Settings in
 * one tap from every screen, directly left of light/dark, blue while Settings is open (a tap does nothing then), with
 * the dot of "What's new", and not in driving mode. And it never gives way, however little room there is.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class GearButtonTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val today = Screen.Destination(Dest.TODAY)
    private fun tasks(view: TaskView = TaskView.All) = Screen.Destination(Dest.TASKS, view.arg)
    private fun settings(block: String? = null) = Screen.Destination(Dest.SETTINGS, block)
    private val gear: String get() = s(R.string.set_title)
    private val theme: String get() = s(R.string.ui_theme_dark)

    private fun app(tick: SampleTick, lang: String, vararg screens: Screen, width: Int = 411, fontScale: Float = 1f, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(screens.toList())
        appStage(tick, lang, fontScale = fontScale, width = width, content = { Shell(tick.features, stack) }) { act(stack) }
    }

    private fun both(flow: (lang: String) -> Unit) = listOf("en", "nl").forEach(flow)

    @Test fun `every screen with the top bar has the gear directly left of light or dark, a button of 48 dp`() = both { lang ->
        val home = if (lang == "nl") "Thuis" else "Home"
        val screens = listOf(
            today, tasks(), tasks(TaskView.Inbox), tasks(TaskView.OneList(home)), tasks(TaskView.Done),
            Screen.Destination(Dest.SEARCH, TaskView.All.arg), Screen.Destination(Dest.TRASH),
            Screen.Destination(CalendarFeature.DEST), Screen.Destination(ManagerFeature.DEST),
            settings(), settings(SettingsBlocks.arg(SettingsGroup.Display)), settings(OwnSettings.ABOUT), Screen.Destination(HelpFeature.HELP), Screen.Destination(LegacyPhone.SCREEN),
        )
        for (screen in screens) {
            app(SampleTick(lang), lang, *(if (screen == today) arrayOf(today) else arrayOf(today, screen))) {
                val on = "${screen.id} ${screen.arg.orEmpty()} ($lang)"
                assertTrue("$on: ${all()}", canTap(gear) && isButton(gear))
                assertTrue("$on: ${touchSize(gear)} dp to touch", touchSize(gear) >= 47.9f)
                val at = place(gear)
                assertEquals("$on: against the button light/dark: $at ${place(theme)}", place(theme).left, at.right, 0.6f)
                assertEquals("$on: blue only while Settings is open", screen.id == Dest.SETTINGS, selected(gear))
            }
        }
    }

    @Test fun `a tap opens Settings over the screen that is there, and Back leads there again`() = both { lang ->
        val home = tasks(TaskView.OneList(if (lang == "nl") "Thuis" else "Home"))
        app(SampleTick(lang), lang, today, home) { stack ->
            click(gear)
            assertEquals(listOf(today, home, settings()), stack.screens)
            assertTrue("the start of Settings: ${all()}", has(s(R.string.set_display)))
            // In Settings a tap does nothing.
            click(gear)
            assertEquals(listOf(today, home, settings()), stack.screens)
            // From one of its groups, and from a screen opened out of it, back to the start of Settings.
            click(s(R.string.set_display))
            assertEquals(settings(SettingsBlocks.arg(SettingsGroup.Display)), stack.current)
            click(gear)
            assertEquals(listOf(today, home, settings()), stack.screens)
            stack.open(HelpFeature.HELP)
            settle()
            click(gear)
            assertEquals(listOf(today, home, settings()), stack.screens)
            back()
            assertEquals(home, stack.current)
        }
        // A group that was opened by itself (a link): the start comes in its place, not on top of it.
        app(SampleTick(lang), lang, today, settings(OwnSettings.DISPLAY)) { stack ->
            click(gear)
            assertEquals(listOf(today, settings()), stack.screens)
        }
    }

    @Test fun `with news the gear has the dot, and says so`() = both { lang ->
        val tick = SampleTick(lang).also { it.newsSeen = null }
        fun news() = s(R.string.set_title) + ", " + s(R.string.nat_news_new)
        app(tick, lang, today) {
            assertTrue("a button that says \"${news()}\": ${all()}", isButton(news()) && canTap(news()))
        }
        app(SampleTick(lang), lang, today) { assertFalse(all().toString(), has(news())) }
    }

    /** `html[data-drive] #btn-gear { display: none }`. */
    @Test fun `driving mode has no gear, as in the web app`() = both { lang ->
        app(LinesTick(lang).tick, lang, today, Screen.Destination(DriveFeature.DEST)) {
            assertFalse(all().toString(), canTap(gear))
            back()
            assertTrue(all().toString(), canTap(gear))
        }
    }

    // ---------- little room ----------

    private fun narrow(lang: String, large: Boolean, offline: Boolean, name: String, act: AppStage.(BackStack) -> Unit) {
        val tick = SampleTick(lang).also { t -> if (large) t.look.change { it.copy(textSize = TextSize.XL) } }
        if (offline) {
            tick.server.offline = true
            runBlocking { tick.repo.refresh() }
        }
        app(tick, lang, today, tasks(TaskView.OneList(name)), width = 360, fontScale = if (large) 1.5f else 1f, act = act)
    }

    private fun inOrder(row: List<Rect>) {
        assertTrue("in this order, none over another: $row", row.zipWithNext().all { (left, right) -> left.right <= right.left + 0.1f })
        assertTrue("all inside the window: $row", row.first().left >= 0f && row.last().right <= 360f)
    }

    @Test fun `on a narrow phone with the largest text and no connection the gear stays, and the name of the list opens its menu`() = both { lang ->
        val name = if (lang == "nl") "Boodschappen" else "Groceries"
        for (offline in listOf(false, true)) narrow(lang, large = true, offline = offline, name = name) { stack ->
            val title = place(name, heading = true)
            val buttons = listOf(place(s(R.string.nat_back)), place(s(R.string.ui_search)), place(gear), place(theme))
            inOrder(listOf(buttons[0], title) + buttons.drop(1))
            for (button in buttons) assertTrue("48 dp to touch: $button", button.width >= 47.9f && button.height >= 47.9f)
            assertEquals(offline, has(s(R.string.render_offline)))
            // The dots gave way: the title does what they did, as in the web app.
            assertFalse(all().toString(), has(s(R.string.lists_menu_named, name)))
            assertTrue("the title keeps ${title.width} dp", title.width >= 100f)
            assertTrue(isButton(name) && touchSize(name) >= 47.9f)
            click(name)
            assertEquals(Screen.Destination(Dest.LIST_MENU, name), stack.current)
        }
    }

    @Test fun `at the normal text size, and with a short name, the dots stay`() = both { lang ->
        val long = if (lang == "nl") "Boodschappen" else "Groceries"
        for (offline in listOf(false, true)) narrow(lang, large = false, offline = offline, name = long) {
            inOrder(listOf(place(s(R.string.nat_back)), place(long, heading = true), place(s(R.string.ui_search)), place(s(R.string.lists_menu_named, long)), place(gear), place(theme)))
            assertFalse("only the dots open the menu", canTap(long))
        }
    }
}
