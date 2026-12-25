package nl.detussenpartij.tick.screenshots

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.number
import nl.detussenpartij.tick.core.net.text
import java.io.IOException
import java.net.URI
import java.net.URLDecoder

/**
 * What the place line, the Home Assistant triggers, combining conditions and driving mode ask of a Tick server, in
 * front of the [SampleServer] (which answers the rest): the favourite places, the address search, the triggers and
 * what each task chose, "each or all" with what the server remembers, and `driveMode` in `/config.js`. Answers as
 * src/index.ts, src/hatrigger.ts and src/condall.ts do for the plain cases.
 *
 * @param lang "nl" for Dutch names, anything else for English. Names of people: Sam, Alex and Sanne only; the
 *   places and addresses are made up.
 */
internal class LinesServer(private val inner: SampleServer, lang: String = "en") : HttpTransport {
    private val nl = lang == "nl"
    private fun t(en: String, dutch: String) = if (nl) dutch else en

    /** The account's setting "Driving mode". */
    @Volatile var driveMode = true

    /** False: nobody connected Home Assistant: there are no triggers. */
    @Volatile var triggers = true

    /** The address search has a bad moment. */
    @Volatile var geocodeBusy = false

    /** Every change the app asked for, as "METHOD /path body". */
    val asked = ArrayList<String>()

    val favourites = LinkedHashMap<String, JsonObject>(
        listOf(
            place("p1", t("Home", "Thuis"), 52.0912, 5.1224, 300),
            place("p2", t("Work", "Werk"), 52.0801, 5.1105, 500),
            place("p3", t("Sports hall", "Sporthal"), 52.1003, 5.1402, 250),
        ).associateBy { it.text("id")!! },
    )

    /** What each task chose: its triggers, and when it notified. */
    val links = LinkedHashMap<String, JsonObject>()

    /** The tasks that notify only when everything fits. */
    val all = LinkedHashSet<String>()

    /** The tasks whose time has passed and that wait for the rest (`cond_wait`). */
    val waiting = LinkedHashSet<String>()

    /** How many files each task has; with any, the Tick keeps files (`attachments` in `/config.js`). */
    val files = LinkedHashMap<String, Int>()

    /** A trigger the server remembers for a task. */
    val held = LinkedHashMap<String, JsonObject>()

    private var ids = 3

    private fun place(id: String, name: String, lat: Double, lng: Double, radius: Int) = buildJsonObject {
        put("id", id); put("name", name); put("lat", lat); put("lng", lng); put("radius", radius)
    }

    /** `link(...)`: a task with these triggers; [fired] when it has notified. */
    fun link(task: String, vararg ids: String, fired: String? = null, by: String? = null) {
        links[task] = buildJsonObject {
            put("ids", JsonArray(ids.map(::JsonPrimitive)))
            put("fired", fired?.let(::JsonPrimitive) ?: JsonNull)
            put("rep", JsonNull)
            put("by", by?.let(::JsonPrimitive) ?: JsonNull)
        }
    }

    private fun triggerList() = buildJsonArray {
        if (!triggers) return@buildJsonArray
        add(buildJsonObject { put("id", "t1"); put("name", t("Sam comes home", "Sam komt thuis")); put("entity", "person.sam"); put("last", "2030-01-08T17:42:00.000Z") })
        add(buildJsonObject { put("id", "t2"); put("name", t("Washing machine done", "Wasmachine klaar")); put("entity", JsonNull); put("last", JsonNull) })
        add(buildJsonObject {
            put("id", "t3"); put("name", t("Front door opens", "Voordeur gaat open")); put("entity", JsonNull); put("last", "2030-01-09T07:05:00.000Z")
            put("owner", buildJsonObject { put("id", "u2"); put("name", "Alex") })
        })
    }

    private val found: List<JsonObject>
        get() = listOf(
            buildJsonObject { put("name", t("38, Mill Lane, Lindenfield, Northshire", "38, Molenweg, Lindendorp, Noordland")); put("lat", 52.0934); put("lng", 5.2311) },
            buildJsonObject { put("name", t("Mill Lane, Beekhaven, Northshire", "Molenweg, Beekhaven, Noordland")); put("lat", 52.0611); put("lng", 5.1902) },
            buildJsonObject { put("name", t("The Old Mill, Mill Lane, Lindenfield", "De Oude Molen, Molenweg, Lindendorp")); put("lat", 52.0941); put("lng", 5.2325) },
        )

    private fun json(body: String, status: Int = 200) = HttpResponse(status, body)
    private fun refuse(status: Int, key: String, message: String) = HttpResponse(status, """{"error":"$message","key":"$key","vars":{}}""")

