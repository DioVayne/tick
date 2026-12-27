package nl.detussenpartij.tick.screenshots

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.model.IsoTime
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
 * What the Calendar and Tidy up ask of a Tick server, in front of the [SampleServer] (which answers the rest): the
 * settings in `/config.js`, when each task was made and looked at, which lists Tidy up leaves alone, and the linked
 * calendars with their appointments. Answers as src/index.ts and src/calendar.ts do for the plain cases.
 *
 * @param lang "nl" for Dutch appointments, anything else for English. Names of people: Sam, Alex and Sanne only.
 */
internal class PlanServer(private val inner: SampleServer, lang: String = "en") : HttpTransport {
    private val nl = lang == "nl"
    private fun t(en: String, dutch: String) = if (nl) dutch else en

    /** False: a Tick without linked calendars at all (`CALENDAR_FEEDS` off): its routes answer 404. */
    @Volatile var calendars = true

    /** True: more appointments on 10 January: one for information, one with a long name and one without a name. */
    @Volatile var busy = false

    /** The day a week starts on, as the settings of the account have it. */
    @Volatile var weekStart = "mon"

    /** False: nobody linked a calendar yet. */
    @Volatile var linked = true

    /**
     * True: a server that takes the day settings and "doesn't count as busy" from the app's key. The server of today
     * takes them from the web app only (403).
     */
    @Volatile var keyMayChange = false

    /** True: the server says it takes the account's settings from the app's own key (`appSettings` in `GET /api/config`). */
    @Volatile var appSettings = false

    /** The Tickmanager setting of the web app; false takes Tidy up out of the app. */
    @Volatile var tickmanager = true

    @Volatile var newDays = 30

    @Volatile var seenDays = 90

    /** The names of the lists Tidy up leaves alone. */
    val skipped: MutableSet<String> = LinkedHashSet()

    /** When a task was made; a task that is not here was made "now" and is never old. */
    val created: MutableMap<String, String> = LinkedHashMap(
        mapOf(
            "birthday" to "2029-08-30T09:00:00.000Z", // over four months: the oldest
            "shopping" to "2029-11-21T09:00:00.000Z", // seven weeks
            "parcel" to "2029-12-01T09:00:00.000Z", // over five weeks
            "bill" to "2029-12-20T09:00:00.000Z",
        ),
    )

    /** The notes of a task (the sample tasks have none of their own). */
    val notes: MutableMap<String, String> = LinkedHashMap(
        mapOf(
            "shopping" to t(
                "Check the list on the fridge first. Sam wants the oat milk from the market, not from the supermarket, and Alex asked for the large pack of coffee beans this time.",
                "Kijk eerst op het lijstje op de koelkast. Sam wil de havermelk van de markt, niet van de supermarkt, en Alex vroeg dit keer om het grote pak koffiebonen.",
            ),
        ),
    )

    /** How many attachments a task has. */
    val files: MutableMap<String, Int> = LinkedHashMap()

    /** When a task was looked at in a round: what the app sent, and what the sample said before. */
    val reviewed: MutableMap<String, String> = LinkedHashMap()

    /** The appointment titles that do not count as busy. */
    val freeTitles: MutableSet<String> = LinkedHashSet(listOf(t("Working from home", "Thuiswerken")))

    /** Tomorrow afternoon there is an appointment for information only, with a time. */
    var market = false

    /** What the app asked of this server, as "PUT /api/calendar/free". */
    val asked: MutableList<String> = ArrayList()

    /** How often the app asked for the appointments as the server has them (`GET /api/calendar/events`). */
    var events = 0
        private set

    private fun event(feed: String, title: String, start: String, end: String, allDay: Boolean = false, info: Boolean = false) = buildJsonObject {
        put("feed", feed)
        put("title", title)
        put("start", start)
        put("end", end)
        put("allDay", allDay)
        put("free", info || title in freeTitles)
        if (info) put("info", true)
    }

