package nl.detussenpartij.tick.core.testing

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.account.Login
import nl.detussenpartij.tick.core.account.MemoryAccountStore
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.feature.Unsent
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.notify.MemoryPushKeyStore
import nl.detussenpartij.tick.core.notify.PushKeyring
import nl.detussenpartij.tick.core.net.Api
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.MemoryStore
import nl.detussenpartij.tick.core.store.StoreTx
import nl.detussenpartij.tick.core.sync.RepeatEngine
import nl.detussenpartij.tick.core.sync.SyncEngine
import nl.detussenpartij.tick.core.sync.SyncState
import java.io.IOException
import java.net.URI
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** A [HttpTransport] a test answers itself; it keeps every request it got. */
class FakeTransport(@Volatile var handler: (HttpRequest) -> HttpResponse = { json("[]") }) : HttpTransport {
    val requests = CopyOnWriteArrayList<HttpRequest>()

    override fun send(request: HttpRequest): HttpResponse {
        requests += request
        return handler(request)
    }

    /** Every request so far as `METHOD /path?query`. */
    fun lines(): List<String> = requests.map { it.line() }

    /** The requests that change something on the server. */
    fun writes(): List<String> = lines().filter { !it.startsWith("GET ") }

    fun clear() = requests.clear()
}

fun HttpRequest.line(): String = URI(url).let { "$method ${it.rawPath}${it.rawQuery?.let { q -> "?$q" }.orEmpty()}" }
fun HttpRequest.json(): JsonObject = TickJson.parseToJsonElement(body ?: "{}") as JsonObject

fun json(body: String, status: Int = 200, headers: Map<String, List<String>> = emptyMap()) = HttpResponse(status, body, headers)

/** An error answer as the server's `HttpError` gives it. */
fun refusal(status: Int, key: String, message: String = "no") = HttpResponse(status, """{"error":"$message","key":"$key","vars":{}}""")

/** A task as the server presents it, with the fields the app reads. */
fun task(id: String, vararg more: Pair<String, JsonElement>): JsonObject = buildJsonObject {
    put("id", id)
    put("user_id", "u1")
    put("title", id)
    put("description", "")
    put("list", "Inbox")
    put("parent_id", JsonNull)
    put("position", 0)
    put("remind_at", JsonNull)
    put("notified", false)
    put("done", false)
    put("done_at", JsonNull)
    put("pinned", false)
    put("deleted_at", JsonNull)
    put("location", JsonNull)
    put("location_notified", false)
    put("repeat", JsonNull)
    for ((k, v) in more) put(k, v)
}

fun JsonObject.asTask(): Task = Task.fromJson(this)!!
fun str(value: String) = JsonPrimitive(value)
fun num(value: Number) = JsonPrimitive(value)
fun bool(value: Boolean) = JsonPrimitive(value)

/** A fixed id per number, shaped like the UUIDs the server wants. */
fun uuid(n: Int): String = "00000000-0000-4000-8000-%012d".format(n)

/** Every seven days from the start: enough of a rhythm to test what a tick does. `ONCE` has no next time. */
val WEEKLY = RepeatEngine { rule, start, afterMs, _ ->
    if (rule == "ONCE") return@RepeatEngine null
    val week = 7 * 24 * 60 * 60_000L
    var at = Instant.parse(start).toEpochMilli()
    while (at <= afterMs) at += week
    IsoTime.format(at)
}

/**
 * A small Tick server in memory: the endpoints the data layer uses, behaving as `src/index.ts` does for the plain
 * cases (create with a client id is idempotent, a tick takes open subtasks along, the trash keeps a moment). A test
 * switches it [offline] or puts its own answer in front with [intercept].
 */
class MiniTick(private val clock: () -> Long) : (HttpRequest) -> HttpResponse {
    val tasks = LinkedHashMap<String, JsonObject>()
    var token = "tick_test"

    /** Lists the server keeps although no task is in them. */
    val lists = LinkedHashSet<String>()

    /** The fixed id of every list that was ever named (`list_ids`); a rename keeps it, a list that goes loses it. */
    private val ids = LinkedHashMap<String, String>()

    /** Names of lists that are shared with others: a task whose list is gone never lands in one by its name. */
    val shared = HashSet<String>()

