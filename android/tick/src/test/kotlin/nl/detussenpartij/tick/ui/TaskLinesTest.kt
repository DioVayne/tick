package nl.detussenpartij.tick.ui

import android.Manifest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.drive.DriveFix
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.places.PlaceRules
import nl.detussenpartij.tick.core.places.Spot
import nl.detussenpartij.tick.core.places.TaskPlace
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.drive.DriveFeature
import nl.detussenpartij.tick.feature.drive.DriveState
import nl.detussenpartij.tick.feature.places.PlaceTexts
import nl.detussenpartij.tick.feature.places.SEARCH_DELAY_MS
import nl.detussenpartij.tick.screenshots.LinesTick
import nl.detussenpartij.tick.screenshots.NOW
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast

/**
 * The lines a feature adds to a task (a place, a Home Assistant trigger, "and" between them) and driving mode, in
 * the app, tapped by what their elements say (as a screen reader finds them), in English and Dutch. The Tick behind
 * it is the made-up one of [LinesTick], with a connection: what is checked is what the phone shows and keeps, and
 * what it asked the server.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TaskLinesTest {
    private fun SampleTick.open(): List<Task> = runBlocking { repo.openTasks.first() }
    private fun SampleTick.stored(id: String): Task? = runBlocking { repo.task(id) }

    /** A text of the app in the language of the screen. */
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun stack(vararg over: Screen) = BackStack(listOf<Screen>(Screen.Destination(Dest.TASKS, TaskView.All.arg)) + over)

    private fun app(tick: SampleTick, lang: String, stack: BackStack = stack(), act: AppStage.() -> Unit) =
        appStage(tick, lang, content = { Shell(tick.features, stack) }, act = act)

    @Before fun clean() {
        fresh()
        ShadowDialog.reset()
    }

    /** No drive going on, and no "Not now" remembered from one. */
    private fun fresh() {
        DriveState.reset()
        RuntimeEnvironment.getApplication().getSharedPreferences("tick-drive", 0).edit().clear().commit()
    }

    @After fun tidy() {
        DriveState.reset()
        DriveState.clock = System::currentTimeMillis
    }

    // ---------- a place ----------

    @Test fun `a task gets a saved place, on leaving, at 200 m`() {
        for (lang in listOf("en", "nl")) {
            val lines = LinesTick(lang)
            val tick = lines.tick
            val home = if (lang == "nl") "Thuis" else "Home"
            ShadowDialog.reset()
            shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            app(tick, lang, stack(Screen.Destination(Dest.TASK, "passport"))) {
                click(s(R.string.add_place))
                assertTrue(all().toString(), has(s(R.string.map_choose_place)) && has(s(R.string.map_favorites)))
                // Nothing chosen yet: nothing to use.
                assertFalse(canClick(s(R.string.map_use_place)))
                click(home)
                click(s(R.string.map_on_leave))
                // The favourite brought its own radius (300 m).
                slide(s(R.string.map_radius), 200f)
                click(s(R.string.map_use_place))

                val place = PlaceRules.of(tick.stored("passport")!!)!!
                assertEquals(Spot(home, 52.0912, 5.1224, 200), place.first)
                assertTrue(place.exit)
                val radius = PlaceTexts(RuntimeEnvironment.getApplication()).radius(200)
                assertTrue(all().toString(), has(s(R.string.add_leave) + " " + home + " " + radius))
                // The server has it, as the web app sends it.
                assertTrue(lines.server.asked.toString(), lines.server.asked.any { it.startsWith("PATCH /api/tasks/passport") && "\"trigger\":\"exit\"" in it && "\"radius\":200" in it })
                // The phone may not notify at a place yet: the app explains and asks, at this moment.
                assertNotNull("the explanation before the phone's question", ShadowDialog.getLatestDialog())

                click(s(R.string.detail_remove_location))
                assertNull(tick.stored("passport")!!.location)
                assertTrue(has(s(R.string.add_place)))
            }
        }
    }

    @Test fun `an address is searched and picked for a new task`() {
        for (lang in listOf("en", "nl")) {
            val tick = LinesTick(lang).tick
            val short = if (lang == "nl") "Molenweg 38" else "Mill Lane 38"
            app(tick, lang) {
                click(s(R.string.ui_new_task))
                type(s(R.string.ui_new_task), "Bring the keys")
                click(s(R.string.add_place))
                type(s(R.string.map_search_label), if (lang == "nl") "molenweg 38" else "mill lane 38")
                rest(SEARCH_DELAY_MS + 300)
                assertTrue(all().toString(), has(short))
                click(short)
                // The field is empty again and the place is in hand, at the usual radius for arriving.
                assertEquals("", text(s(R.string.map_search_label)))
                click(s(R.string.map_use_place))
                assertTrue(all().toString(), has(s(R.string.add_arrive) + " " + short))
                click(s(R.string.ui_add))
                val place = PlaceRules.of(tick.open().single { it.title == "Bring the keys" })!!
                assertEquals(Spot(short, 52.0934, 5.2311, 500), place.first)
                assertFalse(place.exit)
            }
        }
    }

    @Test fun `a search that finds nothing, a server that is busy and no connection say so calmly`() {
        val lines = LinesTick("en")
        app(lines.tick, "en", stack(Screen.Destination(Dest.TASK, "passport"))) {
            click(s(R.string.add_place))
            type(s(R.string.map_search_label), "qqq")
            rest(SEARCH_DELAY_MS + 300)
            assertTrue(all().toString(), has(s(R.string.nat_quick_place_nothing_found, "qqq")))
            lines.server.geocodeBusy = true
            type(s(R.string.map_search_label), "mill")
            rest(SEARCH_DELAY_MS + 300)
            assertTrue(all().toString(), has("The address search is busy. Try again in a moment."))
            lines.tick.server.offline = true
            type(s(R.string.map_search_label), "mill lane")
            rest(SEARCH_DELAY_MS + 300)
            assertTrue(all().toString(), has(s(R.string.map_search_offline)))
            // The favourites the phone has are still there to choose.
            click("Work")
            click(s(R.string.map_use_place))
            assertEquals("Work", lines.tick.stored("passport")!!.location?.name)
        }
    }

    @Test fun `a second place for the same task, and a favourite that is saved and renamed`() {
        val lines = LinesTick("en")
        app(lines.tick, "en", stack(Screen.Destination(Dest.TASK, "parcel"))) {
            click(s(R.string.add_arrive) + " Post office " + PlaceTexts(RuntimeEnvironment.getApplication()).radius(150))
            // The task's own place is in hand; it can become a favourite.
            click(s(R.string.map_save_favorite))
            type(s(R.string.map_favorite_name), "Home")
            click(s(R.string.map_save))
            assertTrue(all().toString(), has(s(R.string.map_favorite_exists)))
            type(s(R.string.map_favorite_name), "Parcel point")
            click(s(R.string.map_save))
            assertTrue(lines.server.favourites.values.any { it["name"].toString() == "\"Parcel point\"" })
            assertTrue(has("Parcel point"))

            click(s(R.string.map_add_place))
            click("Work")
            assertTrue(all().toString(), has(s(R.string.map_also_at)) && has(s(R.string.map_use_places)))
            click(s(R.string.map_use_places))
            val place = PlaceRules.of(lines.tick.stored("parcel")!!)!!
            assertEquals(listOf("Work", "Parcel point"), place.spots.map { it.name })
            assertTrue(all().toString(), has(s(R.string.add_arrive) + " Work, Parcel point " + PlaceTexts(RuntimeEnvironment.getApplication()).count(2)))

            // Renaming and deleting a favourite.
            click(s(R.string.add_arrive) + " Work, Parcel point " + PlaceTexts(RuntimeEnvironment.getApplication()).count(2))
            click(s(R.string.map_edit_favorite_label, "Sports hall"))
            type(s(R.string.map_favorite_name), "Gym")
            click(s(R.string.map_save), last = true)
            assertTrue(all().toString(), has("Gym") && !has("Sports hall"))
            click(s(R.string.map_edit_favorite_label, "Gym"))
            // The dialog's own Delete (the panel under it has one too), then the question.
            click(s(R.string.map_delete), last = true)
            click(s(R.string.map_delete), last = true)
            assertFalse(all().toString(), has("Gym"))
            assertFalse(lines.server.favourites.containsKey("p3"))
        }
    }

    // ---------- a Home Assistant trigger ----------

    @Test fun `a task gets a Home Assistant trigger, and loses it again`() {
        for (lang in listOf("en", "nl")) {
            val lines = LinesTick(lang)
            val tick = lines.tick
            val comesHome = if (lang == "nl") "Sam komt thuis" else "Sam comes home"
            val door = if (lang == "nl") "Voordeur gaat open" else "Front door opens"
            app(tick, lang, stack(Screen.Destination(Dest.TASK, "passport"))) {
                click(s(R.string.hatrigger_add))
                // Yours with when each last went off, the shared one with whose it is.
                assertTrue(all().toString(), has(s(R.string.hatrigger_menu_hint)) && has(s(R.string.hatrigger_never)) && has(s(R.string.hatrigger_from, "Alex")))
                click(comesHome)
                click(door)
                // Every tap is saved at once, as in the web app.
                assertEquals("""PUT /api/hatrigger/tasks/passport {"ids":["t1","t3"]}""", lines.server.asked.last())
                click(s(R.string.hatrigger_done))
                assertTrue(all().toString(), has(s(R.string.hatrigger_lead) + " " + comesHome + " " + s(R.string.hatrigger_or).trim() + " " + door))
                assertTrue(tick.stored("passport")!!.raw.contains("\"ha_wait\":true"))

                click(s(R.string.detail_clear) + ": " + s(R.string.hatrigger_menu))
                assertEquals("""PUT /api/hatrigger/tasks/passport {"ids":[]}""", lines.server.asked.last())
                assertTrue(all().toString(), has(s(R.string.hatrigger_add)))
            }
        }
    }

    @Test fun `two triggers tapped before the server answered are both chosen`() {
        val lines = LinesTick("en")
        app(lines.tick, "en", stack(Screen.Destination(Dest.TASK, "passport"))) {
            fun asked() = lines.server.asked.filter { it.startsWith("PUT /api/hatrigger/") }
            click(s(R.string.hatrigger_add))
            val gate = lines.tick.slow { it.method == "PUT" && "/api/hatrigger/" in it.url }
            click("Sam comes home")
            gate.arrived()
            click("Front door opens")
            gate.release()
            until("the second request") { gate.another() }
            assertEquals("""PUT /api/hatrigger/tasks/passport {"ids":["t1","t3"]}""", asked().last())
            gate.release()
            rest(100)
            click(s(R.string.hatrigger_done))
            val both = s(R.string.hatrigger_lead) + " Sam comes home " + s(R.string.hatrigger_or).trim() + " Front door opens"
            assertTrue(all().toString(), has(both))
            rest(1100)
            assertTrue("and it stays so: ${all()}", has(both))
        }
    }

    @Test fun `a trigger that could not be taken away is said, also when the task is closed`() {
        val lines = LinesTick("en")
        app(lines.tick, "en", stack(Screen.Destination(Dest.TASK, "passport"))) {
            click(s(R.string.hatrigger_add))
            click("Sam comes home")
            click(s(R.string.hatrigger_done))
            ShadowToast.reset()
            lines.tick.server.offline = true
            val gate = lines.tick.slow { it.method == "PUT" }
            click(s(R.string.detail_clear) + ": " + s(R.string.hatrigger_menu))
            gate.arrived()
            back()
            gate.release()
            until("the message") { ShadowToast.getTextOfLatestToast() != null }
            assertEquals(s(R.string.map_online_only), ShadowToast.getTextOfLatestToast())
            click("Renew the passport")
            assertTrue("still chosen: ${all()}", has(s(R.string.hatrigger_lead) + " Sam comes home"))
        }
    }

    @Test fun `a new task takes its trigger along once the server has the task`() {
        val lines = LinesTick("en")
        app(lines.tick, "en") {
            click(s(R.string.ui_new_task))
            type(s(R.string.ui_new_task), "Hang out the washing")
            click(s(R.string.hatrigger_add))
            click("Washing machine done")
            click(s(R.string.hatrigger_done))
            assertTrue(all().toString(), has(s(R.string.hatrigger_lead) + " Washing machine done"))
            click(s(R.string.ui_add))
            val made = lines.tick.open().single { it.title == "Hang out the washing" }
            assertEquals("""PUT /api/hatrigger/tasks/${made.id} {"ids":["t2"]}""", lines.server.asked.last())
            // The choice was not sent with the task itself.
            assertTrue(lines.server.asked.none { it.startsWith("POST /api/tasks") && "hatrigger" in it })
        }
    }

    @Test fun `a Tick without triggers has no trigger line`() {
        val lines = LinesTick("en") { it.triggers = false }
        app(lines.tick, "en", stack(Screen.Destination(Dest.TASK, "passport"))) {
            assertTrue(has(s(R.string.add_place)))
            assertFalse(all().toString(), has(s(R.string.hatrigger_add)))
        }
    }

    // ---------- time, place and trigger together ----------

    @Test fun `a time and a place are tied with or, and can be tied with and`() {
        for (lang in listOf("en", "nl")) {
            val lines = LinesTick(lang)
            val tick = lines.tick
            app(tick, lang, stack(Screen.Destination(Dest.TASK, "passport"))) {
                // One condition: no word, no sentence.
                assertFalse(has(s(R.string.condall_conn_label, s(R.string.condall_or))))
                click(s(R.string.add_place))
                click(if (lang == "nl") "Werk" else "Work")
                click(s(R.string.map_use_place))
                assertTrue(all().toString(), has(s(R.string.condall_conn_label, s(R.string.condall_or))))
                click(s(R.string.condall_conn_label, s(R.string.condall_or)))
                assertTrue(all().toString(), has(s(R.string.condall_dialog_title)) && all().any { it.endsWith(s(R.string.condall_from_note)) })
                click(s(R.string.condall_all_title))
                click(s(R.string.condall_done))
                assertEquals("""PUT /api/condall/tasks/passport {"all":true}""", lines.server.asked.last())
                // "and" above the place, and the time now reads "From".
                assertTrue(all().toString(), has(s(R.string.condall_conn_label, s(R.string.condall_and))))
                assertTrue(all().toString(), all().any { it.startsWith(s(R.string.condall_from) + " ") })
            }
        }
    }

    @Test fun `a task whose time has passed but that still waits says from, waiting for its place or for its trigger`() {
        for (lang in listOf("en", "nl")) {
            val work = if (lang == "nl") "Werk" else "Work"
            val lines = LinesTick(lang)
            val tick = lines.tick
            // "Call Sanne" (09:30, past) waits for Work; "Take the vitamins" (08:00, past) for its trigger (condwait.js).
            runBlocking {
                tick.repo.editTask("call", buildJsonObject { put("location", PlaceRules.toJson(TaskPlace(listOf(Spot(work, 52.0801, 5.1105, 500)), exit = false))) })
            }
            lines.server.all += listOf("call", "vitamins")
            lines.server.waiting += listOf("call", "vitamins")
            lines.server.link("vitamins", "t2")
            lines.refresh()
            app(tick, lang) {
                val from = s(R.string.condall_wait_from, "").trim()
                // Both rows read "from <time>" instead of a late time, each with what it waits for (public/render.js).
                assertTrue(all().toString(), all().any { it.startsWith("$from ") && it.endsWith("09:30") })
                assertTrue(all().toString(), all().any { it.startsWith("$from ") && it.endsWith("08:00") })
                assertTrue(all().toString(), has(s(R.string.condall_wait_place, work)))
                assertTrue(all().toString(), has(s(R.string.condall_wait_trigger)))
                // The words say it: no bolt at the end of that row as well.
                assertFalse(all().toString(), has(s(R.string.render_ha_wait)))
            }
        }
    }

    // ---------- driving mode ----------

    /** Feeds the app the locations of a drive: fast for over half a minute. */
    private fun drive(sink: (DriveFix) -> Unit, from: Long = NOW) {
        sink(DriveFix(52.0907, 5.1214, 12.0, 14.0, from))
        sink(DriveFix(52.0947, 5.1214, 12.0, 14.0, from + 31_000))
    }

    @Test fun `driving mode comes up when you drive, a big button ticks a task, and Not now puts it away`() {
        for (lang in listOf("en", "nl")) {
            fresh()
            val lines = LinesTick(lang)
            val tick = lines.tick
            shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
            var sink: ((DriveFix) -> Unit)? = null
            var closed = 0
            val before = DriveState.locations
            DriveState.locations = { _, onFix -> sink = onFix; AutoCloseable { closed++ } }
            DriveState.clock = { NOW + 31_000 }
            try {
                app(tick, lang) {
                    assertNotNull("the app listens for locations while it is shown", sink)
                    assertFalse(has(s(R.string.drive_detected)))
                    drive(sink!!)
                    settle()
                    assertTrue(all().toString(), has(s(R.string.drive_detected)) && has(s(R.string.drive_today)))
                    // The parcel's place is close by; today's and late tasks under Today; the rest is counted.
                    val parcel = if (lang == "nl") "Pakket ophalen" else "Pick up the parcel"
                    assertTrue(all().toString(), has(s(R.string.drive_near)) && has(s(R.string.drive_check, parcel)))
                    val bill = if (lang == "nl") "Energierekening betalen" else "Pay the energy bill"
                    click(s(R.string.drive_check, bill))
                    assertTrue("ticked off", tick.open().none { it.id == "bill" && !it.done })
                    assertFalse(all().toString(), has(s(R.string.drive_check, bill)))

                    click(s(R.string.drive_not_now))
                    assertFalse(all().toString(), has(s(R.string.drive_detected)))
                    assertTrue("back in the list", has(s(R.string.ui_new_task)))
                    // Still driving: it stays away for this drive.
                    sink!!(DriveFix(52.0987, 5.1214, 12.0, 14.0, NOW + 60_000))
                    settle()
                    assertFalse(has(s(R.string.drive_detected)))
                }
                assertTrue("listening stops with the screen", closed > 0)
            } finally {
                DriveState.locations = before
            }
        }
    }

    @Test fun `Never switches driving mode off on this phone, and an account without it has none`() {
        val lines = LinesTick("en")
        val tick = lines.tick
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        var sink: ((DriveFix) -> Unit)? = null
        val before = DriveState.locations
        DriveState.locations = { _, onFix -> sink = onFix; AutoCloseable { } }
        DriveState.clock = { NOW + 31_000 }
        try {
            assertTrue(tick.features.isEnabled(DriveFeature.id))
            app(tick, "en") {
                drive(sink!!)
                settle()
                click(s(R.string.drive_never))
                assertFalse(has(s(R.string.drive_detected)))
                assertFalse(tick.features.isEnabled(DriveFeature.id))
            }
        } finally {
            DriveState.locations = before
        }
        // The account's own setting (Tick in the browser) is off: the feature does not exist.
        val without = LinesTick("en") { it.driveMode = false }
        assertFalse(without.tick.features.isEnabled(DriveFeature.id))
    }

    @Test fun `without the location permission driving mode never listens, and never asks`() {
        val lines = LinesTick("en")
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        var asked = false
        val before = DriveState.locations
        DriveState.locations = { _, _ -> asked = true; AutoCloseable { } }
        try {
            app(lines.tick, "en") { assertFalse(asked) }
        } finally {
            DriveState.locations = before
        }
    }
}
