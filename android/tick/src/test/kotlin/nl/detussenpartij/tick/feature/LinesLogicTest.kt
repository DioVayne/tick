package nl.detussenpartij.tick.feature

import android.content.Context
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.conditions.Combo
import nl.detussenpartij.tick.core.conditions.CondView
import nl.detussenpartij.tick.core.conditions.Held
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.drive.DriveFix
import nl.detussenpartij.tick.core.drive.DriveRules
import nl.detussenpartij.tick.core.places.Spot
import nl.detussenpartij.tick.core.places.TaskPlace
import nl.detussenpartij.tick.core.taskedit.AfterCreate
import nl.detussenpartij.tick.core.taskedit.Later
import nl.detussenpartij.tick.feature.condall.CondText
import nl.detussenpartij.tick.feature.drive.DriveState
import nl.detussenpartij.tick.feature.hatrigger.HaTriggerFeature
import nl.detussenpartij.tick.feature.places.PlaceTexts
import nl.detussenpartij.tick.screenshots.LinesTick
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The words and the state behind the lines of milestone 5C, without a screen: the sentences of a place and of
 * "combining conditions" in English and Dutch (the texts are those of the web app, public/i18n.js; the variables
 * land where public/places.js and public/condall.js put them), what a new task does with its triggers
 * (`afterCreate` in public/composer.js), and the state of driving mode (`S` in public/driveview.js).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LinesLogicTest {
    private fun context(lang: String): Context {
        RuntimeEnvironment.setQualifiers("+$lang")
        return RuntimeEnvironment.getApplication()
    }

    private val station = Spot("Station", 52.1, 5.1, 500)
    private fun at(vararg spots: Spot, exit: Boolean = false) = TaskPlace(spots.toList(), exit)

    @Before fun clean() = forgetDrive()

    @After fun tidy() {
        forgetDrive()
        DriveState.clock = System::currentTimeMillis
    }

    private fun forgetDrive() {
        DriveState.reset()
        RuntimeEnvironment.getApplication().getSharedPreferences("tick-drive", 0).edit().clear().commit()
    }

    // ---------- a place ----------

    @Test fun `the words around a place, in English and Dutch`() {
        val en = PlaceTexts(context("en"))
        assertEquals("500\u00A0m", en.radius(500))
        assertEquals("1.3\u00A0km", en.radius(1250))
        assertEquals("Station", en.short(at(station)))
        assertEquals("Station +2", en.short(at(station, station.copy(name = "Work"), station.copy(name = "Home"))))
        assertEquals("3 places", en.count(3))
        val nl = PlaceTexts(context("nl"))
        assertEquals("1,3\u00A0km", nl.radius(1250))
        assertEquals("2,0\u00A0km", nl.radius(2000))
        assertEquals("3 plekken", nl.count(3))
    }

    // ---------- combining conditions ----------

    @Test fun `every sentence of what Tick will do, in English`() {
        val text = CondText(context("en"))
        val arrive = at(station)
        val leave = at(station, exit = true)
        val t = "18:00"
        val ha = "Sam comes home"
        assertEquals("You get one notification: when you arrive at Station after 18:00.", text.summary(Combo.PLACE, true, t, arrive, null))
        assertEquals("You get one notification: when you leave Station after 18:00.", text.summary(Combo.PLACE, true, t, leave, null))
        assertEquals("You get a notification at 18:00, and another when you arrive at Station.", text.summary(Combo.PLACE, false, t, arrive, null))
        assertEquals("You get a notification at 18:00, and another when you leave Station.", text.summary(Combo.PLACE, false, t, leave, null))
        assertEquals("You get one notification: when ‘Sam comes home’ happens, but not before 18:00.", text.summary(Combo.HA, true, t, null, ha))
        assertEquals("You get a notification at 18:00, and another when ‘Sam comes home’ happens.", text.summary(Combo.HA, false, t, null, ha))
        assertEquals("You get one notification: when you’re at Station after 18:00 and ‘Sam comes home’ has already happened.", text.summary(Combo.BOTH, true, t, arrive, ha))
        assertEquals("You get one notification: when you leave Station after 18:00 and after ‘Sam comes home’ has happened.", text.summary(Combo.BOTH, true, t, leave, ha))
        assertEquals("You get one notification: when you’re at Station and ‘Sam comes home’ has already happened.", text.summary(Combo.BOTH, true, null, arrive, ha))
        assertEquals("You get one notification: when you leave Station after ‘Sam comes home’ has happened.", text.summary(Combo.BOTH, true, null, leave, ha))
        assertEquals("You get a notification at 18:00, one when you arrive at Station, and one when ‘Sam comes home’ happens.", text.summary(Combo.BOTH, false, t, arrive, ha))
        assertEquals("You get a notification at 18:00, one when you leave Station, and one when ‘Sam comes home’ happens.", text.summary(Combo.BOTH, false, t, leave, ha))
        assertEquals("You get a notification when you arrive at Station, and another when ‘Sam comes home’ happens.", text.summary(Combo.BOTH, false, null, arrive, ha))
        assertEquals("You get a notification when you leave Station, and another when ‘Sam comes home’ happens.", text.summary(Combo.BOTH, false, null, leave, ha))
        // More places for one task.
        assertEquals("Station or one of the 2 other places", text.place(at(station, station, station)))
    }

    @Test fun `in Dutch the time, the place and the trigger stand where the Dutch sentence wants them`() {
        val text = CondText(context("nl"))
        assertEquals("Je krijgt één melding: als je na 18:00 vertrekt bij Station.", text.summary(Combo.PLACE, true, "18:00", at(station, exit = true), null))
        assertEquals("Je krijgt een melding om 18:00, en nog een als ‘Sam komt thuis’ gebeurt.", text.summary(Combo.HA, false, "18:00", null, "Sam komt thuis"))
        assertEquals("Je krijgt één melding: als je na 18:00 bij Station bent en ‘Sam komt thuis’ al gebeurd is.", text.summary(Combo.BOTH, true, "18:00", at(station), "Sam komt thuis"))
        assertEquals("Station of een van de 2 andere plekken", text.place(at(station, station, station)))
    }

    @Test fun `a trigger that already counts says what is waited for`() {
        val en = CondText(context("en"))
        val held = Held("Sam comes home", null, null, now = false)
        assertEquals("‘Sam comes home’ already happened (Tue 17:42); the notification comes at the time.", en.held(CondView(Combo.HA, all = true, blocked = false, held = held), "Tue 17:42"))
        assertEquals(
            "That is true now (since Tue 17:42); your phone waits for the place, as long as it stays true.",
            en.held(CondView(Combo.BOTH, all = true, blocked = false, held = held.copy(now = true)), "Tue 17:42"),
        )
        assertNull(en.held(CondView(Combo.HA, all = true, blocked = false, held = null), "x"))
        assertEquals("‘Sam komt thuis’ ging al af (di 17:42); de melding komt op de tijd.", CondText(context("nl")).held(CondView(Combo.HA, true, false, held.copy(name = "Sam komt thuis")), "di 17:42"))
    }

    // ---------- a Home Assistant trigger ----------

    @Test fun `a new task links the triggers it was given, once the server has it`() = runBlocking {
        val lines = LinesTick("en")
        val context = context("en")
        assertEquals(listOf("t1", "t3"), HaTriggerFeature.ids(JsonArray(listOf(JsonPrimitive("t1"), JsonPrimitive(3), JsonPrimitive("t3")))))
        assertEquals(emptyList<String>(), HaTriggerFeature.ids(JsonNull))

        // A trigger that is gone meanwhile is left out, and it says so.
        val id = lines.tick.repo.addTask("Sweep the path")!!
        fun choice(vararg ids: String) = Later(id, JsonArray(ids.map(::JsonPrimitive)))
        assertEquals(AfterCreate.Sent.DONE, HaTriggerFeature.send(context, lines.tick.repo, choice("gone")))
        assertTrue(lines.server.asked.none { it.startsWith("PUT") })
        assertEquals(AfterCreate.Sent.DONE, HaTriggerFeature.send(context, lines.tick.repo, choice("t2", "gone")))
        assertEquals("""PUT /api/hatrigger/tasks/$id {"ids":["t2"]}""", lines.server.asked.last { it.startsWith("PUT") })
        // What the task has by now stays.
        val before = lines.server.asked.size
        assertEquals(AfterCreate.Sent.DONE, HaTriggerFeature.send(context, lines.tick.repo, choice("t1")))
        assertEquals(before, lines.server.asked.size)
    }

    @Test fun `why a choice was not saved`() {
        val context = context("en")
        assertNull(HaTriggerFeature.failure(context, Online.Ok(1)))
        assertEquals(context.getString(R.string.map_online_only), HaTriggerFeature.failure(context, Online.Offline))
        assertEquals("not found", HaTriggerFeature.failure(context, Online.Refused("err.not_found", "niet gevonden")))
        assertEquals("Not today", HaTriggerFeature.failure(context, Online.Refused("err.x", "Not today")))
        assertEquals(context.getString(R.string.map_something_wrong), HaTriggerFeature.failure(context, Online.Refused("err.x", "")))
    }

    // ---------- driving mode ----------

    private fun fix(at: Long, speed: Double = 14.0, accuracy: Double = 12.0) = DriveFix(52.09, 5.12, accuracy, speed, at)

    @Test fun `a drive begins, Not now puts it away until the drive is over, and the next drive shows again`() {
        val app = context("en")
        var now = 1_000_000L
        DriveState.clock = { now }
        DriveState.fix(app, fix(now))
        assertFalse(DriveState.active.value)
        now += DriveRules.ENTER_MS
        DriveState.fix(app, fix(now))
        assertTrue(DriveState.active.value)
        assertEquals(52.09, DriveState.position.value!!.lat, 0.0)

        DriveState.notNow(app)
        assertFalse(DriveState.active.value)
        now += 60_000
        DriveState.fix(app, fix(now))
        assertFalse("still the same drive", DriveState.active.value)

        // The app was stopped and started during the drive: "Not now" still holds.
        DriveState.reset()
        now += 10_000
        DriveState.fix(app, fix(now))
        now += DriveRules.ENTER_MS
        DriveState.fix(app, fix(now))
        assertFalse("not again during this drive", DriveState.active.value)

        // Three minutes without moving: the drive is over. The next one shows again.
        now += DriveRules.EXIT_MS
        DriveState.tick(app)
        now += 600_000
        DriveState.fix(app, fix(now))
        now += DriveRules.ENTER_MS
        DriveState.fix(app, fix(now))
        assertTrue(DriveState.active.value)
        now += DriveRules.EXIT_MS
        DriveState.tick(app)
        assertFalse(DriveState.active.value)
    }

    @Test fun `an imprecise location is no position and no drive`() {
        val app = context("en")
        DriveState.clock = { 0L }
        DriveState.fix(app, fix(0, accuracy = 500.0))
        DriveState.fix(app, fix(DriveRules.ENTER_MS, accuracy = 500.0))
        assertNull(DriveState.position.value)
        assertFalse(DriveState.active.value)
    }
}