    /** This Tick takes the ids of lists and of what was seen (`listIds`, `seenIds`), as src/index.ts does now. */
    fun withPoints() {
        config = config.dropLast(1) + ",\"listIds\":true,\"seenIds\":true}"
    }

    private val points get() = "listIds" in config
    fun idOf(name: String): String = ids.getOrPut(name) { "list-$name" }

    /** Somebody renames a list elsewhere. */
    fun rename(from: String, to: String) {
        for (t in tasks.values.toList()) if (t.text("list") == from) set(t, "list" to str(to))
        if (lists.remove(from)) lists += to
        val id = idOf(from)
        ids -= from
        ids.getOrPut(to) { id }
    }

    /** Somebody deletes a list elsewhere, its tasks go to Inbox. */
    fun drop(name: String) {
        for (t in tasks.values.toList()) if (t.text("list") == name) set(t, "list" to str("Inbox"))
        lists -= name
        ids[name] = "again-$name" // a list that gets this name again is another one
    }

    /** `resolveList` in src/listref.ts: the name the list has now, or null when an id was sent that is nobody's. */
    private fun listOf(name: String, id: String?): String? =
        if (!points || id == null || name == "Inbox") name else ids.entries.firstOrNull { it.value == id }?.key

    // The list of a task in [body]: null when the server refuses it (409).
    private fun target(body: JsonObject): String? {
        val name = body.text("list") ?: return "Inbox"
        return listOf(name, body.text("list_id")) ?: name.takeIf { it !in shared }
    }

    // `ids` in the body, or null for everything.
    private fun seen(body: JsonObject): Set<String>? = if (!points) null else (body["ids"] as? JsonArray)?.map { (it as JsonPrimitive).content }?.toSet()

    @Volatile var offline = false

    /** Return an answer to take a request over, or null to let the server handle it. */
    @Volatile var intercept: (HttpRequest) -> HttpResponse? = { null }
    var timeZone = "Europe/Amsterdam"
    var config = """{"vapidPublicKey":"x","testFeatures":["condall"],"voiceTasks":true,"makeSmaller":false}"""

    /**
     * The rhythm of repeating tasks: a tick moves such a task on and an undo turns that step back, as `rollAllowed` and
     * `rollRepeat` in src/index.ts. Null: a tick simply finishes the task.
     */
    var repeat: RepeatEngine? = null

    // `repeat_prev`: the last step of a repeating task, with the id of the tick that made it.
    private class Prev(val action: String?, val next: String, val task: JsonObject, val kids: List<JsonObject>)

    private val prev = HashMap<String, Prev>()

    fun put(vararg task: JsonObject) = task.forEach { tasks[it.text("id")!!] = it }
    fun title(id: String): String? = tasks[id]?.text("title")

