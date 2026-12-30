package nl.detussenpartij.tick

import android.os.Build
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The linked calendars of a Tick as `src/calendar.ts` keeps them: what a phone sends is of the key it sends with, and
 * the app's own key may only remove the calendar of another device that is silent (`dropSilentPhoneFeed`).
 */
class CalendarTick(var clock: () -> Long) {
    class Feed(val id: String, val key: String?, val cal: String, var name: String, val device: String?, val host: String, val created: Long, var ok: Long, var events: JSONArray)

    val feeds = ArrayList<Feed>()

    /** What was asked, as `PUT`, `DELETE f1`, `POST refresh`, `GET events`. */
    val asked = ArrayList<String>()

    /** Called when a request came in, before it is answered: something else happens in between. */
    var before: (String) -> Unit = {}

    private var ids = 0

    /** Another device (or an address, with [host]) has this calendar in Tick, last heard [ago] ms ago. */
    fun link(name: String, events: List<Triple<String, Long, Long>>, key: String? = "old-app", device: String? = "Phone", host: String = "", ago: Long = 0, id: String = "f${++ids}"): Feed {
        val list = JSONArray()
        for ((title, start, end) in events) list.put(JSONObject().put("title", title).put("start", start).put("end", end).put("allDay", false).put("free", false))
        return Feed(id, key, "x$id", name, device, host, clock() - maxOf(ago, 40 * DAY), clock() - ago, list).also { feeds += it }
    }

    fun answer(r: HttpRequest): HttpResponse? {
        val path = URI(r.url).rawPath
        if (!path.startsWith("/api/calendar/")) return null
        val rest = path.removePrefix("/api/calendar/")
        val what = if (r.method == "DELETE") "DELETE ${rest.removePrefix("feeds/")}" else if (r.method == "PUT") "PUT" else "${r.method} $rest"
        synchronized(asked) { asked += what }
        before(what)
        return when {
            what == "PUT" -> put(JSONObject(r.body!!))
            r.method == "DELETE" -> delete(rest.removePrefix("feeds/"))
            what == "POST refresh" -> ok(body().put("list", JSONArray(feeds.map(::listed))))
            what == "GET events" -> ok(body())
            else -> null
        }
    }

    private fun put(body: JSONObject): HttpResponse {
        val sent = body.getJSONArray("calendars").let { a -> (0 until a.length()).map(a::getJSONObject) }
        val select = body.optBoolean("select")
        if (select) feeds.removeAll { f -> f.key == ME && sent.none { it.getString("id") == f.cal } }
        for (cal in sent) {
            val had = feeds.firstOrNull { it.key == ME && it.cal == cal.getString("id") }
            if (had != null) {
                had.ok = clock()
                had.events = cal.getJSONArray("events")
            } else if (select) feeds += Feed("mine${++ids}", ME, cal.getString("id"), cal.getString("name"), body.getString("device"), "", clock(), clock(), cal.getJSONArray("events"))
        }
        return ok(JSONObject().put("feeds", JSONArray(feeds.filter { it.key == ME }.map { JSONObject().put("id", it.id).put("cal", it.cal) })))
    }

    private fun delete(id: String): HttpResponse {
        val feed = feeds.firstOrNull { it.id == id } ?: return no(404, "err.not_found")
        return when {
            feed.key == null -> no(403, "err.forbidden")
            feed.key == ME -> no(409, "err.calendar_this_phone")
            feeds.any { it.key == feed.key && maxOf(it.ok, it.created) > clock() - SILENT } -> no(409, "err.calendar_phone_active")
            else -> {
                feeds -= feed
                ok(JSONObject().put("ok", true))
            }
        }
    }

    private fun iso(ms: Long) = Instant.ofEpochMilli(ms).toString()

    private fun body(): JSONObject {
        val events = feeds.flatMap { f ->
            (0 until f.events.length()).map(f.events::getJSONObject).map { e ->
                fun at(name: String) = if (e.getBoolean("allDay")) iso(LocalDate.parse(e.getString(name)).atStartOfDay(ZoneId.of("Europe/Amsterdam")).toInstant().toEpochMilli()) else iso(e.getLong(name))
                JSONObject().put("feed", f.id).put("title", e.getString("title")).put("start", at("start")).put("end", at("end")).put("allDay", e.getBoolean("allDay")).put("free", e.getBoolean("free"))
            }
        }.sortedBy { it.getString("start") }
        return JSONObject().put("feeds", JSONArray(feeds.map { JSONObject().put("id", it.id).put("name", it.name) })).put("events", JSONArray(events)).put("freeTitles", JSONArray())
    }

    private fun listed(f: Feed) = JSONObject().put("id", f.id).put("name", f.name).put("host", f.host).put("created_at", iso(f.created)).put("fetched_at", iso(f.ok))
        .put("status", "ok").put("error", JSONObject.NULL).put("events", f.events.length()).put("color", JSONObject.NULL).put("info", false)
        .put("source", if (f.key != null) "phone" else "ical").put("device", f.device ?: JSONObject.NULL).put("ok_at", iso(f.ok))

    private fun ok(body: JSONObject) = HttpResponse(200, body.toString())

    private fun no(status: Int, key: String) = HttpResponse(status, """{"error":"no","key":"$key","vars":{}}""")

    companion object {
        /** The key this phone sends with. */
        const val ME = "me"

        /** The name of this phone, as the server gets it. */
        val HERE: String get() = DeviceStatus.deviceName(Build.MANUFACTURER, Build.MODEL)
        const val DAY = 86_400_000L
        const val SILENT = 49 * 3_600_000L
    }
}
