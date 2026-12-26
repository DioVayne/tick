package nl.detussenpartij.tick.core.places

import kotlinx.serialization.json.JsonObject
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [PlaceRules] and [PlacePick]: the rules of public/places.js (`formatRadius`, `placesOf`, `watchedPlaces`), of the
 * chooser in public/map.js (`shortName`, `setTrigger`, `favChip`, `addAnother`, `swapIn`, `use`) and the recent
 * places of the old app's Quick add (`QuickAddPlan.recentPlaces`, QuickAddPlanTest).
 */
class PlaceRulesTest {
    private fun loc(text: String) = TickJson.parseToJsonElement(text) as JsonObject
    private fun placed(id: String, location: String, vararg more: Pair<String, kotlinx.serialization.json.JsonElement>) =
        task(id, "location" to loc(location), *more).asTask()

    private val station = """{"name":"Station","lat":52.1,"lng":5.1,"radius":500,"trigger":"enter"}"""
    private val market = """{"name":"Market","lat":52.2,"lng":5.2,"radius":200,"trigger":"exit","more":[{"name":"Library","lat":52.3,"lng":5.3,"radius":350}]}"""

    @Test fun `a radius is metres below a kilometre and kilometres with one decimal from there, rounded as toFixed`() {
        assertEquals(RadiusText(500, null), PlaceRules.radiusText(500))
        assertEquals(RadiusText(950, null), PlaceRules.radiusText(950))
        assertEquals("1.0", PlaceRules.radiusText(1000).km)
        // (1.15).toFixed(1) is "1.1" in JavaScript (the number is a hair below 1.15), (1.25).toFixed(1) is "1.3".
        assertEquals("1.1", PlaceRules.radiusText(1150).km)
        assertEquals("1.3", PlaceRules.radiusText(1250).km)
        assertEquals("2.0", PlaceRules.radiusText(2000).km)
    }

    @Test fun `the radius is kept to whole steps within the limits`() {
        assertEquals(200, PlaceRules.clampRadius(10.0))
        assertEquals(2000, PlaceRules.clampRadius(5000.0))
        assertEquals(450, PlaceRules.clampRadius(430.0))
        assertEquals(500, PlaceRules.defaultRadius(exit = false))
        assertEquals(200, PlaceRules.defaultRadius(exit = true))
    }

    @Test fun `the short name of an address puts a house number behind its street`() {
        assertEquals("Station Square", PlaceRules.shortName("Station Square, Lindenfield, Netherlands"))
        assertEquals("Mill Lane 38", PlaceRules.shortName("38, Mill Lane, Lindenfield"))
        assertEquals("Mill Lane 38a", PlaceRules.shortName("38a, Mill Lane, Lindenfield"))
        assertEquals("Mill Lane 12-14", PlaceRules.shortName("12-14, Mill Lane, Lindenfield"))
        assertEquals("38", PlaceRules.shortName("38"))
    }

    @Test fun `the places of a task are its own and the others, and go back to the server the same`() {
        val one = PlaceRules.of(loc(station))!!
        assertEquals(listOf(Spot("Station", 52.1, 5.1, 500)), one.spots)
        assertFalse(one.exit)
        val two = PlaceRules.of(loc(market))!!
        assertTrue(two.exit)
        assertEquals(listOf("Market", "Library"), two.spots.map { it.name })
        assertEquals(350, two.spots[1].radius)
        assertEquals("Market, Library", PlaceRules.names(two))
        assertEquals(loc(market), PlaceRules.toJson(two))
        assertEquals(loc(station), PlaceRules.toJson(one))
        assertNull(PlaceRules.of(null as JsonObject?))
    }

