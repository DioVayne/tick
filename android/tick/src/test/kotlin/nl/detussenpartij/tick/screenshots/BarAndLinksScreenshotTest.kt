package nl.detussenpartij.tick.screenshots

import nl.detussenpartij.tick.CalendarTick
import nl.detussenpartij.tick.R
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The bottom bar with parts of the app switched off, and calendars that are in Tick already: on the page Calendars of
 * Settings, in the windows and on the Calendar. Run with `-Pscreenshots`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class BarAndLinksScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))
    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private val page = Screen.Destination(Dest.SETTINGS, SettingsBlocks.arg(SettingsGroup.Calendars))
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    /** How a picture is taken: language, dark, text size, width and palette. */
    private class Look(val lang: String, val night: Boolean = false, val font: Float = 1f, val width: Int = 411, val palette: String = "default") {
        val name = listOfNotNull(lang, if (night) "dark" else "light", "font150".takeIf { font != 1f }, "$width".takeIf { width != 411 }, palette.takeIf { it != "default" }).joinToString("-")
    }

    private val looks = listOf(Look("nl"), Look("en", night = true), Look("nl", font = 1.5f, width = 360), Look("en", palette = "retro"))

    @Test fun `the bar with every combination of parts switched off`() {
        val parts = listOf(Dest.TODAY, "calendar", "manager")
        for (bits in 0..7) for (look in listOf(Look("nl"), Look("en", night = true, font = 1.5f, width = 360, palette = "retro"))) {
            val off = parts.filterIndexed { i, _ -> bits and (1 shl i) != 0 }
            val tick = PlanTick(look.lang).tick
            tick.look.change { it.copy(palette = look.palette) }
            off.forEach { tick.features.context.user.set(it, false) }
            appStage(tick, look.lang, look.night, look.font, width = look.width, content = { Shell(tick.features, BackStack(tasks)) }) {
                dir.mkdirs()
                capture(File(dir, "bar-${if (off.isEmpty()) "all" else "without-" + off.joinToString("-")}-${look.name}.png"))
            }
        }
    }

    private fun shot(name: String, look: Look, screen: Screen.Destination, sample: () -> LinkSample, windows: Boolean = false, act: AppStage.(LinkSample) -> Unit) = sample().use { of ->
        of.tick.look.change { it.copy(palette = look.palette) }
        val stack = BackStack(if (screen == page) listOf(tasks, Screen.Destination(Dest.SETTINGS), page) else listOf(tasks, screen))
        appStage(of.tick, look.lang, look.night, look.font, width = look.width, dialogs = windows, content = { Shell(of.tick.features, stack) }) {
            act(of)
            dir.mkdirs()
            File(dir, "$name-${look.name}.png").let { if (windows) captureScreen(it) else capture(it) }
        }
    }

    private fun has(stage: AppStage, id: Int, vararg args: Any) = stage.all().any { s(id, *args) in it }

    @Test fun `the page - in Tick already`() {
        for (look in looks + Look("nl", width = 900)) shot("links-in", look, page, {
            LinkSample(look.lang) {
                calendars.link(workName, work, device = here, ago = LinkSample.HOUR)
                calendars.link(homeName, home, device = here, ago = LinkSample.HOUR)
            }
        }) { until("recognised") { has(this, R.string.nat_phonecal_in_status_many, "2") } }
    }

    @Test fun `the page - silent, twice and one that is not here`() {
        for (look in looks) shot("links-wrong", look, page, {
            LinkSample(look.lang) {
                calendars.link(workName, work, device = here, ago = 3 * LinkSample.DAY)
                mine("2", homeName, home)
                calendars.link(homeName, home, device = "Galaxy Tab", ago = LinkSample.HOUR)
                calendars.link(if (look.lang == "nl") "Oud werk" else "Old work", work.take(1), device = "Galaxy A5", ago = 12 * LinkSample.DAY)
            }.also { it.prefs().edit().putString("phoneCalsOwn", """{"2":"own2"}""").commit() }
        }) { until("the warnings") { has(this, R.string.nat_phonecal_quiet, "3") && has(this, R.string.nat_phonecal_twice, "Galaxy Tab") } }
    }

    @Test fun `the page - there twice, for certain and most likely, and one that may be there`() {
        for (look in looks + Look("nl", night = true)) shot("links-twice", look, page, {
            LinkSample(look.lang) {
                mine("1", workName, work)
                calendars.link(workName, work, device = here, ago = LinkSample.HOUR)
                mine("2", homeName, home)
                calendars.link(homeName, home.take(2), device = here, ago = LinkSample.HOUR)
                calendars.link(sportsName, emptyList(), device = here, ago = LinkSample.HOUR)
            }.also { it.prefs().edit().putString("phoneCalsOwn", """{"1":"own1","2":"own2"}""").commit() }
        }) { until("the warnings") { listOf(R.string.nat_phonecal_twice, R.string.nat_phonecal_twice_likely, R.string.nat_phonecal_maybe).all { has(this, it, s(R.string.nat_phonecal_via_app, CalendarTick.HERE)) } } }
    }

    @Test fun `the start of Settings - how many calendars`() {
        for (look in listOf(Look("nl"), Look("nl", night = true), Look("nl", font = 1.5f, width = 360))) shot("links-home", look, Screen.Destination(Dest.SETTINGS), {
            LinkSample(look.lang) { (1..10).forEach { calendars.link("Agenda $it", emptyList(), device = here) } }
        }) { until("counted") { has(this, R.string.nat_now_cal_many, "10") } }
    }

    @Test fun `the page - one fell away`() {
        for (look in looks.take(2)) shot("links-gone", look, page, {
            LinkSample(look.lang).also { it.prefs().edit().putString("phoneCalsLinks", """{"links":{"1":{"feed":"x","name":"${it.workName}","device":"Galaxy Tab","host":""}}}""").commit() }
        }) { until("asked") { has(this, R.string.nat_phonecal_use) } }
    }

    @Test fun `the windows`() {
        for (look in looks) {
            shot("links-window-in", look, page, { LinkSample(look.lang) { calendars.link(workName, work, device = here, ago = LinkSample.HOUR) } }, windows = true) { of ->
                until("recognised") { has(this, R.string.nat_phonecal_in_status_one) }
                click(of.workName)
                until("the window") { has(this, R.string.nat_phonecal_also) }
            }
            shot("links-window-page", look, page, { LinkSample(look.lang, unlink = false) { calendars.link(workName, work, device = here, ago = 3 * LinkSample.DAY) } }, windows = true) { of ->
                until("silent") { has(this, R.string.nat_phonecal_take) }
                click(s(R.string.nat_phonecal_take))
                until("what to do") { has(this, R.string.nat_phonecal_page_text, of.workName, s(R.string.nat_phonecal_via_app, of.here)) }
            }
        }
    }

    @Test fun `the card on the Calendar`() {
        for (look in looks + Look("nl", width = 900)) shot("links-calendar", look, Screen.Destination("calendar"), {
            LinkSample(look.lang) { calendars.link(workName, work, device = here, ago = 3 * LinkSample.DAY) }
        }) { until("the card") { has(this, R.string.nat_phonecal_notice_title) } }
    }
}