    private fun answer(): JsonObject = buildJsonObject {
        put("feeds", buildJsonArray {
            if (linked) {
                add(buildJsonObject { put("id", "work"); put("name", t("Work", "Werk")); put("color", JsonNull); put("info", false) })
                add(buildJsonObject { put("id", "family"); put("name", t("Family", "Gezin")); put("color", 2); put("info", false) })
                add(buildJsonObject { put("id", "days"); put("name", t("Holidays", "Feestdagen")); put("color", "#C08A00"); put("info", true) })
            }
        })
        put("events", buildJsonArray {
            if (linked) {
                add(event("days", t("New Year's Day", "Nieuwjaarsdag"), "2029-12-31T23:00:00.000Z", "2030-01-01T23:00:00.000Z", allDay = true, info = true))
                add(event("work", t("Working from home", "Thuiswerken"), "2030-01-08T23:00:00.000Z", "2030-01-09T23:00:00.000Z", allDay = true))
                add(event("work", t("Project review", "Projectoverleg"), "2030-01-09T14:00:00.000Z", "2030-01-09T15:00:00.000Z"))
                add(event("family", t("Choir rehearsal", "Koorrepetitie"), "2030-01-09T18:30:00.000Z", "2030-01-09T20:00:00.000Z"))
                add(event("family", t("Dentist", "Tandarts"), "2030-01-10T08:00:00.000Z", "2030-01-10T08:45:00.000Z"))
                if (market) add(event("days", t("Street market", "Braderie"), "2030-01-10T12:00:00.000Z", "2030-01-10T14:30:00.000Z", info = true))
                add(event("work", t("Lunch with Alex", "Lunch met Alex"), "2030-01-11T11:30:00.000Z", "2030-01-11T12:30:00.000Z"))
                add(event("work", t("Conference", "Congres"), "2030-01-15T23:00:00.000Z", "2030-01-17T23:00:00.000Z", allDay = true))
                add(event("family", t("Sanne's birthday", "Verjaardag van Sanne"), "2030-01-20T23:00:00.000Z", "2030-01-21T23:00:00.000Z", allDay = true))
                add(event("work", t("Workshop week", "Workshopweek"), "2030-01-22T13:00:00.000Z", "2030-01-24T10:00:00.000Z"))
                if (busy) {
                    add(event("days", t("Paper bin at the road", "Papier aan de weg"), "2030-01-10T06:00:00.000Z", "2030-01-10T07:00:00.000Z", info = true))
                    add(event("work", t("Presentation in the large meeting room with the whole department and guests", "Presentatie in de grote zaal met de hele afdeling en gasten"), "2030-01-10T09:00:00.000Z", "2030-01-10T11:00:00.000Z"))
                    add(event("work", "", "2030-01-10T13:00:00.000Z", "2030-01-10T14:00:00.000Z"))
                    add(event("family", t("Sports", "Sporten"), "2030-01-10T18:00:00.000Z", "2030-01-10T19:30:00.000Z"))
                }
                add(event("family", t("Dinner with Sam", "Eten met Sam"), "2030-01-25T17:30:00.000Z", "2030-01-25T20:00:00.000Z"))
            }
        })
        put("freeTitles", JsonArray(freeTitles.map(::JsonPrimitive)))
    }

    private fun config() = buildJsonObject {
        put("timeZone", "Europe/Amsterdam")
        put("userId", "u1")
        put("userName", "Sam")
        put("weekStart", weekStart)
        put("reminderTime", "09:00")
        put("tickmanager", tickmanager)
        put("reviewNewDays", newDays)
        put("reviewSeenDays", seenDays)
        put("calendarFeeds", calendars)
    }

    private val forbidden = HttpResponse(403, """{"error":"Forbidden","key":"err.forbidden","vars":{}}""")
    private val notFound = HttpResponse(404, """{"error":"Not found","key":"err.not_found","vars":{}}""")

