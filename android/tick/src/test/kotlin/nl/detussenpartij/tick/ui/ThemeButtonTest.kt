package nl.detussenpartij.tick.ui

import android.content.Context
import androidx.compose.foundation.layout.Row
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.LookHost
import nl.detussenpartij.tick.core.design.PrefsLookStore
import nl.detussenpartij.tick.core.design.TextSize
import nl.detussenpartij.tick.core.design.ThemeMode
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.calendar.CalendarFeature
import nl.detussenpartij.tick.feature.drive.DriveFeature
import nl.detussenpartij.tick.feature.help.HelpFeature
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.feature.settings.OwnSettings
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
 * The button light/dark at the right end of the top bar, held to `#btn-lightdark` of the web app (`toggleTheme` and
 * `paintThemeBtn` in public/settingsview.js; the moon and the sun in public/index.html, which of the two in
 * style.css): on a light screen the moon and "Dark screen", on a dark screen the sun and "Light screen"; a tap gives
 * the other one than what is on the screen, also while the theme follows the phone, and keeps that as the choice of
 * this phone, the one Settings → Display shows.
 *
 * The real shell on a (Robolectric) screen, in English and in Dutch; a tap is the action a screen reader would do on
 * the button with that name. Which icon is drawn is read from the pixels: the button is compared with the bar's own
 * button drawn with the moon and with the sun. How it looks: ThemeButtonScreenshotTest.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class ThemeButtonTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val today = Screen.Destination(Dest.TODAY)
    private fun tasks(view: TaskView = TaskView.All) = Screen.Destination(Dest.TASKS, view.arg)
    private fun settings(block: String? = null) = Screen.Destination(Dest.SETTINGS, block)

    /** What the button says on a light screen, and on a dark one: what a tap does (`ui.theme_dark`, `ui.theme_light`). */
    private val toDark: String get() = s(R.string.ui_theme_dark)
    private val toLight: String get() = s(R.string.ui_theme_light)

    /** "Theme: Dark": what a screen reader says for a choice of Theme in Display. */
    private fun theme(value: Int) = s(R.string.nat_choice, s(R.string.set_theme), s(value))

    private fun app(
        tick: SampleTick,
        lang: String,
        vararg screens: Screen,
        night: Boolean = false,
        width: Int = 411,
        fontScale: Float = 1f,
        act: AppStage.(BackStack) -> Unit,
    ) {
        val stack = BackStack(screens.toList())
        appStage(tick, lang, night = night, fontScale = fontScale, width = width, content = { Shell(tick.features, stack) }) { act(stack) }
    }

    private fun both(flow: (lang: String) -> Unit) = listOf("en", "nl").forEach(flow)

    /** A sample Tick whose phone keeps this theme. */
    private fun sample(lang: String, mode: ThemeMode = ThemeMode.Auto) = SampleTick(lang).also { it.look.setMode(mode) }

    /** The theme of the app and whether the phone itself is dark: the six ways a screen comes to be light or dark. */
    private class Case(val mode: ThemeMode, val phoneDark: Boolean) {
        val dark = when (mode) {
            ThemeMode.Auto -> phoneDark
            ThemeMode.Light -> false
            ThemeMode.Dark -> true
        }

        override fun toString() = "theme $mode on a ${if (phoneDark) "dark" else "light"} phone"
    }

    private val cases = ThemeMode.entries.flatMap { mode -> listOf(false, true).map { Case(mode, it) } }

    // ---------- which icon is on the screen ----------

    /** The bar's own button with the moon and with the sun, as it is drawn on a light and on a dark screen. */
    private val drawn: Map<Boolean, Map<String, IntArray>> by lazy {
        listOf(false, true).associateWith { dark ->
            val pictures = HashMap<String, IntArray>()
            appStage(sample("en", if (dark) ThemeMode.Dark else ThemeMode.Light), content = {
                Row {
                    BarAction(TickIcons.Moon, "moon") {}
                    BarAction(TickIcons.Sun, "sun") {}
                }
            }) {
                pictures["moon"] = pixels("moon")
                pictures["sun"] = pixels("sun")
            }
            assertFalse("the moon and the sun are not the same picture", pictures.getValue("moon").contentEquals(pictures.getValue("sun")))
            pictures
        }
    }

    /** The icon the button that says [label] shows on a screen that is light or [dark]: "moon" or "sun". */
    private fun AppStage.icon(label: String, dark: Boolean): String {
        val mine = pixels(label)
        val differ = drawn.getValue(dark).mapValues { (_, picture) -> if (picture.size != mine.size) mine.size else picture.indices.count { picture[it] != mine[it] } }
        val (name, off) = differ.minBy { it.value }.toPair()
        assertTrue("\"$label\" is drawn as the bar's button with the $name (pixels that differ of ${mine.size}: $differ)", off * 100 < mine.size)
        return name
    }

    // ---------- what a tap does ----------

    @Test fun `on a light screen the moon makes it dark, on a dark screen the sun makes it light, also when the theme followed the phone`() {
        drawn // before a screen of the app stands: drawing them is a screen of its own
        both { lang ->
            for (case in cases) {
                val tick = sample(lang, case.mode)
                app(tick, lang, today, night = case.phoneDark) {
                    // The name says what a tap does, not what the screen is.
                    val here = if (case.dark) toLight else toDark
                    val other = if (case.dark) toDark else toLight
                    assertTrue("$case ($lang): the button says \"$here\": ${all()}", has(here) && !has(other))
                    assertEquals("$case ($lang)", if (case.dark) "sun" else "moon", icon(here, dark = case.dark))

                    click(here)
                    val chosen = if (case.dark) ThemeMode.Light else ThemeMode.Dark
                    assertEquals("$case ($lang): the other one than what was on the screen", chosen, tick.look.look.value.mode)
                    assertEquals(chosen, tick.look.mode.value)
                    assertTrue("$case ($lang): now the button says \"$other\": ${all()}", has(other) && !has(here))
                    assertEquals("$case ($lang), after the tap", if (case.dark) "moon" else "sun", icon(other, dark = !case.dark))

                    // Once more: back to what the screen was, now as a choice. A tap never gives Automatic.
                    click(other)
                    assertEquals("$case ($lang): and back", if (case.dark) ThemeMode.Dark else ThemeMode.Light, tick.look.look.value.mode)
                    assertTrue(has(here) && !has(other))
                    assertEquals(if (case.dark) "sun" else "moon", icon(here, dark = case.dark))
                }
            }
        }
    }

    /** Which of Automatic, Light and Dark the block Display shows as chosen. */
    private fun AppStage.chosen(): List<Boolean?> = listOf(R.string.set_theme_auto, R.string.set_theme_light, R.string.set_theme_dark).map { selected(theme(it)) }

    @Test fun `Display shows the choice of the button at once, and the button follows a choice in Display`() = both { lang ->
        // On a tablet the page Display has the button in the bar too, so both stand on one screen.
        val tick = sample(lang)
        app(tick, lang, today, settings(OwnSettings.DISPLAY), width = 800) {
            assertEquals("a new install follows the phone: ${all()}", listOf(true, false, false), chosen())
            click(toDark)
            assertEquals("Display says Dark", listOf(false, false, true), chosen())
            click(toLight)
            assertEquals("Display says Light", listOf(false, true, false), chosen())

            // The other way round.
            click(theme(R.string.set_theme_dark))
            assertEquals(ThemeMode.Dark, tick.look.look.value.mode)
            assertTrue("on a dark screen the button offers light: ${all()}", has(toLight) && !has(toDark))
            click(theme(R.string.set_theme_light))
            assertTrue("on a light screen the button offers dark: ${all()}", has(toDark) && !has(toLight))
            click(theme(R.string.set_theme_auto))
            assertEquals(ThemeMode.Auto, tick.look.look.value.mode)
            assertTrue("Automatic on a light phone is a light screen", has(toDark) && !has(toLight))
        }
        // On a dark phone Automatic is a dark screen. Automatic comes back in Display; the button never gives it.
        val night = sample(lang)
        app(night, lang, today, settings(OwnSettings.DISPLAY), night = true, width = 800) {
            assertTrue("a dark phone: ${all()}", has(toLight) && !has(toDark))
            click(toLight)
            assertEquals(listOf(false, true, false), chosen())
            assertTrue(has(toDark))
            click(theme(R.string.set_theme_auto))
            assertEquals(listOf(true, false, false), chosen())
            assertTrue("back to the phone's own: dark", has(toLight) && !has(toDark))
        }
    }

    /** The real root of the app on the real store: the file Display keeps the theme in, and what Android is told. */
    @Test fun `the tap is kept in tick_look and told to the phone, as a choice in Display is`() {
        val app = RuntimeEnvironment.getApplication()
        val kept = { app.getSharedPreferences(PrefsLookStore.FILE, Context.MODE_PRIVATE).getString(PrefsLookStore.THEME, null) }
        // A phone that takes the theme of an app, as Android does (`UiModeManager.setApplicationNightMode`).
        val heard = ArrayList<ThemeMode>()
        val phone = object : LookHost {
            override fun setNight(mode: ThemeMode, told: ThemeMode?): ThemeMode? {
                if (told != mode) heard += mode
                return mode
            }
        }
        // Reads and writes on the calling thread, so the test sees the result at once.
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val store = PrefsLookStore(app, scope, phone)
        // What a start of the app itself tells the phone is LookTest's; here it is about the taps.
        heard.clear()
        val tick = SampleTick("en")
        appStage(tick, "en", content = { AppRoot(tick.features, tick.repo, tick.actions, store) }) {
            assertEquals("a new install", null, kept())
            click(toDark)
            assertEquals("dark", kept())
            assertEquals("Android hears it, so the window of the next start and the old screens are dark too", listOf(ThemeMode.Dark), heard)
            assertEquals("the next start of the app", ThemeMode.Dark, PrefsLookStore(app, scope).mode.value)
            assertTrue("the whole app is dark at once: the button offers light", has(toLight) && !has(toDark))

            // Settings → Display, through the menu: it shows what the button chose.
            click(s(R.string.bb_more))
            click(s(R.string.set_title), last = true)
            click(s(R.string.set_display))
            assertEquals(true, selected(theme(R.string.set_theme_dark)))
            assertFalse("the page has the choice itself, on a phone without the button: ${all()}", has(toLight))
            click(theme(R.string.set_theme_light))
            assertEquals("light", kept())
            assertEquals(true, selected(theme(R.string.set_theme_light)))
            click(theme(R.string.set_theme_auto))
            assertEquals("auto", kept())
            assertEquals(listOf(ThemeMode.Dark, ThemeMode.Light, ThemeMode.Auto), heard)
            repeat(2) { back() }
            assertTrue("the phone is light", has(toDark))
        }
    }

    // ---------- where it stands ----------

    @Test fun `every screen with the top bar has the button at its right end, a button of 48 dp`() = both { lang ->
        val home = if (lang == "nl") "Thuis" else "Home"
        val screens = listOf(
            today, tasks(), tasks(TaskView.Inbox), tasks(TaskView.OneList(home)), tasks(TaskView.Done),
            Screen.Destination(Dest.SEARCH, TaskView.All.arg), Screen.Destination(Dest.TRASH),
            Screen.Destination(CalendarFeature.DEST), Screen.Destination(ManagerFeature.DEST),
            Screen.Destination(HelpFeature.HELP), Screen.Destination(LegacyPhone.SCREEN),
        )
        for (screen in screens) {
            app(sample(lang), lang, *(if (screen == today) arrayOf(today) else arrayOf(today, screen))) { stack ->
                val on = "${screen.id} ${screen.arg.orEmpty()} ($lang)"
                assertEquals("$on is a screen of the app", screen, stack.current)
                assertTrue("$on: ${all()}", canClick(toDark) && isButton(toDark))
                assertTrue("$on: ${touchSize(toDark)} dp to touch", touchSize(toDark) >= 48f)
                // The window is 411 dp wide; after the button only the 4 dp at the end of the bar.
                val at = place(toDark)
                assertTrue("$on: at the right end of the bar, at the top: $at", at.right <= 411.5f && at.right >= 411f - 8f && at.top < 60f)
                // What else the bar offers stands left of it: the place of the button is the same on every screen.
                val others = listOfNotNull(
                    s(R.string.ui_search).takeIf { ShellNav.view(screen) != null },
                    home.takeIf { screen == tasks(TaskView.OneList(home)) },
                )
                for (other in others) assertTrue("$on: \"$other\" left of the button: ${place(other)} $at", canClick(other) && place(other).right <= at.left)
            }
        }
    }

    /** `html[data-drive] #btn-lightdark { display: none }`: nothing to fiddle with while driving. */
    @Test fun `driving mode has no button, as in the web app`() = both { lang ->
        val drive = Screen.Destination(DriveFeature.DEST)
        app(LinesTick(lang).tick, lang, today, drive) { stack ->
            assertEquals("the driving screen", drive, stack.current)
            assertTrue("its bar is that of the screen under it: ${all()}", isHeading(s(R.string.today_title)))
            assertFalse(has(toDark) || has(toLight))
            back()
            assertTrue("back on Today it is there again: ${all()}", has(toDark))
        }
    }

    /** As the web app on a phone: a sheet or the open task lies over the bar. */
    @Test fun `under a sheet or an open task the bar is not there, so neither is the button`() {
        app(sample("en"), "en", tasks(TaskView.OneList("Work")), Screen.Destination(Dest.LIST_MENU, "Work")) {
            assertFalse(all().toString(), has(toDark) || has(toLight))
            back()
            assertTrue(has(toDark))
        }
        // The card for a new task covers nothing: it stands in the list.
        app(sample("en"), "en", today, Screen.Destination(Dest.ADD, TaskView.Today.arg)) { assertTrue(all().toString(), has(toDark)) }
        app(sample("en"), "en", tasks(), Screen.Destination(Dest.TASK, "bill")) {
            assertFalse(all().toString(), has(toDark) || has(toLight))
        }
    }

    // ---------- nothing else changes ----------

    @Test fun `a tap changes the look and nothing else, the screens and what was typed stay`() = both { lang ->
        val home = tasks(TaskView.OneList(if (lang == "nl") "Thuis" else "Home"))
        val search = Screen.Destination(Dest.SEARCH, home.arg)
        val tick = sample(lang)
        app(tick, lang, today, home, search) { stack ->
            val field = s(R.string.ui_search)
            type(field, "bread")
            click(toDark)
            assertEquals(ThemeMode.Dark, tick.look.look.value.mode)
            assertEquals("the same screens, in the same order", listOf(today, home, search), stack.screens)
            assertEquals("what was typed", "bread", text(field))
            click(toLight)
            assertEquals(listOf(today, home, search), stack.screens)
            assertEquals("bread", text(field))
            back()
            assertEquals("Back still leads where it led", home, stack.current)
        }
    }

    /** With a sheet or a task open the button is out of reach, but the theme can still change (the phone turns dark). */
    @Test fun `a change of theme keeps the text typed in the card for a new task, and the open task`() = both { lang ->
        val tick = sample(lang)
        val add = Screen.Destination(Dest.ADD, TaskView.Today.arg)
        app(tick, lang, today, add) { stack ->
            val field = s(R.string.ui_new_task)
            type(field, "Half a thought")
            tick.look.setMode(ThemeMode.Dark)
            settle()
            assertEquals("the card is still open", listOf(today, add), stack.screens)
            assertEquals("Half a thought", text(field))
        }
        val bill = Screen.Destination(Dest.TASK, "bill")
        val other = sample(lang)
        app(other, lang, tasks(), bill) { stack ->
            val title = other.task("bill").title
            assertTrue("the open task: ${all()}", has(title))
            other.look.setMode(ThemeMode.Dark)
            settle()
            assertEquals(listOf(tasks(), bill), stack.screens)
            assertTrue("still open: ${all()}", has(title))
        }
    }

    // ---------- a narrow phone, the largest text ----------

    /** 360 dp wide, text size XL on top of the phone's font at 150%, a list of your own: the fullest bar there is. */
    @Test fun `on a narrow phone with the largest text the title, search, the gear and the button stand next to each other`() = both { lang ->
        val name = if (lang == "nl") "Boodschappen" else "Groceries"
        val tick = sample(lang).also { t -> t.look.change { it.copy(textSize = TextSize.XL) } }
        app(tick, lang, today, tasks(TaskView.OneList(name)), width = 360, fontScale = 1.5f) {
            val title = place(name, heading = true)
            val search = place(s(R.string.ui_search))
            // The menu of the list is in the title (GearButtonTest).
            val gear = place(s(R.string.set_title))
            val button = place(toDark)
            val row = listOf(title, search, gear, button)
            assertTrue("in this order, none over another: $row", row.zipWithNext().all { (left, right) -> left.right <= right.left })
            assertTrue("all inside the window: $row", title.left >= 0f && button.right <= 360f)
            // 48 dp, give or take the rounding of a float.
            for (action in listOf(search, gear, button)) assertTrue("48 dp to touch: $action", action.width >= 47.9f && action.height >= 47.9f)
            assertTrue("the title keeps the rest, the larger part of the bar: ${title.width} dp", title.width >= 125f)
        }
    }
}
