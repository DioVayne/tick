package nl.detussenpartij.tick.screenshots

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import java.net.URI
import java.net.URLDecoder

/**
 * A Tick whose tasks have everything a task row can show, once each: to lay the row next to that of the web app. The
 * same answers can be given to the web app itself ([tasks] and [lists] are written next to the screenshots, as
 * `rows-<language>.json`). Names of people: Sam, Alex and Sanne only.
 */
internal class RowServer(private val inner: HttpTransport, private val lang: String) : HttpTransport {
    override fun send(request: HttpRequest): HttpResponse {
        val uri = URI(request.url)
        val query = uri.rawQuery.orEmpty()
        return when {
            request.method == "GET" && uri.rawPath == "/api/tasks" -> {
                val q = query.split('&').firstOrNull { it.startsWith("q=") }?.let { URLDecoder.decode(it.drop(2), "UTF-8").lowercase() }
                val found = when {
                    "deleted=1" in query -> emptyList()
                    "shared_done" in query -> tasks(lang).filter { it.flag("done") == true && it.text("shared_list") != null }
                    else -> tasks(lang).filter { (it.flag("done") == true) == ("done=1" in query) }
                }.filter { q == null || q in (it.text("title") + it.text("description")).lowercase() }
                HttpResponse(200, JsonArray(found).toString())
            }
            request.method == "GET" && uri.rawPath == "/api/shares/people" -> HttpResponse(200, JsonArray(listOf(person("u2", "Alex"), person("u3", "Sanne"))).toString())
            request.method == "GET" && uri.rawPath == "/api/lists" -> HttpResponse(200, lists(lang).toString())
            request.method == "GET" && uri.rawPath == "/config.js" ->
                HttpResponse(200, """export default {"timeZone":"Europe/Amsterdam","userId":"u1","userName":"Sam","attachments":true,"maxUploadMb":25,"aiDuration":true};""" + "\n")
            else -> inner.send(request)
        }
    }