    @Synchronized
    override fun send(request: HttpRequest): HttpResponse {
        if (inner.offline) throw IOException("no network")
        val uri = URI(request.url)
        val path = uri.rawPath
        val query = uri.rawQuery.orEmpty()
        val body by lazy { TickJson.parseToJsonElement(request.body ?: "{}") as JsonObject }
        if (request.method != "GET") asked += request.method + " " + path else if (path == "/api/calendar/events") events++
        return when {
            request.method == "GET" && path == "/config.js" -> HttpResponse(200, "export default " + config() + ";\n")
            request.method == "GET" && path == "/api/config" && appSettings -> HttpResponse(200, """{"vapidPublicKey":"x","testFeatures":[],"appSettings":true}""")
            // The open tasks, with when each was made and looked at.
            request.method == "GET" && path == "/api/tasks" && "deleted=1" !in query && "done=1" !in query && "q=" !in query -> {
                val res = inner.send(request)
                val all = TickJson.parseToJsonElement(res.body) as JsonArray
                HttpResponse(res.status, JsonArray(all.map { el ->
                    val o = el as JsonObject
                    val id = o.text("id")
                    val more = mapOf("created_at" to JsonPrimitive(created[id] ?: IsoTime.format(NOW)), "reviewed_at" to (reviewed[id]?.let(::JsonPrimitive) ?: JsonNull))
                    // What was typed in the app counts from then on.
                    val said = notes[id]?.takeIf { o.text("description").isNullOrEmpty() }?.let { mapOf("description" to JsonPrimitive(it)) }.orEmpty()
                    val with = files[id]?.let { n -> mapOf("attachments" to JsonArray(List(n) { i -> buildJsonObject { put("id", "$id-$i"); put("name", "photo-$i.jpg"); put("mime", "image/jpeg"); put("size", 1000) } })) }.orEmpty()
                    JsonObject(o + more + said + with)
                }).toString())
            }
            request.method == "GET" && path == "/api/lists" -> {
                val res = inner.send(request)
                val all = TickJson.parseToJsonElement(res.body) as JsonArray
                HttpResponse(res.status, JsonArray(all.map { el -> JsonObject((el as JsonObject) + mapOf("review" to JsonPrimitive(el.text("name") !in skipped))) }).toString())
            }
            path.startsWith("/api/calendar/") && !calendars -> notFound
            (request.method == "GET" && path == "/api/calendar/events") || (request.method == "POST" && path == "/api/calendar/refresh") -> HttpResponse(200, answer().toString())
            request.method == "PUT" && path == "/api/calendar/free" -> {
                if (!keyMayChange) return forbidden
                val title = body.text("title").orEmpty()
                if (body.flag("free") == true) freeTitles += title else freeTitles -= title
                HttpResponse(200, answer().toString())
            }
            request.method == "POST" && path.startsWith("/api/tasks/") && path.endsWith("/reviewed") -> {
                val id = path.removePrefix("/api/tasks/").removeSuffix("/reviewed")
                reviewed[id] = IsoTime.format(NOW)
                HttpResponse(200, """{"ok":true,"reviewed_at":"${reviewed[id]}"}""")
            }
            request.method == "PUT" && path.startsWith("/api/review/lists/") -> {
                val name = URLDecoder.decode(path.removePrefix("/api/review/lists/"), "UTF-8").removePrefix("list-")
                if (body.flag("include") == false) skipped += name else skipped -= name
                HttpResponse(200, """{"ok":true}""")
            }
            request.method == "PATCH" && path == "/api/settings" -> {
                if (!keyMayChange) return forbidden
                body.number("reviewNewDays")?.let { newDays = it.toInt() }
                body.number("reviewSeenDays")?.let { seenDays = it.toInt() }
                HttpResponse(200, buildJsonObject { put("reviewNewDays", newDays); put("reviewSeenDays", seenDays) }.toString())
            }
            else -> inner.send(request)
        }
    }
}

/**
 * A [SampleTick] with a [PlanServer] in front of it: the Tick of the Calendar and Tidy up screens.
 *
 * @param setup what this server is like, before the app asks it anything.
 * @param fetch fetch the appointments once, as the Calendar does when it opens.
 * @param kind the kind of the key that is logged in (see [SampleTick]).
 */
internal class PlanTick(lang: String = "en", empty: Boolean = false, fetch: Boolean = true, kind: String = "", setup: PlanServer.() -> Unit = {}) {
    lateinit var plan: PlanServer
        private set
    val tick = SampleTick(lang, empty = empty, wrap = { inner -> PlanServer(inner, lang).also { it.setup(); plan = it } }, kind = kind)

    init {
        if (fetch) runBlocking { tick.repo.calendars.refresh() }
    }
}
