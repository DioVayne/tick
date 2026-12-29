package nl.detussenpartij.tick.feature.later

import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.StoreTx
import nl.detussenpartij.tick.screenshots.SampleServer

/**
 * The made-up Tick with all three things that are calls of their own after a new task: people (src/shares.ts), Home
 * Assistant triggers (src/hatrigger.ts) and files (src/attachments.ts), each doing with a repeat what the real server
 * does with it.
 */
internal class LaterServer(val inner: SampleServer) : HttpTransport {
    class Share(val task: String, val person: String, val mode: String)
    class Stored(val id: String, val task: String, val name: String, val size: Int, val bytes: ByteArray = ByteArray(size))

    val shares = ArrayList<Share>()
    val links = LinkedHashMap<String, List<String>>()
    val files = ArrayList<Stored>()

    /** The keys the files came with, in order. */
    val keys = ArrayList<String?>()

    /** A server that knows them: a file that is there already is not stored again. */
    var knowsKeys = false
    private val byKey = HashMap<String, Stored>()

    /** Every change it was asked for besides those of tasks, as "POST /api/shares". */
    val asked = ArrayList<String>()

    /** An answer that goes before its own, for a request that is not to work. */
    @Volatile var refuse: (HttpRequest) -> HttpResponse? = { null }

    /** The triggers that exist. */
    var triggers = listOf("t1" to "Sam comes home", "t2" to "The door opens")

    /** Lists that are shared, with who is in them besides Sam. */
    val sharedLists = HashMap<String, List<String>>()

    private val people = listOf("u2" to "Alex", "u3" to "Sanne")
    private fun ok(body: String, status: Int = 200) = HttpResponse(status, body)
    fun refusal(status: Int, key: String) = HttpResponse(status, """{"error":"$key","key":"$key","vars":{}}""")

    @Synchronized
    override fun send(request: HttpRequest): HttpResponse {
        if (inner.offline) throw IOException("no network")
        val uri = URI(request.url)
        val path = uri.rawPath
        val query = uri.rawQuery.orEmpty().split('&').filter { '=' in it }.associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        val get = request.method == "GET"
        val own = path.startsWith("/api/shares") || path.startsWith("/api/hatrigger") || path.endsWith("/attachments")
        if (own && !get) asked += "${request.method} $path"
        if (path.endsWith("/attachments") && !get) keys += query["key"]
        refuse(request)?.let { return it }
        val body by lazy { TickJson.parseToJsonElement(request.body ?: "{}") as JsonObject }
        return when {
            get && path == "/config.js" -> ok("""export default {"timeZone":"Europe/Amsterdam","userId":"u1","userName":"Sam","attachments":true,"maxUploadMb":10};""" + "\n")
            get && path == "/api/shares/people" -> ok(buildJsonArray { people.forEach { (id, name) -> add(buildJsonObject { put("id", id); put("name", name) }) } }.toString())
            get && (path == "/api/shares/incoming" || path == "/api/shared-lists/incoming") -> ok("[]")
            get && path == "/api/hatrigger" -> ok(buildJsonObject {
                put("triggers", buildJsonArray { triggers.forEach { (id, name) -> add(buildJsonObject { put("id", id); put("name", name) }) } })
                put("tasks", JsonObject(links.mapValues { (_, ids) -> link(ids) }))
            }.toString())
            request.method == "PUT" && path.startsWith("/api/hatrigger/tasks/") -> {
                val id = path.substringAfterLast('/')
                if (!knows(id)) return refusal(404, "err.not_found")
                // What it does not know it leaves out, without a word.
                val ids = (body["ids"] as JsonArray).map { (it as JsonPrimitive).content }.filter { want -> triggers.any { it.first == want } }
                if (ids.isEmpty()) links.remove(id) else links[id] = ids
                ok(buildJsonObject { put("link", if (ids.isEmpty()) JsonNull else link(ids)) }.toString())
            }
            request.method == "POST" && path == "/api/shares" -> {
                val task = body.text("task_id")!!
                if (!knows(task)) return refusal(404, "err.not_found")
                val person = people.firstOrNull { it.first == body.text("to_user") || it.second.equals(body.text("to"), ignoreCase = true) } ?: return refusal(404, "err.share_user_unknown")
                val mode = body.text("mode")!!
                if (mode == "shared" && list(task) in sharedLists) return refusal(400, "err.share_in_shared_list")
                if (shares.any { it.task == task && it.person == person.first }) return refusal(409, "err.share_exists")
                shares += Share(task, person.first, mode)
                ok("""{"ok":true}""", 201)
            }
            request.method == "POST" && path.endsWith("/attachments") -> {
                val task = path.removePrefix("/api/tasks/").substringBefore('/')
                if (!knows(task)) return refusal(404, "err.not_found")
                val key = "$task ${query["key"]}"
                if (knowsKeys) byKey[key]?.takeIf { it in files }?.let { return ok(meta(it).toString()) }
                val file = Stored("att-${files.size + 1}", task, query.getValue("name").substringAfterLast('/'), request.file!!.length().toInt(), request.file!!.readBytes())
                files += file
                byKey[key] = file
                ok(meta(file).toString(), 201)
            }
            get && path.startsWith("/api/attachments/") -> files.firstOrNull { it.id == path.substringAfterLast('/') }?.let { HttpResponse(200, "", bytes = it.bytes) } ?: refusal(404, "err.not_found")
            get && path == "/api/tasks" -> {
                val res = inner.send(request)
                val list = (if (res.status == 200) TickJson.parseToJsonElement(res.body) as? JsonArray else null) ?: return res
                ok(JsonArray(list.map { decorate(it as JsonObject) }).toString())
            }
            get && path == "/api/lists" -> {
                val list = TickJson.parseToJsonElement(inner.send(request).body) as JsonArray
                ok(JsonArray(list.map { el ->
                    val o = el as JsonObject
                    val members = sharedLists[o.text("name")] ?: return@map o
                    JsonObject(o + ("shared" to buildJsonObject {
                        put("id", "sl-" + o.text("name"))
                        put("mine", true)
                        put("owner", buildJsonObject { put("id", "u1"); put("name", "Sam") })
                        put("members", JsonArray(members.map { id -> buildJsonObject { put("user_id", id); put("name", people.first { it.first == id }.second); put("status", "accepted") } }))
                    }))
                }).toString())
            }
            else -> inner.send(request)
        }
    }