    companion object {
        private fun person(id: String, name: String) = buildJsonObject { put("id", id); put("name", name) }
        private fun member(id: String, name: String, status: String = "accepted") = buildJsonObject { put("share_id", "s-$id"); put("user_id", id); put("name", name); put("status", status) }

        /** How long the tasks take, estimated or chosen; the others take the standard half hour. */
        private val lengths = mapOf("trip" to (90 to "ai"), "trip1" to (10 to "ai"), "trip3" to (5 to "user"), "bill" to (5 to "ai"), "call" to (15 to "ai"), "plants" to (10 to "user"), "report" to (60 to "ai"), "dentist" to (10 to "ai"))

        fun lists(lang: String): JsonArray = buildJsonArray {
            for (name in listOf("Inbox") + if (lang == "nl") listOf("Thuis", "Werk", "Boodschappen") else listOf("Home", "Work", "Groceries")) {
                add(buildJsonObject {
                    put("id", "list-$name"); put("name", name); put("open", 0)
                    if (name == "Boodschappen" || name == "Groceries") put("shared", buildJsonObject {
                        put("id", "sl1"); put("mine", true); put("owner", person("u1", "Sam"))
                        put("members", JsonArray(listOf(member("u2", "Alex")))); put("notify_done", false)
                    })
                })
            }
        }

        fun tasks(lang: String): List<JsonObject> {
            val nl = lang == "nl"
            fun t(en: String, dutch: String) = if (nl) dutch else en
            val home = t("Home", "Thuis")
            val work = t("Work", "Werk")
            val shop = t("Groceries", "Boodschappen")
            val yes = JsonPrimitive(true)
            var position = 0
            fun task(id: String, title: String, list: String = Task.INBOX, note: String = "", vararg more: Pair<String, JsonElement>) = buildJsonObject {
                put("id", id); put("user_id", "u1"); put("title", title); put("description", note); put("list", list); put("parent_id", JsonNull)
                put("position", ++position); put("remind_at", JsonNull); put("notified", false); put("done", false); put("done_at", JsonNull); put("pinned", false)
                put("deleted_at", JsonNull); put("location", JsonNull); put("location_notified", false); put("repeat", JsonNull)
                put("created_at", "2030-01-08T09:00:00.000Z"); put("updated_at", "2030-01-08T09:00:00.000Z")
                lengths[id]?.let { (minutes, by) -> put("duration_min", minutes); put("duration_source", by) }
                if (list == shop) { put("shared_list", "sl1"); put("claimed_by", JsonNull); put("done_by", JsonNull) }
                for ((k, v) in more) put(k, v)
            }
            fun at(iso: String) = "remind_at" to JsonPrimitive(iso)
            fun under(id: String) = "parent_id" to JsonPrimitive(id)
            fun place(name: String, more: Int = 0) = "location" to buildJsonObject {
                put("name", name); put("lat", 52.09); put("lng", 5.12); put("radius", 150); put("trigger", "enter")
                if (more > 0) put("more", JsonArray((1..more).map { buildJsonObject { put("name", "$name $it"); put("lat", 52.1); put("lng", 5.2); put("radius", 150); put("trigger", "enter") } }))
            }
            fun files(n: Int) = "attachments" to JsonArray((1..n).map { buildJsonObject { put("id", "f$position$it"); put("name", "scan $it.pdf"); put("mime", "application/pdf"); put("size", 180_000) } })
            fun share(mine: Boolean, vararg members: JsonObject) = "share" to buildJsonObject {
                put("owner", if (mine) person("u1", "Sam") else person("u3", "Sanne")); put("mine", mine); put("members", JsonArray(members.toList()))
            }
            val weekly = "repeat" to buildJsonObject { put("rule", "FREQ=WEEKLY"); put("start", "2030-01-02T17:00:00.000Z"); put("at", "2030-01-09T17:00:00.000Z") }
            fun doneAt(iso: String) = arrayOf("done" to yes, "done_at" to JsonPrimitive(iso))
            return listOf(
                task("trip", t("Prepare the trip", "Reis voorbereiden"), home, t("The passports are in the drawer\nTickets on the phone", "De paspoorten liggen in de la\nKaartjes op de telefoon"), at("2030-01-12T08:00:00.000Z"), "pinned" to yes, "sub_done" to JsonPrimitive(1)),
                task("trip1", t("Find the suitcases", "Koffers zoeken"), home, "", under("trip")),
                task("trip2", t("Ask Sanne to look after the cat, the plants and the letterbox while we are away", "Sanne vragen of ze op de kat, de planten en de brievenbus let als we weg zijn"), home, "", under("trip"), at("2030-01-10T17:00:00.000Z")),
                task("trip3", t("Order euros", "Reisverzekering nakijken"), home, "", under("trip")),
                task("bill", t("Pay the energy bill", "Energierekening betalen"), Task.INBOX, "", at("2030-01-07T08:00:00.000Z"), "notified" to yes),
                task("call", t("Call Sanne", "Sanne bellen"), home, t("**About** the weekend", "**Over** het weekend"), at("2030-01-09T08:30:00.000Z"), "notified" to yes),
                task("plants", t("Water the plants", "Planten water geven"), home, "", at("2030-01-09T17:00:00.000Z"), weekly),
                task("parcel", t("Pick up the parcel", "Pakket ophalen"), Task.INBOX, "", place(t("Post office", "Postkantoor"), 2)),
                task("keys", t("Hand over the keys", "Sleutels afgeven"), work, "", at("2030-01-09T09:00:00.000Z"), place(t("Station", "Station")), "conditions" to JsonPrimitive("all"), "cond_wait" to yes),
                task("laundry", t("Hang out the washing", "Was ophangen"), home, "", "ha_wait" to yes),
                task("report", t("Read the quarterly report: figures, summary and the slides for the meeting on Monday", "Kwartaalrapport lezen: cijfers, samenvatting en de dia's voor het overleg van maandag"), work, t("- [ ] Check the figures of December with Alex before the meeting starts", "- [ ] Cijfers van december met Alex nakijken voordat het overleg begint"), files(3)),
                task("gift", t("Present for Mum", "Cadeau voor moeder"), Task.INBOX, "", share(true, member("u2", "Alex"))),
                task("party", t("Hang up the garlands", "Slingers ophangen"), home, "", share(true, member("u3", "Sanne", "pending"))),
                task("walk", t("Walk every day", "Elke dag wandelen"), Task.INBOX, "", "copies" to buildJsonObject {
                    put("members", buildJsonArray {
                        add(buildJsonObject { put("name", "Alex"); put("done", false); put("done_at", JsonNull); put("progress", 0.4) })
                        add(buildJsonObject { put("name", "Sanne"); put("done", true); put("done_at", "2030-01-09T07:00:00.000Z"); put("progress", JsonNull) })
                    })
                    put("pending", JsonArray(emptyList())); put("self", buildJsonObject { put("total", 0) })
                }),
                task("milk", t("Milk", "Melk"), shop),
                task("bread", t("Bread", "Brood"), shop, t("Wholemeal, cut", "Volkoren, gesneden"), "claimed_by" to person("u1", "Sam")),
                task("cake", t("Cake", "Taart"), shop, "", "claimed_by" to person("u2", "Alex")),
                task("dentist", t("Make an appointment with the dentist", "Afspraak maken bij de tandarts"), home, t("Ask about the bill", "Naar de rekening vragen"), *doneAt("2030-01-09T09:05:00.000Z")),
                task("holiday", t("Book the holiday", "Vakantie boeken"), home, "", *doneAt("2030-01-06T19:30:00.000Z"), files(1)),
                task("holiday1", t("Compare the train tickets", "Treinkaartjes vergelijken"), home, "", under("holiday"), *doneAt("2030-01-06T19:30:00.000Z")),
            )
        }
    }
}
