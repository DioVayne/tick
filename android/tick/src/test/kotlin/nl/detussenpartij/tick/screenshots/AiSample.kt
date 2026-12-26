package nl.detussenpartij.tick.screenshots

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.text
import java.net.URI

/**
 * The Tick behind [inner] with the AI features on: their switches in `/config.js`, how long the tasks take, and the
 * routes of src/makesmaller.ts, src/aimanager.ts and `GET /api/ai/usage`. The answers of the AI are made up here:
 * nothing goes to an AI service.
 */
internal class AiServer(private val inner: HttpTransport, lang: String = "en") : HttpTransport {
    private val nl = lang == "nl"
    private fun t(en: String, dutch: String) = if (nl) dutch else en

    /** What `/config.js` says is on. */
    @Volatile var flags = setOf("aiDuration", "makeSmaller", "aiManager")

    /** How long a task takes and where that comes from, until the task itself says something else. */
    val lengths: MutableMap<String, Pair<Int, String>> = LinkedHashMap(mapOf("call" to (15 to "ai"), "meeting" to (90 to "ai"), "room" to (5 to "ai"), "bill" to (60 to "user"), "parcel" to (30 to "ai")))

    /** The steps a split gives. */
    @Volatile var steps = listOf(
        t("Write down the names of the guests", "Schrijf de namen van de gasten op"), t("Choose a cake", "Kies een taart"),
        t("Order the cake", "Bestel de taart"), t("Send the invitations", "Verstuur de uitnodigingen"),
    )

    /** The titles the AI thinks of. */
    @Volatile var titles = listOf(t("Order a cake for Sam", "Taart bestellen voor Sam"), t("Send the invitations for Saturday", "Uitnodigingen voor zaterdag versturen"), t("Buy a present for Sam", "Cadeau kopen voor Sam"))

    /** The key every call to the AI is refused with (`err.ai_limit`, `err.ai_failed`), or null. */
    @Volatile var trouble: String? = null

    /** What was used of the budget of 100,000. */
    @Volatile var used = 62_400

    /** The tasks the AI does not understand. */
    val unclear: MutableSet<String> = LinkedHashSet()

    /** What each portion of sorting gives: how long its tasks take. */
    val portions = ArrayDeque<Map<String, Int>>()

    /** The server answers a portion without getting any further. */
    @Volatile var stuck = false

    /** What was asked of the AI routes, as "POST /api/aimanager/sort". */
    val asked: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())

    /** Only what costs budget. */
    fun paid(): List<String> = asked.toList().filter { it.startsWith("POST ") }

    private fun state(durations: Map<String, Int> = emptyMap()) = buildJsonObject {
        val left = portions.sumOf { it.size }
        put("unclear", buildJsonArray { for (id in unclear) add(id) })
        put("durations", buildJsonObject { for ((id, min) in durations) put(id, buildJsonObject { put("min", min); put("source", "ai") }) })
        put("progress", buildJsonObject { put("total", 6); put("done", 6 - left); put("left", left) })
        put("rest", trouble == "err.ai_limit")
    }

    private fun refused(key: String) = HttpResponse(if (key == "err.ai_failed") 502 else 429, """{"error":"The server says no","key":"$key","vars":{}}""")

    private fun answer(name: String, texts: List<String>) = buildJsonObject {
        put(name, buildJsonArray { for (x in texts) add(x) })
        put("left", 100_000 - used)
        put("budget", 100_000)
    }

    @Synchronized
    override fun send(request: HttpRequest): HttpResponse {
        val path = URI(request.url).rawPath
        val query = URI(request.url).rawQuery.orEmpty()
        val ai = path.startsWith("/api/makesmaller/") || path.startsWith("/api/aimanager") || path == "/api/ai/usage"
        if (!ai) {
            val res = inner.send(request)
            if (res.status != 200) return res
            return when {
                path == "/config.js" -> HttpResponse(200, res.body.trimEnd().removeSuffix(";").removeSuffix("}") + flags.joinToString("") { ",\"$it\":true" } + "};\n")
                request.method == "GET" && path == "/api/tasks" && "deleted=1" !in query -> HttpResponse(200, JsonArray((TickJson.parseToJsonElement(res.body) as JsonArray).map(::withLength)).toString())
                else -> res
            }
        }
        // Without a connection these fail as everything else.
        inner.send(HttpRequest("GET", request.url.substringBefore("/api/") + "/api/hello", request.headers))
        asked += request.method + " " + path
        return when {
            path == "/api/ai/usage" -> HttpResponse(200, """{"used":$used,"budget":100000,"reset_at":"2030-01-09T23:00:00.000Z"}""")
            request.method == "GET" && path == "/api/aimanager" -> HttpResponse(200, state().toString())
            request.method == "DELETE" -> {
                unclear -= path.substringAfterLast('/')
                HttpResponse(200, """{"ok":true}""")
            }
            path == "/api/aimanager/sort" -> {
                if (trouble == "err.ai_failed") return refused("err.ai_failed")
                val portion = if (stuck || trouble != null) emptyMap() else portions.removeFirstOrNull().orEmpty()
                for ((id, min) in portion) lengths[id] = min to "ai"
                HttpResponse(200, state(portion).toString())
            }
            trouble != null -> refused(trouble!!)
            path.startsWith("/api/makesmaller/tasks/") -> HttpResponse(200, answer("steps", steps).toString())
            path.endsWith("/titles") -> HttpResponse(200, answer("titles", titles).toString())
            else -> HttpResponse(404, """{"error":"Not found","key":"err.not_found","vars":{}}""")
        }
    }

    private fun withLength(el: kotlinx.serialization.json.JsonElement): JsonObject {
        val o = el as JsonObject
        if ("duration_source" in o) return o
        val (min, source) = lengths[o.text("id")] ?: return JsonObject(o + mapOf("duration_min" to JsonNull, "duration_source" to JsonNull))
        return JsonObject(o + mapOf("duration_min" to JsonPrimitive(min), "duration_source" to JsonPrimitive(source)))
    }
}

/** A [SampleTick] with the AI features on; [setup] is what its server is like before the app asks it anything. */
internal class AiTick(lang: String = "en", store: nl.detussenpartij.tick.core.store.LocalStore = nl.detussenpartij.tick.core.store.MemoryStore(), setup: AiServer.() -> Unit = {}) {
    lateinit var ai: AiServer
        private set

    /** The server of Tidy up under it: when a task was made, which lists it skips. */
    lateinit var plan: PlanServer
        private set
    val tick = SampleTick(lang, wrap = { inner -> plan = PlanServer(inner, lang); AiServer(plan, lang).also { it.setup(); ai = it } }, store = store)
}
