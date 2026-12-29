package nl.detussenpartij.tick.ui

import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TextSize
import nl.detussenpartij.tick.core.design.ThemeMode
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.feature.settings.OwnSettings
import nl.detussenpartij.tick.feature.settings.SettingsBlocks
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

/** "Often used" at the top of Settings: the theme and the text size, the same choice as on Display. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class OftenUsedTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)
    private val today = Screen.Destination(Dest.TODAY)
    private fun settings(arg: String? = null) = Screen.Destination(Dest.SETTINGS, arg)

    private val heading get() = s(R.string.nat_often_used)
    private val theme get() = s(R.string.nat_opens_page, s(R.string.set_theme), s(R.string.set_display))
    private val size get() = s(R.string.set_font)
    private fun choice(mode: Int) = s(R.string.nat_choice, s(R.string.set_theme), s(mode))
    private val modes = listOf(R.string.set_theme_auto, R.string.set_theme_light, R.string.set_theme_dark)
    private fun AppStage.chosen() = modes.map { selected(choice(it)) }

    private fun both(flow: (String) -> Unit) = listOf("en", "nl").forEach(flow)

    private fun app(lang: String = "en", vararg screens: Screen = arrayOf(today, settings()), width: Int = 411, height: Int = 891, fontScale: Float = 1f, tick: SampleTick = SampleTick(lang), act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(screens.toList())
        appStage(tick, lang, fontScale = fontScale, width = width, height = height, dialogs = true, content = { Shell(tick.features, stack) }) { act(stack) }
    }

    @Test fun `it stands between what needs attention and the account, with its heading`() = both { lang ->
        app(lang) {
            assertTrue(isHeading(heading))
            val order = listOf(s(R.string.nat_often_used), theme, choice(R.string.set_theme_auto), choice(R.string.set_theme_light), choice(R.string.set_theme_dark), size, "Sam", s(R.string.set_display))
            val says = all()
            assertEquals("a screen reader hears them in this order: $says", order, says.filter { it in order }.distinct())
            assertTrue("a button that opens Display, 48 dp to touch", isButton(theme) && touchSize(theme) >= 48f)
            for (mode in modes) assertTrue("${s(mode)}: ${touchSize(choice(mode))} dp", touchSize(choice(mode)) >= 47.9f)
            assertTrue(isButton(size) && has(s(R.string.set_font_m)))
        }
    }

    @Test fun `the theme changes here and on Display, and the other way round`() = both { lang ->
        val tick = SampleTick(lang)
        app(lang, tick = tick) { stack ->
            assertEquals(listOf(true, false, false), chosen())
            click(choice(R.string.set_theme_dark))
            assertEquals("at once, and nothing opens", ThemeMode.Dark to listOf(today, settings()), tick.look.look.value.mode to stack.screens)
            assertEquals(listOf(false, false, true), chosen())
            click(theme)
            assertEquals("the name opens Display at the theme", settings(OwnSettings.THEME), stack.current)
            assertTrue(isHeading(s(R.string.set_display)))
            assertEquals("Display says the same", listOf(false, false, true), chosen())
            click(choice(R.string.set_theme_light))
            back()
            assertEquals("and the block follows Display", listOf(false, true, false), chosen())
            assertEquals(ThemeMode.Light, tick.look.look.value.mode)
        }
    }

    @Test fun `the text size changes here and on Display, and the other way round`() = both { lang ->
        val tick = SampleTick(lang)
        app(lang, tick = tick) { stack ->
            click(size)
            for (word in listOf(R.string.set_font_s, R.string.set_font_m, R.string.set_font_l, R.string.set_font_xl)) assertTrue("${s(word)}: ${all()}", has(s(word)))
            click(s(R.string.set_font_l))
            assertEquals(TextSize.L to listOf(today, settings()), tick.look.look.value.textSize to stack.screens)
            assertTrue("the row says it: ${all()}", has(s(R.string.set_font_l)) && !has(s(R.string.set_font_xl)))
            stack.open(Dest.SETTINGS, SettingsBlocks.arg(SettingsGroup.Display))
            settle()
            assertTrue("Display says it: ${all()}", has(s(R.string.set_font_l)))
            click(size)
            click(s(R.string.set_font_s))
            back()
            assertTrue("and the block follows: ${all()}", has(s(R.string.set_font_s)) && !has(s(R.string.set_font_l)))
        }
    }

    @Test fun `without a connection it works as well`() {
        val tick = SampleTick("en")
        tick.server.offline = true
        runBlocking { tick.repo.refresh() }
        app(tick = tick) {
            click(choice(R.string.set_theme_dark))
            click(size)
            click(s(R.string.set_font_xl))
            assertEquals(ThemeMode.Dark to TextSize.XL, tick.look.look.value.let { it.mode to it.textSize })
            assertEquals(listOf(false, false, true), chosen())
        }
    }

    @Test fun `it is away while you search, and the search has each of the two once`() = both { lang ->
        app(lang) {
            for (name in listOf(R.string.set_theme, R.string.set_font)) {
                type(s(R.string.nat_set_search), s(name).lowercase())
                assertFalse("${all()}", has(heading) || has(theme) || has(choice(R.string.set_theme_auto)))
                assertEquals("${s(name)} once: ${all()}", 1, tappable(s(name)))
            }
            type(s(R.string.nat_set_search), "")
            assertTrue(isHeading(heading) && canTap(theme))
        }
    }

    @Test fun `the buttons stand next to the name, and under it when they do not fit`() {
        app {
            val name = place(theme)
            val first = place(choice(R.string.set_theme_auto))
            val last = place(choice(R.string.set_theme_dark))
            assertTrue("$name $first", first.left >= name.right && first.top >= name.top && first.bottom <= name.bottom)
            assertTrue("inside the window: $last", last.right <= 411f && last.top == first.top)
            assertEquals("the row is 60 dp high", 60f, name.height, 0.6f)
        }
        for (lang in listOf("en", "nl")) app(lang, width = 360, fontScale = 1.5f) {
            val name = place(theme)
            val places = modes.map { place(choice(it)) }
            assertTrue("under it: $name $places", places.all { it.top >= name.bottom - 0.6f && it.left >= 0f && it.right <= 360f })
            assertTrue("$name", name.height >= 47.9f)
        }
    }

    @Test fun `on a tablet the name shows Display on the right, at the theme`() = app(width = 800, height = 1280) { stack ->
        click(s(R.string.set_advanced))
        assertFalse(isHeading(s(R.string.set_display)))
        click(theme)
        assertEquals(listOf(today, settings()), stack.screens)
        assertTrue("${all()}", isHeading(s(R.string.set_display)))
        assertEquals("both show the choice", 2, all().count { it == choice(R.string.set_theme_auto) })
        click(choice(R.string.set_theme_dark))
        assertEquals("they change together", listOf(false, false, true), chosen())
    }

    @Test fun `the window of the text size stays open when the phone is turned`() = app { _ ->
        click(size)
        turn(411)
        assertTrue("${all()}", has(s(R.string.set_font_xl)))
    }
}