    @Synchronized
    override fun send(request: HttpRequest): HttpResponse {
        if (inner.offline) throw IOException("no network")
        val uri = URI(request.url)
        val path = uri.rawPath
        val query = uri.rawQuery.orEmpty()
        val body by lazy { TickJson.parseToJsonElement(request.body ?: "{}") as JsonObject }
        if (request.method != "GET") asked += request.method + " " + path + " " + request.body.orEmpty()
        return when {
            request.method == "GET" && path == "/config.js" ->
                json("""export default {"timeZone":"Europe/Amsterdam","userId":"u1","userName":"Sam","driveMode":$driveMode,"dayReset":"04:00"${if (files.isEmpty()) "" else ""","attachments":true,"maxUploadMb":25"""}};""" + "\n")
            // The open tasks, with what the conditions add to each (`markConditions`).
            request.method == "GET" && path == "/api/tasks" && "deleted=1" !in query && "done=1" !in query && "q=" !in query -> {
                val res = inner.send(request)
                json(JsonArray((TickJson.parseToJsonElement(res.body) as JsonArray).map { marked(it as JsonObject) }).toString(), res.status)
            }
            request.method == "PATCH" && path.startsWith("/api/tasks/") -> inner.send(request).let { res ->
                if (res.status == 200) json(marked(TickJson.parseToJsonElement(res.body) as JsonObject).toString()) else res
            }

            request.method == "GET" && path == "/api/places" -> json(JsonArray(favourites.values.toList()).toString())
            request.method == "POST" && path == "/api/places" -> {
                val name = body.text("name").orEmpty().trim()
                if (favourites.values.any { it.text("name").equals(name, ignoreCase = true) }) return refuse(409, "err.place_exists", "A place with this name already exists")
                val id = "p${++ids}"
                favourites[id] = place(id, name, body.number("lat") ?: 0.0, body.number("lng") ?: 0.0, (body.number("radius") ?: 500.0).toInt())
                json("""{"id":"$id"}""", 201)
            }
            path.startsWith("/api/places/") -> {
                val id = path.removePrefix("/api/places/")
                val old = favourites[id] ?: return refuse(404, "err.not_found", "Not found")
                when (request.method) {
                    "PATCH" -> {
                        val name = body.text("name").orEmpty().trim()
                        if (favourites.values.any { it !== old && it.text("name").equals(name, ignoreCase = true) }) return refuse(409, "err.place_exists", "A place with this name already exists")
                        favourites[id] = JsonObject(old + ("name" to JsonPrimitive(name)))
                    }
                    "DELETE" -> favourites.remove(id)
                    else -> return refuse(404, "err.not_found", "Not found")
                }
                json("""{"ok":true}""")
            }
            request.method == "GET" && path == "/api/geocode" -> {
                val q = URLDecoder.decode(query.substringAfter("q=", ""), "UTF-8").lowercase()
                when {
                    geocodeBusy -> refuse(503, "err.geocode_busy", t("The address search is busy. Try again in a moment.", "Het zoeken naar adressen is druk. Probeer het zo opnieuw."))
                    "mill" in q || "molen" in q -> json(JsonArray(found).toString())
                    else -> json("[]")
                }
            }

            request.method == "GET" && path == "/api/hatrigger" -> json(buildJsonObject { put("triggers", triggerList()); put("tasks", JsonObject(links)) }.toString())
            request.method == "PUT" && path.startsWith("/api/hatrigger/tasks/") -> {
                val id = path.removePrefix("/api/hatrigger/tasks/")
                val chosen = (body["ids"] as? JsonArray).orEmpty().map { (it as JsonPrimitive).content }
                if (chosen.isEmpty()) links.remove(id) else link(id, *chosen.toTypedArray())
                json(buildJsonObject { put("link", links[id] ?: JsonNull) }.toString())
            }

            request.method == "GET" && path == "/api/condall" ->
                json(buildJsonObject { put("tasks", JsonArray(all.map(::JsonPrimitive))); put("held", JsonObject(held)); put("app", true); put("appBoth", true) }.toString())
            request.method == "PUT" && path.startsWith("/api/condall/tasks/") -> {
                val id = path.removePrefix("/api/condall/tasks/")
                if (body.flag("all") == true) all += id else all -= id
                held.remove(id)
                json("""{"ok":true}""")
            }
            else -> inner.send(request)
        }
    }

    private fun marked(task: JsonObject): JsonObject {
        val id = task.text("id")
        val more = LinkedHashMap<String, JsonElement>()
        if (id in all) more["conditions"] = JsonPrimitive("all")
        if (id in waiting) more["cond_wait"] = JsonPrimitive(true)
        links[id]?.let { link -> if ((link["fired"] ?: JsonNull) is JsonNull) more["ha_wait"] = JsonPrimitive(true) }
        files[id]?.let { n ->
            more["attachments"] = JsonArray(
                (1..n).map { i ->
                    buildJsonObject {
                        put("id", "$id-file$i"); put("name", "scan $i.pdf"); put("type", "application/pdf"); put("size", 180_000 * i)
                    }
                },
            )
        }
        return if (more.isEmpty()) task else JsonObject(task + more)
    }
}

/**
 * A [SampleTick] behind a [LinesServer], with the features that follow the server (driving mode) switched as the
 * server says.
 *
 * @param prepare changes the server before the app fetches anything.
 */
internal class LinesTick(lang: String = "en", prepare: (LinesServer) -> Unit = {}) {
    lateinit var server: LinesServer
        private set
    val tick = SampleTick(lang, wrap = { inner -> LinesServer(inner, lang).also(prepare).also { server = it } })

    init {
        runBlocking {
            tick.repo.places.load()
            tick.repo.triggers.refresh()
            tick.repo.conditions.refresh()
        }
        follow()
    }

    /** The feature switches as the server has them now. */
    fun follow() = tick.features.setServerConfig(runBlocking { tick.repo.serverConfig.first() })

    /** Fetches everything again, after the server was changed behind the app's back. */
    fun refresh() = runBlocking {
        tick.repo.refresh()
        tick.repo.triggers.refresh()
        tick.repo.conditions.refresh()
    }
}
