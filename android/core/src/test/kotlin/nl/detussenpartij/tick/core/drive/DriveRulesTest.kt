package nl.detussenpartij.tick.core.drive

import kotlinx.serialization.json.JsonElement
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** [DriveRules] and [DriveDetector]: public/drive.js, with the cases of test/drive.test.ts. */
class DriveRulesTest {
    private fun fix(at: Long, speed: Double?, lat: Double = 52.0, lng: Double = 5.0, accuracy: Double = 10.0) = DriveFix(lat, lng, accuracy, speed, at)

    @Test fun `driving starts after half a minute fast in a row`() {
        val d = DriveDetector()
        assertFalse(d.update(fix(0, 10.0)))
        assertFalse(d.update(fix(20_000, 10.0)))
        assertFalse(d.driving)
        assertTrue(d.update(fix(30_000, 10.0)))
        assertTrue(d.driving)
        // Already driving: nothing flips.
        assertFalse(d.update(fix(40_000, 12.0)))
    }

    @Test fun `a slow moment before it is on starts the half minute again`() {
        val d = DriveDetector()
        d.update(fix(0, 10.0))
        d.update(fix(20_000, 2.0))
        assertFalse(d.update(fix(40_000, 10.0)))
        assertFalse(d.driving)
        assertTrue(d.update(fix(70_000, 10.0)))
    }

    @Test fun `a traffic light does not end the drive, three minutes without moving does`() {
        val d = DriveDetector()
        d.update(fix(0, 10.0))
        d.update(fix(30_000, 10.0))
        assertFalse(d.update(fix(60_000, 0.0)))
        assertFalse(d.tick(30_000 + DriveRules.EXIT_MS - 1))
        assertTrue(d.driving)
        // Still above walking speed in a jam: that counts as moving.
        assertFalse(d.update(fix(200_000, 5.0)))
        assertFalse(d.tick(200_000 + DriveRules.EXIT_MS - 1))
        assertTrue(d.tick(200_000 + DriveRules.EXIT_MS))
        assertFalse(d.driving)
        assertFalse(d.tick(900_000))
    }

    @Test fun `without a speed of the phone it is worked out from the location before`() {
        val d = DriveDetector()
        // About 111 m north every 10 s: 11 m/s.
        for (i in 0..3) d.update(fix(i * 10_000L, null, lat = 52.0 + i * 0.001))
        assertFalse(d.driving)
        assertTrue(d.update(fix(40_000, null, lat = 52.004)))
    }

    @Test fun `an imprecise location does not count`() {
        val d = DriveDetector()
        for (i in 0..5) assertFalse(d.update(fix(i * 10_000L, 20.0, accuracy = 150.0)))
        assertFalse(d.update(fix(60_000, 20.0, accuracy = Double.NaN)))
        assertFalse(d.driving)
    }

    @Test fun `not now holds until the drive is over`() {
        assertTrue(DriveRules.snoozeValid(1_000, 1_000 + DriveRules.EXIT_MS - 1))
        assertFalse(DriveRules.snoozeValid(1_000, 1_000 + DriveRules.EXIT_MS))
        assertFalse(DriveRules.snoozeValid(null, 5))
    }

    @Test fun `the distance over the globe`() {
        assertEquals(111_195.0, DriveRules.distance(DrivePoint(52.0, 5.0), DrivePoint(53.0, 5.0)), 5.0)
        assertEquals(0.0, DriveRules.distance(DrivePoint(52.0, 5.0), DrivePoint(52.0, 5.0)), 0.0)
    }

    private val zone = ZoneId.of("Europe/Amsterdam")
    private val now = Instant.parse("2030-01-07T09:00:00Z")
    private fun at(iso: String) = "remind_at" to str(iso)
    private fun placeAt(lat: Double, vararg more: Pair<String, Double>): Pair<String, JsonElement> = "location" to TickJson.parseToJsonElement(
        """{"name":"P$lat","lat":$lat,"lng":5.0,"radius":500,"trigger":"enter","more":[${more.joinToString(",") { """{"name":"${it.first}","lat":${it.second},"lng":5.0,"radius":300}""" }}]}""",
    )

    @Test fun `nearby first by distance, then today and late by time, and the rest is counted`() {
        val tasks = listOf(
            task("far", placeAt(53.0)),
            task("near", placeAt(52.02)),
            task("nearer", placeAt(52.5, "Shop" to 52.005), at("2030-01-07T12:00:00.000Z")),
            task("notified", placeAt(52.0), "location_notified" to bool(true)),
            task("late", at("2030-01-05T12:00:00.000Z")),
            task("today", at("2030-01-07T22:30:00.000Z")),
            task("tomorrow", at("2030-01-07T23:30:00.000Z")), // 00:30 in Amsterdam
            task("sub", at("2030-01-07T10:00:00.000Z"), "parent_id" to str("late")),
            task("done", at("2030-01-07T10:00:00.000Z"), "done" to bool(true)),
            task("plain"),
        ).map { it.asTask() }
        val shown = DriveRules.tasks(tasks, now, zone, DrivePoint(52.0, 5.0))
        assertEquals(listOf("nearer", "near"), shown.near.map { it.id })
        // A task that is nearby is not said again under Today.
        assertEquals(listOf("late", "today"), shown.today.map { it.id })
        // far, notified, tomorrow, plain
        assertEquals(4, shown.rest)

        // Without a location nothing is nearby; the task with a time then stands under Today.
        val blind = DriveRules.tasks(tasks, now, zone, null)
        assertEquals(emptyList<String>(), blind.near.map { it.id })
        assertEquals(listOf("late", "nearer", "today"), blind.today.map { it.id })
        assertEquals("Shop", DriveRules.nearest(DrivePoint(52.0, 5.0), nl.detussenpartij.tick.core.places.PlaceRules.of(tasks[2])!!.spots)!!.first.name)
    }
}