    @Synchronized
    override fun invoke(r: HttpRequest): HttpResponse {
        if (offline) throw IOException("no network")
        intercept(r)?.let { return it }
        val uri = URI(r.url)
        val path = uri.rawPath
        val query = uri.rawQuery.orEmpty()
        if (path == "/api/hello") return json("""{"app":"tick"}""")
        if (r.headers["Authorization"] != "Bearer $token") return refusal(401, "err.unauthorized")
        if (r.line() == "DELETE /api/keys/self") {
            token = "tick_ended"
            return json("""{"ok":true}""")
        }
        val id = path.removePrefix("/api/tasks/").substringBefore('/')
        val params = query.split('&').filter { '=' in it }.associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        return when {
            // The trash: the newest first.
            r.method == "GET" && path == "/api/tasks" && "deleted=1" in query ->
                json(JsonArray(tasks.values.filter { it.deleted() }.sortedByDescending { it.text("deleted_at") }.take(params["limit"]?.toInt() ?: 100)).toString())
            // Searching the done tasks: title or notes, capitals aside, a page at a time.
            r.method == "GET" && path == "/api/tasks" && "done=1" in query && "q" in params -> {
                val q = params.getValue("q").lowercase()
                val hits = tasks.values.filter { it.flag("done") == true && !it.deleted() }
                    .filter { q in it.text("title").orEmpty().lowercase() || q in it.text("description").orEmpty().lowercase() }
                    .filter { params["list"] == null || it.text("list") == params["list"] }
                    .sortedByDescending { it.text("done_at") }
                json(JsonArray(hits.drop(params["offset"]?.toInt() ?: 0).take(params["limit"]?.toInt() ?: 100)).toString())
            }
            // The done tasks of one list, a page at a time.
            r.method == "GET" && path == "/api/tasks" && "done=1" in query && "list" in params -> {
                val all = tasks.values.filter { it.flag("done") == true && !it.deleted() && it.text("list") == params["list"] }.sortedByDescending { it.text("done_at") }
                json(JsonArray(all.drop(params["offset"]?.toInt() ?: 0).take(params["limit"]?.toInt() ?: 100)).toString())
            }
            r.method == "POST" && path == "/api/lists" -> {
                val name = r.json().text("name") ?: return refusal(400, "err.name_text")
                val asked = r.json().text("id")
                if (points && asked != null && !Regex("[0-9a-f]{12}").matches(asked)) return refusal(400, "err.invalid_list_id")
                val known = ids.entries.firstOrNull { points && it.value == asked }?.key ?: name
                if (points && asked != null) ids.putIfAbsent(known, asked)
                lists += known
                if (points) json("""{"name":"$known","id":"${idOf(known)}"}""", 201) else json("""{"name":"x"}""", 201)
            }
            r.method == "POST" && path == "/api/lists/rename" -> {
                val from = listOf(r.json().text("from")!!, r.json().text("id")) ?: return refusal(404, "err.list_unknown")
                val to = r.json().text("to")!!
                if (from == "Inbox") return refusal(400, "err.inbox_rename")
                if (from != to) rename(from, to)
                json("""{"moved":1}""")
            }
            r.method == "POST" && path == "/api/lists/delete" -> {
                val name = listOf(r.json().text("name")!!, r.json().text("id")) ?: return json("""{"moved":0,"already":true}""")
                if (name == "Inbox") return refusal(400, "err.inbox_delete")
                val mine = tasks.values.filter { it.text("list") == name }
                when (r.json().text("tasks")) {
                    "inbox" -> mine.forEach { set(it, "list" to str("Inbox")) }
                    "delete" -> mine.filter { !it.deleted() }.forEach { set(it, "deleted_at" to str(IsoTime.format(clock()))) }
                    else -> return refusal(400, "err.tasks_option")
                }
                lists -= name
                ids -= name
                json("""{"moved":${mine.size}}""")
            }
            r.method == "POST" && path == "/api/lists/clear-done" -> {
                val name = listOf(r.json().text("name")!!, r.json().text("id")) ?: return refusal(404, "err.list_unknown")
                val seen = seen(r.json())
                if (seen != null && seen.size > 1000) return refusal(400, "err.invalid_ids")
                val gone = tasks.values.filter { (seen == null || it.text("id") in seen) && it.text("list") == name && it.flag("done") == true && !it.deleted() && it.text("parent_id") == null }
                for (t in gone) for (x in listOf(t) + kids(t.text("id")!!)) set(x, "deleted_at" to str(IsoTime.format(clock())))
                json("""{"deleted":${gone.size}}""")
            }
            r.method == "POST" && path == "/api/trash/empty" -> {
                val seen = seen(r.json())
                if (seen != null && seen.size > 1000) return refusal(400, "err.invalid_ids")
                val gone = tasks.values.filter { it.deleted() && (seen == null || it.text("id") in seen || it.text("parent_id") in seen) }.map { it.text("id")!! }
                gone.forEach(tasks::remove)
                json("""{"deleted":${gone.size}}""")
            }
            r.method == "DELETE" && path.startsWith("/api/tasks/") && "purge=1" in query -> {
                tasks[id]?.takeIf { it.deleted() } ?: return refusal(404, "err.not_found")
                (kids(id).map { it.text("id")!! } + id).forEach(tasks::remove)
                json("""{"ok":true}""")
            }
            r.method == "GET" && path == "/api/tasks" && "done=1" in query -> list { it.flag("done") == true && !it.deleted() }
            r.method == "GET" && path == "/api/tasks" -> list { it.flag("done") != true && !it.deleted() }
            r.method == "GET" && path == "/api/lists" -> json(JsonArray((tasks.values.filter { !it.deleted() }.map { it.text("list")!! } + lists).distinct().map { name ->
                buildJsonObject {
                    put("name", name)
                    put("id", idOf(name))
                    put("open", tasks.values.count { it.text("list") == name && it.flag("done") != true && !it.deleted() })
                }
            }).toString())
            r.method == "GET" && path == "/api/config" -> json(config)
            r.method == "GET" && path == "/config.js" -> json("""export default {"timeZone":"$timeZone","userId":"u1","userName":"Sam","calendarFeeds":true};""" + "\n")
            r.method == "POST" && path == "/api/tasks" -> create(r.json())
            r.method == "PATCH" && path.startsWith("/api/tasks/") -> patch(id, r.json())
            r.method == "DELETE" && path.startsWith("/api/tasks/") -> {
                val t = tasks[id]?.takeIf { !it.deleted() } ?: return refusal(404, "err.not_found")
                val stamp = str(IsoTime.format(clock()))
                for (x in listOf(t) + kids(id)) if (!x.deleted()) set(x, "deleted_at" to stamp)
                json("""{"ok":true}""")
            }
            r.method == "POST" && path.endsWith("/restore") -> {
                val t = tasks[id]?.takeIf { it.deleted() } ?: return refusal(404, "err.not_found")
                for (x in listOf(t) + kids(id).filter { it["deleted_at"] == t["deleted_at"] }) set(x, "deleted_at" to JsonNull)
                json("""{"ok":true}""")
            }
            // The help of the AI, with answers made up here (src/makesmaller.ts, src/aimanager.ts, src/ai.ts).
            r.method == "POST" && path.startsWith("/api/makesmaller/tasks/") -> json("""{"steps":["First","Second"],"left":90000,"budget":100000}""")
            r.method == "POST" && path.endsWith("/titles") -> json("""{"titles":["Clearer","Clearest"],"left":90000,"budget":100000}""")
            r.method == "GET" && path == "/api/aimanager" -> json("""{"unclear":["a"],"durations":{},"progress":{"total":1,"done":0,"left":1},"rest":false}""")
            r.method == "POST" && path == "/api/aimanager/sort" -> json("""{"unclear":["a"],"durations":{"a":{"min":10,"source":"ai"}},"progress":{"total":1,"done":1,"left":0},"rest":false}""")
            r.method == "DELETE" && path.startsWith("/api/aimanager/unclear/") -> json("""{"ok":true}""")
            r.method == "GET" && path == "/api/ai/usage" -> json("""{"used":10000,"budget":100000,"reset_at":"2030-01-07T23:00:00.000Z"}""")
            else -> refusal(404, "err.not_found")
        }
    }

