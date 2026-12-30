package nl.detussenpartij.tick.ui

import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.toArgb
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TextSize
import nl.detussenpartij.tick.core.design.TickPalettes
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.notify.Notices
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.calendar.CalendarFeature
import nl.detussenpartij.tick.feature.devices.DevicesFeature
import nl.detussenpartij.tick.feature.help.HelpFeature
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.feature.phonecal.PhoneCalFeature
import nl.detussenpartij.tick.feature.settings.OwnSettings
import nl.detussenpartij.tick.feature.settings.SettingsBlocks
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.screenshots.SettingsTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The bars around Settings. On a phone the top bar is for Settings alone (the way back, and the search field or the
 * name of the page) and there is no bar at the bottom; on a tablet the bar is the one of every screen. And on every
 * other screen of a phone nothing changed.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class SettingsBarTest {
    private fun s(id: Int): String = RuntimeEnvironment.getApplication().getString(id)
    private val today = Screen.Destination(Dest.TODAY)
    private val list = Screen.Destination(Dest.TASKS, TaskView.Inbox.arg)
    private val calendar = Screen.Destination(CalendarFeature.DEST)
    private val help = Screen.Destination(HelpFeature.HELP)
    private fun settings(arg: String? = null) = Screen.Destination(Dest.SETTINGS, arg)
    private fun group(group: SettingsGroup) = settings(SettingsBlocks.arg(group))

    private val field get() = s(R.string.nat_set_search)
    private val arrow get() = s(R.string.nat_back)
    private val gear get() = s(R.string.set_title)
    private val moon get() = s(R.string.ui_theme_dark)
    private val plus get() = s(R.string.ui_new_task)

    private fun app(vararg screens: Screen, lang: String = "en", width: Int = 411, height: Int = 891, fontScale: Float = 1f, tick: SampleTick = SampleTick(lang), act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(screens.toList())
        appStage(tick, lang, fontScale = fontScale, width = width, height = height, content = { Shell(tick.features, stack) }) { act(stack) }
    }

    private fun AppStage.bottomBar() = inView(s(R.string.bb_nav))
    private fun AppStage.quiet(what: String) {
        assertFalse("$what: no gear, no moon: ${all()}", canTap(gear) || canTap(moon))
        assertFalse("$what: no bar at the bottom, no plus: ${all()}", bottomBar() || canTap(plus))
        assertTrue("$what: the way back, ${touchSize(arrow)} dp", isButton(arrow) && touchSize(arrow) >= 47.9f)
    }

    // ---------- a phone ----------

    @Test fun `on a phone the search field stands next to the way back, and nothing else`() = listOf("en", "nl").forEach { lang ->
        app(today, settings(), lang = lang) {
            quiet("the start")
            val back = place(arrow)
            val at = spot(field)
            assertTrue("behind the arrow, on one line with it: $back $at", at.left >= back.right && at.center.y in back.top..back.bottom)
            assertTrue("it is called Settings still: ${panes()}", s(R.string.set_title) in panes())
            assertFalse("the name is not drawn", isHeading(s(R.string.set_title)))
        }
    }

    @Test fun `the pages behind it, and what is opened out of them, have the way back and their name`() {
        for ((screens, name) in listOf(
            listOf(settings(), group(SettingsGroup.Notify)) to R.string.set_notifications,
            listOf(settings(), settings(OwnSettings.ABOUT)) to R.string.help_title,
            listOf(settings(), Screen.Destination(LegacyPhone.SCREEN)) to R.string.nat_phone_perms_title,
            listOf(settings(), group(SettingsGroup.Help), help) to R.string.help_title,
        )) app(today, *screens.toTypedArray()) { stack ->
            quiet("$screens")
            assertTrue("$screens: ${all()}", isHeading(s(name)))
            assertFalse(inView(field))
            click(arrow)
            assertEquals(listOf(today) + screens.dropLast(1), stack.screens)
        }
    }

    @Test fun `the arrow does what the phone's own back does - first the search ends, then you are where you came from`() {
        val ways: List<AppStage.() -> Unit> = listOf({ click(arrow) }, { back() })
        for (from in listOf(today, list, calendar, Screen.Destination(ManagerFeature.DEST), help)) for (way in ways) {
            val before = if (from == today) listOf(today) else listOf(today, from)
            app(*before.toTypedArray()) { stack ->
                val bar = bottomBar()
                click(gear)
                assertEquals("over $from", before + settings(), stack.screens)
                type(field, "dark")
                assertEquals("dark", text(field))
                way()
                assertEquals("the search ended, and nothing else", "" to before + settings(), text(field) to stack.screens)
                way()
                assertEquals("back at $from", before, stack.screens)
                assertTrue("with the bars of before: ${all()}", bar && bottomBar() && canTap(gear) && canTap(moon) && canTap(plus))
            }
        }
    }

    @Test fun `with nothing under it the arrow leads to the tasks`() = app(settings()) { stack ->
        click(arrow)
        assertEquals(listOf(Screen.Destination(Dest.TASKS, TaskView.All.arg)), stack.screens)
        assertTrue(bottomBar())
    }

    @Test fun `what was typed and the page that was open are there after the phone was turned or the app was stopped`() {
        app(today, settings()) { stack ->
            type(field, "dark")
            turn(411)
            assertEquals("made again", "dark", text(field))
            turn(891)
            assertEquals("on its side the field is above the list", "dark", text(field))
            assertTrue(canTap(gear))
            turn(411)
            assertEquals("dark", text(field))
            quiet("upright again")
            assertEquals(listOf(today, settings()), stack.screens)
        }
        app(today, settings(), group(SettingsGroup.Notify)) { stack ->
            turn(411)
            assertEquals(listOf(today, settings(), group(SettingsGroup.Notify)), stack.screens)
            assertTrue(isHeading(s(R.string.set_notifications)))
        }
    }

    @Test fun `the page that was chosen on its side is the one that shows upright`() {
        app(today, settings(), width = 891, height = 411) { stack ->
            click(s(R.string.set_advanced))
            assertEquals("beside the list", listOf(today, settings()), stack.screens)
            turn(411)
            assertEquals(listOf(today, settings(), group(SettingsGroup.Advanced)), stack.screens)
            assertTrue(isHeading(s(R.string.set_advanced)))
            back()
            assertTrue("the start under it", inView(field))
        }
        app(today, settings(), group(SettingsGroup.Notify), width = 891, height = 411) { stack ->
            click(s(R.string.set_advanced))
            turn(411)
            assertEquals("in its place", listOf(today, settings(), group(SettingsGroup.Advanced)), stack.screens)
        }
    }

    @Test fun `the field keeps its room with the largest text on a narrow phone`() {
        val tick = SampleTick("nl").also { t -> t.look.change { it.copy(textSize = TextSize.XL) } }
        app(today, settings(), lang = "nl", width = 360, fontScale = 1.5f, tick = tick) {
            quiet("narrow")
            assertTrue("${spot(field)}", spot(field).right <= 360f && spot(field).width >= 200f)
        }
    }

    // ---------- the other screens ----------

    @Test fun `every other screen of a phone has its bars as before`() {
        for (screen in listOf(today, list, Screen.Destination(Dest.TASKS, TaskView.Done.arg), Screen.Destination(Dest.TRASH), calendar, Screen.Destination(ManagerFeature.DEST), help)) {
            app(*(if (screen == today) arrayOf(today) else arrayOf(today, screen))) {
                assertTrue("$screen: ${all()}", bottomBar() && canTap(plus) && canTap(gear) && canTap(moon))
                assertFalse("$screen: no arrow", canTap(arrow))
            }
        }
        app(today, Screen.Destination(LegacyPhone.SCREEN)) { assertTrue("opened from elsewhere: ${all()}", bottomBar() && canTap(gear) && canTap(arrow)) }
    }

    /** A link of the web app, the app shortcut "Phone settings" and an old shortcut to Settings, while the app is open somewhere. */
    @Test fun `what asks for a page of Settings from outside leads back to where you were`() {
        val phone = Screen.Destination(LegacyPhone.SCREEN)
        val wanted = listOf(settings(), settings(TickLinks.PHONECAL), phone)
        for (from in listOf(today, list, calendar, help)) for (to in wanted) {
            val before = if (from == today) listOf(today) else listOf(today, from)
            app(*before.toTypedArray(), tick = withCalendars()) { stack ->
                ask(to)
                assertEquals("$to over $from", before + to, stack.screens)
                click(arrow)
                assertEquals("$to, and back at $from", before, stack.screens)
                assertTrue("with its bars: ${all()}", bottomBar() && canTap(gear))
            }
        }
        // Settings lay on the Calendar already, at another page.
        val before = listOf(today, calendar, settings(), group(SettingsGroup.Notify))
        for (to in wanted) app(*before.toTypedArray(), tick = withCalendars()) { stack ->
            ask(to)
            assertEquals(before + to, stack.screens)
            quiet("$to")
            repeat(3) { click(arrow) }
            assertEquals("$to: step by step", before.take(2), stack.screens)
        }
        // A row of the widget or a reminder: its task lies over the page, and back leads to the page.
        app(today, calendar, settings()) { stack ->
            OpenRequests.accept(Intent().putExtra(Notices.EXTRA_TASK, "meeting"))
            until("the task: ${stack.screens}") { stack.screens.size == 4 }
            back()
            assertEquals(listOf(today, calendar, settings()), stack.screens)
        }
    }

    /** A Tick that can show the calendars of the phone. */
    private fun withCalendars() = SampleTick().also { it.features.setServerConfig(ServerConfig(flags = mapOf(PhoneCalFeature.SERVER_FLAG to true))) }

    private fun AppStage.ask(to: Screen.Destination) {
        OpenRequests.accept(Intent().putExtra(Notices.EXTRA_SCREEN, to.id).putExtra(OpenRequests.EXTRA_ARG, to.arg))
        until("$to was asked for") { OpenRequests.request.value == null }
    }

    // ---------- a tablet ----------

    @Test fun `on a tablet the menu and the buttons stay, with the field above the list`() {
        for ((width, height) in listOf(800 to 1280, 1280 to 800)) app(today, settings(), width = width, height = height) {
            assertTrue("$width: ${all()}", canTap(gear) && canTap(moon) && isHeading(s(R.string.set_title)))
            assertEquals("$width: ☰ where the menu is not beside it", width < 1024, canTap(s(R.string.ui_menu)))
            assertFalse(canTap(arrow))
            assertTrue("$width: under the bar", spot(field).top >= place(moon).bottom - 0.6f)
            assertFalse("the bar has the name", s(R.string.set_title) in panes())
        }
    }

    // ---------- the colour ----------

    /** The colour at a place in dp; from the right or the bottom with a negative one. */
    private fun AppStage.colours(): (Float, Float) -> Int {
        val file = File.createTempFile("tick-bar", ".png")
        try {
            capture(file)
            val image = BitmapFactory.decodeFile(file.path)
            val density = activity.resources.displayMetrics.density
            return { x, y -> image.getPixel(((if (x < 0) image.width / density + x else x) * density).toInt(), ((if (y < 0) image.height / density + y else y) * density).toInt()) }
        } finally {
            file.delete()
        }
    }

    @Test fun `the grey of the page goes on under the bar and beside the page, and no other screen has it`() {
        val grey = TickPalettes.Standard.light.fill.toArgb()
        val white = TickPalettes.Standard.light.bg.toArgb()
        app(today, settings()) { colours().let { at -> assertEquals(listOf(grey, grey, grey), listOf(at(2f, 2f), at(4f, 400f), at(4f, -2f))) } }
        app(today, settings(), width = 900, height = 1200) { colours().let { at -> assertEquals(listOf(grey, grey, grey), listOf(at(2f, 2f), at(2f, 600f), at(-2f, 600f))) } }
        app(today, width = 900, height = 1200) { colours().let { at -> assertEquals(listOf(white, white, white), listOf(at(2f, 2f), at(2f, 600f), at(-2f, 600f))) } }
        app(today, list) { assertEquals(white, colours()(2f, 2f)) }
        // What is opened out of Settings and has the same rows keeps it; Help is a page to read.
        for (id in listOf(LegacyPhone.SCREEN, DevicesFeature.SCREEN)) for ((width, height) in listOf(411 to 891, 900 to 1200)) app(today, settings(), Screen.Destination(id), width = width, height = height, tick = SettingsTick("en").tick) { stack ->
            assertEquals(3, stack.screens.size)
            assertFalse("$id: ${all()}", isHeading(s(R.string.set_title)))
            colours().let { at -> assertEquals("$id at $width", listOf(grey, grey, grey), listOf(at(2f, 2f), at(4f, 400f), at(4f, -2f))) }
        }
        app(today, settings(), help) { assertEquals(white, colours()(2f, 2f)) }
        // The square of a button is seen on both: grey on white, white on grey.
        for ((screens, square) in listOf(arrayOf(today) to grey, arrayOf(today, settings()) to white)) app(*screens, width = 900, height = 1200) {
            place(moon).let { at -> assertEquals(square, colours()(at.center.x, at.center.y - 14f)) }
        }
    }
}