    @Test fun `the phone watches the places of open tasks that have not notified, without the task being changed`() {
        val tasks = listOf(
            placed("a", station),
            placed("b", market),
            placed("c", station, "location_notified" to bool(true)),
            placed("d", station, "done" to bool(true)),
            task("e").asTask(),
        )
        assertEquals(3, PlaceRules.watched(tasks, exceptId = null))
        assertEquals(1, PlaceRules.watched(tasks, exceptId = "b"))
    }

    @Test fun `recent places are the newest first, each name once, without the favourites, with their own radius and trigger`() {
        val tasks = listOf(
            placed("a", station, "updated_at" to str("2030-01-01T10:00:00.000Z")),
            placed("b", market, "updated_at" to str("2030-01-03T10:00:00.000Z")),
            placed("c", """{"name":"station","lat":1.0,"lng":2.0,"radius":900,"trigger":"exit"}""", "updated_at" to str("2030-01-02T10:00:00.000Z")),
            placed("d", """{"name":"Home","lat":3.0,"lng":4.0,"radius":300,"trigger":"enter"}""", "updated_at" to str("2030-01-04T10:00:00.000Z")),
        )
        val recent = PlaceRules.recent(tasks, skip = listOf(" home "))
        assertEquals(listOf("Market", "station"), recent.map { it.first.name })
        // Only the task's own place, not its other places; "on leaving" comes along.
        assertEquals(1, recent[0].spots.size)
        assertTrue(recent[0].exit)
        assertEquals(900, recent[1].first.radius)
        assertEquals(1, PlaceRules.recent(tasks, skip = emptyList(), max = 1).size)
    }

    // ---------- the chooser ----------

    @Test fun `the radius follows arriving or leaving until it is chosen`() {
        var pick = PlacePick.open(null)
        assertEquals(500, pick.radius)
        pick = pick.trigger(exit = true)
        assertEquals(200, pick.radius)
        pick = pick.trigger(exit = false)
        assertEquals(500, pick.radius)
        pick = pick.radius(430.0)
        assertEquals(450, pick.radius)
        assertEquals(450, pick.trigger(exit = true).radius)
        // A task that has a place already: its radius was chosen.
        assertEquals(500, PlacePick.open(PlaceRules.of(loc(station))).trigger(exit = true).radius)
    }

    @Test fun `a favourite brings its radius, an address keeps the one that is set`() {
        val home = SavedPlace("p1", "Home", 52.0, 5.0, 300)
        var pick = PlacePick.open(null).favourite(home)
        assertEquals(Spot("Home", 52.0, 5.0, 300), pick.current)
        assertEquals("p1", pick.favourite)
        assertEquals(300, pick.trigger(exit = true).radius)
        pick = pick.found(Found("38, Mill Lane, Lindenfield", 52.123456789, 5.2))
        assertEquals(Spot("Mill Lane 38", 52.123457, 5.2, 300), pick.current)
        assertNull(pick.favourite)
        // Moving the slider makes it a place of its own again.
        assertNull(PlacePick.open(null).favourite(home).radius(350.0).favourite)
        // A recent place brings "on leaving" along.
        assertTrue(PlacePick.open(null).recent(PlaceRules.of(loc(market))!!).exit)
    }

    @Test fun `more places for one task`() {
        var pick = PlacePick.open(PlaceRules.of(loc(market)))
        assertEquals(listOf("Library"), pick.others.map { it.name })
        assertEquals("Market", pick.result()!!.first.name)
        pick = pick.addAnother()
        assertNull(pick.current)
        assertEquals(listOf("Library", "Market"), pick.others.map { it.name })
        // Nothing in hand: the others alone are the result, and "Another place" does nothing.
        assertEquals(listOf("Library", "Market"), pick.result()!!.spots.map { it.name })
        assertEquals(pick, pick.addAnother())
        // A tap on one of them takes it in hand; with a place in hand the two change places.
        pick = pick.swapIn(0)
        assertEquals("Library", pick.current!!.name)
        assertEquals(350, pick.radius)
        assertEquals(listOf("Market"), pick.others.map { it.name })
        pick = pick.swapIn(0)
        assertEquals("Market", pick.current!!.name)
        assertEquals(listOf("Library"), pick.others.map { it.name })
        assertEquals(emptyList<Spot>(), pick.remove(0).others)
        assertNull(PlacePick.open(null).result())
        assertEquals(12, pick.total(watched = 10))
    }