    private fun JsonObject.deleted() = (this["deleted_at"] ?: JsonNull) !is JsonNull
    private fun kids(id: String) = tasks.values.filter { it.text("parent_id") == id }
    private fun set(t: JsonObject, vararg fields: Pair<String, JsonElement>) {
        tasks[t.text("id")!!] = JsonObject(tasks.getValue(t.text("id")!!) + fields)
    }

    private fun list(keep: (JsonObject) -> Boolean) = json(
        JsonArray(tasks.values.filter(keep).sortedWith(compareByDescending<JsonObject> { it.flag("pinned") == true }.thenBy { (it["position"] as JsonPrimitive).content.toDouble() })).toString(),
    )

    private fun create(body: JsonObject): HttpResponse {
        val id = body.text("id") ?: return refusal(400, "err.id_uuid")
        tasks[id]?.let { return json(it.toString(), 200) } // the same id again: the task that is there
        val parent = body.text("parent_id")
        if (parent != null && tasks[parent] == null) return refusal(404, "err.parent_not_found")
        val list = target(body) ?: return refusal(409, "err.list_changed")
        val fresh = task(id, "title" to str(body.text("title").orEmpty()), "position" to num(-1000 * (tasks.size + 1)), "source" to str("api"))
        tasks[id] = JsonObject(fresh + body.filterKeys { it != "repeat" && it != "list_id" } + mapOf("list" to str(list.takeIf { "list" in body } ?: parent?.let { tasks[it]?.text("list") } ?: "Inbox")))
        return json(tasks.getValue(id).toString(), 201)
    }