    private fun link(ids: List<String>) = buildJsonObject {
        put("ids", JsonArray(ids.map(::JsonPrimitive)))
        put("fired", JsonNull)
        put("rep", JsonNull)
        put("by", JsonNull)
    }

    private fun task(id: String): JsonObject? = listOf("done=0", "done=1").firstNotNullOfOrNull { q ->
        (TickJson.parseToJsonElement(inner.send(HttpRequest("GET", "https://tick.example.com/api/tasks?$q")).body) as JsonArray).firstOrNull { (it as JsonObject).text("id") == id } as JsonObject?
    }

    private fun knows(id: String) = task(id) != null
    private fun list(id: String): String? = task(id)?.text("list")

    private fun meta(f: Stored) = buildJsonObject {
        put("id", f.id)
        put("name", f.name)
        put("mime", "text/plain")
        put("size", f.size)
        put("created_at", "2030-01-09T10:15:00.000Z")
        put("user_id", "u1")
    }

    private fun decorate(o: JsonObject): JsonObject {
        val id = o.text("id")
        fun name(of: Share) = people.first { it.first == of.person }.second
        val more = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
        more["attachments"] = JsonArray(files.filter { it.task == id }.map(::meta))
        val mine = shares.filter { it.task == id }
        mine.filter { it.mode == "shared" }.takeIf { it.isNotEmpty() }?.let { on ->
            more["share"] = buildJsonObject {
                put("owner", buildJsonObject { put("id", "u1"); put("name", "Sam") })
                put("mine", true)
                put("members", JsonArray(on.map { buildJsonObject { put("share_id", "s-" + it.person); put("user_id", it.person); put("name", name(it)); put("status", "pending") } }))
            }
        }
        mine.filter { it.mode == "copy" }.takeIf { it.isNotEmpty() }?.let { sent ->
            more["copies"] = buildJsonObject {
                put("members", JsonArray(emptyList()))
                put("pending", JsonArray(sent.map { buildJsonObject { put("name", name(it)) } }))
                put("self", buildJsonObject { put("total", 0) })
            }
        }
        return JsonObject(o + more)
    }
}

/**
 * One run of the app, ended by Android (or by hand) in the middle of something: from that moment nothing of it reaches
 * the server or the phone's store any more. What the store has by then is what the next run finds.
 */
internal class Life(private val server: HttpTransport) : HttpTransport {
    @Volatile var over = false

    /** The run ends with this request: before the server has it. */
    @Volatile var endsBefore: (HttpRequest) -> Boolean = { false }

    /** The run ends with this request: the server did it, and the phone never hears so. */
    @Volatile var endsAfter: (HttpRequest) -> Boolean = { false }

    /** The run ends when it has written this often to the phone's store, counted from when this is set. */
    @Volatile var writesLeft = Int.MAX_VALUE

    override fun send(request: HttpRequest): HttpResponse {
        if (over || endsBefore(request)) end()
        val answer = server.send(request)
        if (endsAfter(request)) end()
        return answer
    }

    private fun end(): Nothing {
        over = true
        throw IOException("the app was ended")
    }

    fun store(inner: LocalStore): LocalStore = object : LocalStore by inner {
        override suspend fun <T> write(mark: SessionMark, block: (StoreTx) -> T): T? {
            if (writesLeft <= 0) over = true
            if (over) return null
            if (writesLeft != Int.MAX_VALUE) writesLeft--
            return inner.write(mark, block)
        }
    }
}
