package nl.detussenpartij.tick.screenshots

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.drive.DriveFix
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.places.PlaceRules
import nl.detussenpartij.tick.core.places.Spot
import nl.detussenpartij.tick.core.places.TaskPlace
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.drive.DriveState
import nl.detussenpartij.tick.feature.places.PlaceTexts
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The lines a feature adds to a task (a place, a Home Assistant trigger, "and"/"or" between the conditions), their
 * choosers, the marks on a row and driving mode, in the app: light and dark, English and Dutch, one of each with
 * large text. Each picture is made by tapping the app as a person would, against the made-up Tick of [LinesTick].
 * Run with `./gradlew :tick:testDebugUnitTest -Pscreenshots`; see ScreenshotTest.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class TaskLinesScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))

    /** A text of the app in the language of the screen. */
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)
    private fun radius(metres: Int) = PlaceTexts(RuntimeEnvironment.getApplication()).radius(metres)

    private fun tasks() = Screen.Destination(Dest.TASKS, TaskView.All.arg)

    @Before fun clean() = forgetDrive()

    @After fun tidy() {
        forgetDrive()
        DriveState.clock = System::currentTimeMillis
    }

    private fun forgetDrive() {
        DriveState.reset()
        RuntimeEnvironment.getApplication().getSharedPreferences("tick-drive", 0).edit().clear().commit()
    }

    /**
     * A picture of the app with [screens] open, after [act].
     *
     * @param server sets the server up before the app first asks it anything.
     * @param prepare changes the Tick before the app starts.
     */
    private fun shot(
        name: String,
        lang: String,
        night: Boolean,
        vararg screens: Screen,
        fontScale: Float = 1f,
        server: (LinesServer) -> Unit = {},
        prepare: (LinesTick) -> Unit = {},
        act: AppStage.(LinesTick) -> Unit = {},
    ) {
        dir.mkdirs()
        val lines = LinesTick(lang, server).also(prepare)
        val stack = BackStack(screens.toList())
        appStage(lines.tick, lang, night, fontScale, content = { Shell(lines.tick.features, stack) }) {
            act(lines)
            val font = if (fontScale == 1f) "" else "-font${(fontScale * 100).toInt()}"
            capture(File(dir, "$name-$lang-${if (night) "dark" else "light"}$font.png"))
        }
    }

    private fun composer(name: String, lang: String, night: Boolean, fontScale: Float = 1f, act: AppStage.(LinesTick) -> Unit = {}) =
        shot(name, lang, night, tasks(), Screen.Destination(Dest.ADD, TaskView.All.arg), fontScale = fontScale, act = act)

    private fun detail(name: String, lang: String, night: Boolean, id: String, fontScale: Float = 1f, prepare: (LinesTick) -> Unit = {}, act: AppStage.(LinesTick) -> Unit = {}) =
        shot(name, lang, night, tasks(), Screen.Destination(Dest.TASK, id), fontScale = fontScale, prepare = prepare, act = act)

    // ---------- what the made-up Tick is given ----------

    private fun nl(lang: String) = lang == "nl"

    /** Gives a task its places, as if it was set in the web app. */
    private fun LinesTick.place(id: String, vararg spots: Spot, exit: Boolean = false, notified: Boolean = false) = runBlocking {
        tick.repo.editTask(
            id,
            buildJsonObject {
                put("location", PlaceRules.toJson(TaskPlace(spots.toList(), exit)))
                if (notified) put("location_notified", true)
            },
        )
    }

    private fun station(lang: String) = Spot(if (nl(lang)) "Station Lindendorp" else "Lindenfield station", 52.0891, 5.1101, 500)
    private fun garden(lang: String) = Spot(if (nl(lang)) "Tuincentrum" else "Garden centre", 52.0712, 5.0903, 350)
    private fun work(lang: String) = Spot(if (nl(lang)) "Werk" else "Work", 52.0801, 5.1105, 500)

    /** "Water the plants": today at 18:00, at the garden centre, and when Sam comes home. */
    private fun allThree(lang: String): (LinesTick) -> Unit = { lines ->
        lines.place("plants", garden(lang))
        lines.server.link("plants", "t1")
        lines.refresh()
    }

    /** "Call Sanne": its time has passed, and it waits until you are at work. */
    private fun waiting(lang: String): (LinesTick) -> Unit = { lines ->
        lines.place("call", work(lang))
        lines.server.all += "call"
        lines.server.waiting += "call"
        lines.refresh()
    }

    // ---------- the lines in the composer ----------

    @Test fun `the lines in the composer, empty and filled`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) {
            val title = if (nl(lang)) "Sleutels meenemen" else "Bring the keys"
            composer("lines-composer-empty", lang, night) { type(s(R.string.ui_new_task), title) }
            composer("lines-composer-filled", lang, night) {
                type(s(R.string.ui_new_task), title)
                click(s(R.string.add_place))
                click(if (nl(lang)) "Thuis" else "Home")
                click(s(R.string.map_on_leave))
                click(s(R.string.map_use_place))
                click(s(R.string.hatrigger_add))
                click(if (nl(lang)) "Voordeur gaat open" else "Front door opens")
                click(s(R.string.hatrigger_done))
            }
        }
        composer("lines-composer-filled", "nl", night = false, fontScale = 1.5f) {
            type(s(R.string.ui_new_task), "Sleutels meenemen")
            click(s(R.string.add_place))
            click("Thuis")
            click(s(R.string.map_use_place))
            click(s(R.string.hatrigger_add))
            click("Voordeur gaat open")
            click(s(R.string.hatrigger_done))
        }
    }

    // ---------- the lines in the detail panel ----------

    @Test fun `the lines in the detail panel, empty and filled`() {
        detail("lines-detail-empty", "nl", night = false, id = "passport")
        detail("lines-detail-empty", "en", night = true, id = "passport")
        for ((lang, night) in listOf("en" to false, "nl" to true)) detail("lines-detail-filled", lang, night, id = "plants", prepare = allThree(lang))
        detail("lines-detail-filled", "en", night = false, id = "plants", fontScale = 1.5f, prepare = allThree("en"))
        // A task at three places, and one whose place and trigger have notified already.
        detail("lines-detail-places", "en", night = false, id = "passport", prepare = { it.place("passport", station("en"), work("en"), garden("en"), exit = true) })
        for ((lang, night) in listOf("nl" to false, "en" to true)) {
            detail("lines-detail-notified", lang, night, id = "parcel", prepare = { lines ->
                lines.place("parcel", station(lang), notified = true)
                lines.server.link("parcel", "t1", fired = "2030-01-08T17:42:00.000Z", by = "t1")
                lines.refresh()
            })
        }
    }

    @Test fun `conditions tied together, waiting, and the choice between or and and`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) {
            detail("condall-waiting", lang, night, id = "call", prepare = waiting(lang))
            detail("condall-choice", lang, night, id = "plants", prepare = allThree(lang)) { click(s(R.string.condall_conn_label, s(R.string.condall_or))) }
        }
        detail("condall-waiting", "nl", night = false, id = "call", fontScale = 1.5f, prepare = waiting("nl"))
    }

    // ---------- the place chooser ----------

    @Test fun `the place chooser with saved places, and with more places for one task`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) {
            detail("place-chooser", lang, night, id = "passport") {
                click(s(R.string.add_place))
                click(if (nl(lang)) "Thuis" else "Home")
                click(s(R.string.map_on_leave))
            }
        }
        detail("place-chooser", "en", night = false, id = "passport", fontScale = 1.5f) {
            click(s(R.string.add_place))
            click("Home")
        }
        detail("place-chooser-empty", "nl", night = false, id = "passport") { click(s(R.string.add_place)) }
        detail("place-chooser-more", "en", night = false, id = "passport", prepare = { it.place("passport", station("en"), work("en"), garden("en")) }) {
            click(s(R.string.add_arrive) + " Lindenfield station, Work, Garden centre " + PlaceTexts(RuntimeEnvironment.getApplication()).count(3))
            click(s(R.string.map_save_favorite))
        }
    }

    /** With a drawn field in the place of the map page, that comes from the Tick in the app. */
    @Test fun `the map with everything around it, and the list of places in Settings`() {
        for ((lang, night) in listOf("nl" to false, "en" to true)) FakeMap().run {
            use {
                detail("place-map", lang, night, id = "passport") {
                    click(s(R.string.add_place))
                    click(if (nl(lang)) "Thuis" else "Home")
                }
                shot("settings-places", lang, night, tasks(), Screen.Destination(Dest.SETTINGS, "placelist")) {
                    // Without the colour that points out where Settings opened: it lies over the lines between the places.
                    rest(2_500)
                }
            }
        }
    }

    @Test fun `searching an address - results, nothing found, no connection`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) {
            detail("place-search", lang, night, id = "passport") {
                click(s(R.string.add_place))
                type(s(R.string.map_search_label), if (nl(lang)) "molenweg" else "mill lane")
                click(s(R.string.map_search_button))
            }
        }
        detail("place-search-none", "nl", night = false, id = "passport") {
            click(s(R.string.add_place))
            type(s(R.string.map_search_label), "Korenbloemstraat 999")
            click(s(R.string.map_search_button))
        }
        detail("place-search-offline", "en", night = true, id = "passport") { lines ->
            click(s(R.string.add_place))
            lines.tick.server.offline = true
            type(s(R.string.map_search_label), "mill lane")
            click(s(R.string.map_search_button))
        }
    }

    // ---------- the trigger chooser ----------

    @Test fun `the trigger chooser`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) {
            detail("trigger-chooser", lang, night, id = "passport") {
                click(s(R.string.hatrigger_add))
                click(if (nl(lang)) "Sam komt thuis" else "Sam comes home")
            }
        }
    }

    // ---------- the marks on a row ----------

    @Test fun `rows with every mark - a place, more places, a trigger, files, waiting`() {
        for ((lang, night) in listOf("en" to false, "nl" to true, "nl" to false)) {
            // "Renew the passport" has every mark at once: a time, three places, a trigger and two files.
            shot("rows-marks", lang, night, tasks(), fontScale = if (lang == "nl" && !night) 1.5f else 1f, server = { it.files["passport"] = 2 }, prepare = { lines ->
                // Three places; a trigger; a time that has passed and waits for the place; one that waits for its trigger.
                lines.place("passport", station(lang), work(lang), garden(lang))
                lines.server.link("passport", "t3")
                lines.server.link("plants", "t1")
                lines.place("call", work(lang))
                lines.server.all += listOf("call", "vitamins")
                lines.server.waiting += listOf("call", "vitamins")
                lines.server.link("vitamins", "t2")
                lines.refresh()
            })
        }
    }

    // ---------- driving mode ----------

    /** The app notices a drive past the post office: fast for over half a minute. */
    private fun driving() {
        val app = RuntimeEnvironment.getApplication()
        DriveState.clock = { NOW }
        DriveState.fix(app, DriveFix(52.0907, 5.1214, 12.0, 14.0, NOW - 31_000))
        DriveState.fix(app, DriveFix(52.0931, 5.1214, 12.0, 14.0, NOW))
    }

    @Test fun `driving mode`() {
        for ((lang, night, font) in listOf(Triple("en", false, 1f), Triple("nl", true, 1f), Triple("nl", false, 1.5f))) {
            forgetDrive()
            shot("drive", lang, night, tasks(), fontScale = font) {
                driving()
                settle()
            }
        }
        // Nothing for today and nothing nearby.
        forgetDrive()
        shot("drive-empty", "en", night = false, tasks(), prepare = { lines ->
            runBlocking { for (id in listOf("meeting", "bill", "call", "vitamins", "plants", "parcel")) lines.tick.repo.deleteTask(id) }
        }) {
            driving()
            settle()
        }
    }
}