    private fun patch(id: String, body: JsonObject): HttpResponse {
        val t = tasks[id]?.takeIf { !it.deleted() } ?: return refusal(404, "err.not_found")
        val list = target(body) ?: return refusal(409, "err.list_changed")
        val fields = body.filterKeys { it !in setOf("done", "occurrence", "action", "undo", "at", "sent", "claimed", "list_id") } + (if ("list" in body) mapOf("list" to str(list)) else emptyMap())
        set(t, *fields.toList().toTypedArray())
        if ("remind_at" in body) prev.remove(id)
        if (repeat != null && roll(tasks.getValue(id), body)) return json(tasks.getValue(id).toString())
        val done = body.flag("done")
        val now = str(IsoTime.format(clock()))
        if (done == true && t.flag("done") != true) {
            for (x in listOf(t) + kids(id).filter { it.flag("done") != true }) set(x, "done" to bool(true), "done_at" to now)
        } else if (done == false && t.flag("done") == true) {
            // A subtask that is opened again opens its task too.
            val parent = t.text("parent_id")?.let { tasks[it] }?.takeIf { it.flag("done") == true }
            for (x in listOf(t) + kids(id).filter { it["done_at"] == t["done_at"] } + listOfNotNull(parent)) set(x, "done" to bool(false), "done_at" to JsonNull)
        }
        return json(tasks.getValue(id).toString())
    }

    /** A tick or an undo of the open repeating task [t]; false when [body] is something else. */
    private fun roll(t: JsonObject, body: JsonObject): Boolean {
        val id = t.text("id")!!
        val rhythm = t["repeat"] as? JsonObject ?: return kidOfAnotherTime(t, body)
        val done = body.flag("done") ?: return false
        if (t.flag("done") == true) return false
        val at = rhythm.text("at")!!
        val last = prev[id]?.takeIf { it.next == at }
        if (done) {
            if ("occurrence" in body && IsoTime.ms(body.text("occurrence")) != IsoTime.ms(at)) return true
            val from = maxOf(IsoTime.ms(body.text("at")) ?: clock(), IsoTime.ms(at)!!)
            val next = repeat!!.next(rhythm.text("rule")!!, rhythm.text("start")!!, from, java.time.ZoneOffset.UTC) ?: return false
            val kids = kids(id).filter { it.flag("done") == true && !it.deleted() }
            prev[id] = Prev(body.text("action"), next, t, kids)
            set(t, "remind_at" to str(next), "repeat" to JsonObject(rhythm + ("at" to str(next))), "notified" to bool(false))
            for (k in kids) set(k, "done" to bool(false), "done_at" to JsonNull)
        } else if (last != null && ("undo" !in body || last.action == body.text("undo"))) {
            set(t, "remind_at" to last.task.getValue("remind_at"), "repeat" to last.task.getValue("repeat"), "notified" to last.task.getValue("notified"))
            for (k in last.kids) set(k, "done" to bool(true), "done_at" to k.getValue("done_at"))
            prev.remove(id)
        }
        return true
    }

    // `kidOfCurrent`: a subtask ticked for a time its parent has left stays as it is.
    private fun kidOfAnotherTime(t: JsonObject, body: JsonObject): Boolean {
        val at = (t.text("parent_id")?.let { tasks[it] }?.get("repeat") as? JsonObject)?.text("at") ?: return false
        return "done" in body && "occurrence" in body && IsoTime.ms(body.text("occurrence")) != IsoTime.ms(at)
    }
}

/**
 * One answer that is long on its way: the first request that [holds] is taken by the server at once, but what it
 * answered (how things were at that moment) reaches the phone only after [open]. [await] returns once the server has
 * answered. With [Rig] on `Dispatchers.IO`.
 */
class LateAnswer(rig: Rig, private val holds: (HttpRequest) -> Boolean) {
    private val answered = CountDownLatch(1)
    private val go = CountDownLatch(1)
    private val used = AtomicBoolean()

    init {
        val server = rig.transport.handler
        rig.transport.handler = { r ->
            val answer = server(r)
            if (holds(r) && used.compareAndSet(false, true)) {
                answered.countDown()
                check(go.await(20, TimeUnit.SECONDS)) { "nobody let the answer through" }
            }
            answer
        }
    }

    fun await() = check(answered.await(20, TimeUnit.SECONDS)) { "the request never came" }
    fun open() = go.countDown()
}

/**
 * Stops one kind of request in its tracks, so a test decides what happens meanwhile: [await] returns once the request
 * is there, [open] lets it (and every later one) go on. With [Rig] on `Dispatchers.IO`.
 */
