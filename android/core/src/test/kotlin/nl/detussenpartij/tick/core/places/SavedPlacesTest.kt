package nl.detussenpartij.tick.core.places

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.core.net.number
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.refusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [SavedPlaces]: the calls of public/places.js (`loadPlaces`, `savePlace`, `renamePlace`, `deletePlace`, `geocode`)
 * against the routes of src/index.ts (`/api/places`, `/api/geocode`; test/places.test.ts and test/geocode.test.ts).
 * Keeping the favourites on the phone is the app's own (the web app keeps a local copy for offline too).
 */
class SavedPlacesTest {
    private val list = """[{"id":"p1","name":"Home","lat":52.0,"lng":5.0,"radius":300},{"id":"p2","name":"Work","lat":52.5,"lng":5.5,"radius":500}]"""

    private fun rig() = Rig().also { rig ->
        runBlocking { rig.repo.refresh() }
        rig.transport.clear()
        var body = list
        rig.server.intercept = { r ->
            val line = r.line()
            when {
                line == "GET /api/places" -> json(body)
                line == "POST /api/places" -> if (r.json().text("name") == "Home") refusal(409, "err.place_exists", "exists") else json("""{"id":"p3"}""", 201).also {
                    body = body.dropLast(1) + ""","id":"p3","name":"${r.json().text("name")}","lat":1,"lng":2,"radius":${r.json().number("radius")!!.toInt()}}]""".replaceFirst(",\"id\"", ",{\"id\"")
                }
                line == "PATCH /api/places/p1" -> json("""{"ok":true}""").also { body = body.replace("Home", r.json().text("name")!!) }
                line == "DELETE /api/places/p2" -> json("""{"ok":true}""")
                line.startsWith("GET /api/geocode?q=") -> when {
                    line.endsWith("q=nowhere") -> json("[]")
                    line.endsWith("q=busy") -> refusal(503, "err.geocode_busy", "busy")
                    else -> json("""[{"name":"38, Mill Lane, Lindenfield","lat":52.09,"lng":5.23},{"name":"Mill Lane, Beekhaven","lat":52.06,"lng":5.19},{"name":"broken"}]""")
                }
                else -> null
            }
        }
    }

    private fun nl.detussenpartij.tick.core.net.HttpRequest.json() = nl.detussenpartij.tick.core.net.TickJson.parseToJsonElement(body ?: "{}") as kotlinx.serialization.json.JsonObject

    @Test fun `the favourites come in the server's order and stay on the phone without a connection`() = runBlocking {
        val rig = rig()
        assertEquals(emptyList<SavedPlace>(), rig.repo.places.saved.first())
        assertTrue(rig.repo.places.load() is Online.Ok)
        assertEquals(listOf("Home", "Work"), rig.repo.places.saved.first().map { it.name })
        assertEquals(SavedPlace("p1", "Home", 52.0, 5.0, 300), rig.repo.places.saved.first()[0])
        rig.server.offline = true
        assertEquals(Online.Offline, rig.repo.places.load())
        assertEquals(listOf("Home", "Work"), rig.repo.places.saved.first().map { it.name })
    }

    @Test fun `saving, renaming and deleting a favourite are the web app's calls, and need a connection`() = runBlocking {
        val rig = rig()
        rig.repo.places.load()
        rig.transport.clear()

        assertTrue(rig.repo.places.save(Spot("Gym", 1.0, 2.0, 250)) is Online.Ok)
        val post = rig.transport.requests.first { it.method == "POST" }.json()
        assertEquals(listOf("Gym", 1.0, 2.0, 250.0), listOf(post.text("name"), post.number("lat"), post.number("lng"), post.number("radius")))
        assertEquals(listOf("Home", "Work", "Gym"), rig.repo.places.saved.first().map { it.name })

        // A name that exists: the server's key, for "A favorite with this name already exists".
        assertEquals(Online.Refused("err.place_exists", "exists"), rig.repo.places.save(Spot("Home", 1.0, 2.0, 250)))

        assertTrue(rig.repo.places.rename("p1", "House") is Online.Ok)
        assertEquals("House", rig.repo.places.saved.first()[0].name)

        // From the map in Settings: the name, the point and the radius together (`updatePlace`).
        rig.transport.clear()
        assertTrue(rig.repo.places.update("p1", Spot("House", 3.0, 4.0, 400)) is Online.Ok)
        val patch = rig.transport.requests.first { it.method == "PATCH" }.json()
        assertEquals(listOf("House", 3.0, 4.0, 400.0), listOf(patch.text("name"), patch.number("lat"), patch.number("lng"), patch.number("radius")))

        // Gone on the phone at once, whatever the list says after it.
        assertTrue(rig.repo.places.delete("p2") is Online.Ok)
        assertTrue(rig.transport.lines().contains("DELETE /api/places/p2"))

        rig.server.offline = true
        assertEquals(Online.Offline, rig.repo.places.save(Spot("Pool", 1.0, 2.0, 250)))
        assertEquals(Online.Offline, rig.repo.places.rename("p1", "X"))
        assertEquals(Online.Offline, rig.repo.places.delete("p1"))
    }

    @Test fun `searching an address goes through the Tick server, from two letters on`() = runBlocking {
        val rig = rig()
        assertEquals(GeoSearch.Results(emptyList()), rig.repo.places.search(" m "))
        assertTrue(rig.transport.lines().none { it.contains("geocode") })

        val found = rig.repo.places.search("mill lane 38") as GeoSearch.Results
        assertEquals("GET /api/geocode?q=mill%20lane%2038", rig.transport.lines().last())
        // What cannot be read (no coordinates) is left out.
        assertEquals(listOf(Found("38, Mill Lane, Lindenfield", 52.09, 5.23), Found("Mill Lane, Beekhaven", 52.06, 5.19)), found.places)

        assertEquals(GeoSearch.Results(emptyList()), rig.repo.places.search("nowhere"))
        assertEquals(GeoSearch.Failed(ServerError("err.geocode_busy", message = "busy")), rig.repo.places.search("busy"))
        rig.server.offline = true
        assertEquals(GeoSearch.Offline, rig.repo.places.search("mill lane"))
    }
}