    @Test fun `a task has at most ten places`() {
        var pick = PlacePick.open(null)
        repeat(9) { i -> pick = pick.here("P$i", i.toDouble(), 0.0).addAnother() }
        assertEquals(9, pick.others.size)
        pick = pick.here("Last", 50.0, 0.0)
        assertTrue(pick.full)
        assertEquals(pick, pick.addAnother())
        assertEquals(10, pick.result()!!.spots.size)
    }

    @Test fun `a place that is exactly a favourite shows that favourite, and the choice survives being kept`() {
        val saved = listOf(SavedPlace("p1", "Station", 52.1, 5.1, 500), SavedPlace("p2", "Station", 52.1, 5.1, 300))
        val pick = PlacePick.open(PlaceRules.of(loc(station))).matching(saved)
        assertEquals("p1", pick.favourite)
        assertNull(PlacePick.open(PlaceRules.of(loc(market))).matching(saved).favourite)
        val kept = PlacePick.open(PlaceRules.of(loc(market))).radius(700.0).favourite(saved[1]).addAnother()
        assertEquals(kept, PlacePick.decode(kept.encode()))
        assertEquals(PlacePick(), PlacePick.decode("not json"))
    }

    // ---------- the pin of the map ----------

    private val pinned = "Pinned place"

    @Test fun `a map that only shows the place in hand changes nothing about it`() {
        val pick = PlacePick().here("Home", 52.1, 5.3)
        // The middle of a map is never quite where it was put.
        assertEquals(pick, pick.under(MapPin(52.100001, 5.299999, moved = false), pinned))
        assertEquals(pick, pick.under(MapPin(52.100001, 5.299999, moved = false), pinned, asked = true))
    }

    @Test fun `a pushed map takes the place along, with the name of the address that was searched for`() {
        val found = PlacePick().found(Found("38, Mill Lane, Lindenfield", 52.1, 5.3)).copy(favourite = "p1")
        val moved = found.under(MapPin(52.2, 5.4, moved = true), pinned)
        assertEquals(Spot("Mill Lane 38", 52.2, 5.4, found.radius), moved.current)
        assertNull("it is not that favourite any more", moved.favourite)
        val here = PlacePick().here("My location 1 Jan 12:00", 52.1, 5.3).under(MapPin(52.2, 5.4, moved = true), pinned)
        assertEquals(pinned, here.current!!.name)
    }

    @Test fun `without a place in hand the map gives one when it is pushed or asked for`() {
        val still = MapPin(52.2, 5.4, moved = false)
        assertNull(PlacePick().under(still, pinned).spot)
        assertEquals(Spot(pinned, 52.2, 5.4, PlaceRules.RADIUS_ENTER), PlacePick().under(still, pinned, asked = true).current)
        assertEquals(pinned, PlacePick().under(still.copy(moved = true), pinned).current!!.name)
    }

    @Test fun `after Another place the pin counts again once it is somewhere else`() {
        val more = PlacePick().here("Home", 52.1, 5.3).addAnother()
        assertNull("still at Home", more.under(MapPin(52.10001, 5.3, moved = true), pinned, asked = true).spot)
        val next = more.under(MapPin(52.2, 5.4, moved = true), pinned)
        assertEquals(listOf(pinned, "Home"), next.result()!!.spots.map { it.name })
        // Also when the system stopped the app in between.
        assertEquals(more, PlacePick.decode(more.encode()))
        assertNull(PlacePick.decode(more.encode()).under(MapPin(52.1, 5.3, moved = true), pinned).spot)
    }
}