class Gate(rig: Rig, private val holds: (HttpRequest) -> Boolean) {
    private val arrived = CountDownLatch(1)
    private val go = CountDownLatch(1)

    init {
        val server = rig.transport.handler
        rig.transport.handler = { r ->
            if (holds(r)) {
                arrived.countDown()
                check(go.await(20, TimeUnit.SECONDS)) { "nobody opened the gate" }
            }
            server(r)
        }
    }

    fun await() = check(arrived.await(20, TimeUnit.SECONDS)) { "the request never came" }
    fun open() = go.countDown()
}

/** Somebody who is always there: whom a test writes for when it only fills a store. */
val ANYBODY: SessionMark = Sessions(MemoryAccountStore(Rig.ACCOUNT)).current()!!

/** Fills the store as [ANYBODY], whoever is logged in. */
suspend fun <T> LocalStore.write(block: (StoreTx) -> T): T {
    var done: Result<T>? = null
    write(ANYBODY) { tx -> done = Result.success(block(tx)) }
    return done!!.getOrThrow()
}

/** A store whose "disk" can fail: every write throws while [broken]. */
class FlakyStore(private val inner: LocalStore) : LocalStore by inner {
    @Volatile var broken = false

    override suspend fun <T> write(mark: SessionMark, block: (StoreTx) -> T): T? {
        check(!broken) { "disk full" }
        return inner.write(mark, block)
    }
}

/** Everything of the data layer wired to a [MiniTick], with a clock the test moves. Runs on the calling thread, unless [io] says otherwise. */
class Rig(
    account: Account? = ACCOUNT, repeat: RepeatEngine? = null, io: CoroutineDispatcher = Dispatchers.Unconfined,
    /** What an earlier run of the app left on the phone (see [again]). */
    val store: MemoryStore = MemoryStore(),
    firstId: Int = 0,
    wrap: (LocalStore) -> LocalStore = { it },
) {
    var now: Long = Instant.parse("2030-01-07T09:00:00Z").toEpochMilli()
    val server = MiniTick { now }
    val transport = FakeTransport(server)
    val accounts = MemoryAccountStore(account)
    val sessions = Sessions(accounts)
    private val storage = wrap(store)
    val api = Api(transport)
    private var ids = firstId
    private val newId = { uuid(++ids) }
    val engine = SyncEngine(api, sessions, storage, clock = { now }, io = io, newId = newId).also { it.repeatEngine = repeat }
    val accountEvents = ArrayList<Boolean>()

    /** What this phone opens pushes with. */
    val pushKeyStore = MemoryPushKeyStore()
    val pushKeys = PushKeyring(pushKeyStore) { now }

    /** Every time the data of an account went, with whether the same person may come back. */
    val wiped = ArrayList<Boolean>()

    /** How many logins went through. */
    @Volatile var entered = 0

    /** How many stored changes are on their way to the server now. */
    @Volatile var sending = 0

    /** After how many ms the data layer asked for a round of its own. */
    val soon = ArrayList<Long>()

    /** What features keep on this phone that the server does not have, until the data of the account goes. */
    @Volatile var keeps: List<Unsent> = emptyList()
    val repo = TickRepository(
        sessions, storage, engine, Login(api, "Test phone (Tick Next)"),
        scope = CoroutineScope(SupervisorJob() + io), io = io, clock = { now }, newId = newId,
        onAccount = { accountEvents += it },
        onWiped = {
            wiped += it
            if (!it) keeps = emptyList()
        },
        onEntered = { entered++ },
        besides = { keeps },
        soon = { soon += it },
        sending = {
            sending++
            { sending-- }
        },
        pushKeys = pushKeys,
    )

    suspend fun open(): List<Task> = repo.openTasks.first()
    suspend fun done(): List<Task> = repo.recentlyDone.first()
    suspend fun state(): SyncState = repo.syncState.first()
    suspend fun titles(): List<String> = open().map { it.title }

    /** The app was stopped and starts again: the same phone and server, nothing in memory. */
    fun again(repeat: RepeatEngine? = null, io: CoroutineDispatcher = Dispatchers.Unconfined): Rig =
        Rig(repeat = repeat, io = io, store = store, firstId = 100).also {
            it.now = now
            it.transport.handler = server
        }

    companion object {
        val ACCOUNT = Account("https://tick.test", "tick_test", "u1")
    }
}
