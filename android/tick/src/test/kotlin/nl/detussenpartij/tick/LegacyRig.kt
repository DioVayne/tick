package nl.detussenpartij.tick

import android.app.PendingIntent
import android.os.Looper
import com.google.android.gms.location.ActivityRecognitionClient
import com.google.android.gms.location.GeofencingClient
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.job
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
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.feature.KeepsUnsent
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.Api
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.MemoryStore
import nl.detussenpartij.tick.core.sync.Aftermath
import nl.detussenpartij.tick.core.sync.SyncEngine
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.taskedit.AfterCreates
import nl.detussenpartij.tick.ui.FeatureList
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.IOException
import java.lang.reflect.Proxy
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import kotlin.concurrent.thread

/** A task as the server presents it, with a place when [lat] is given. */
fun serverTask(
    id: String,
    lat: Double? = null,
    lng: Double = 4.9,
    radius: Int = 200,
    trigger: String = "enter",
    place: String = "Work",
    vararg more: Pair<String, JsonElement>,
): JsonObject = buildJsonObject {
    put("id", id)
    put("user_id", "u1")
    put("title", "Task $id")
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
    if (lat == null) put("location", JsonNull) else put("location", buildJsonObject {
        put("name", place)
        put("lat", lat)
        put("lng", lng)
        put("radius", radius)
        put("trigger", trigger)
    })
    put("location_notified", false)
    put("repeat", JsonNull)
    for ((k, v) in more) put(k, v)
}

/**
 * A small Tick server in memory with what the copied classes touch: the open tasks, a new task, a change of a task,
 * the lists and the report of this phone's state. A test switches it [offline], lets every request wait ([hold]), or
 * gives an endpoint the fake has no model of its own answer ([answers]).
 */
class FakeTick : HttpTransport {
    val tasks = LinkedHashMap<String, JsonObject>()
    val requests = CopyOnWriteArrayList<HttpRequest>()

    @Volatile var offline = false

    /** Lists the server has besides those of the tasks (an empty list, a shared one). */
    @Volatile var lists: List<String> = emptyList()

    /** Does this Tick offer calendars (`calendarFeeds` in /config.js)? */
    @Volatile var calendars = false

    /** Does this Tick let the app remove the calendar of a silent device (`calendarUnlink` in /config.js)? */
    @Volatile var unlink = false

    /** The linked calendars of this Tick, for a test in which they come and go ([CalendarTick]); after [answers]. */
    @Volatile var linked: CalendarTick? = null

    /** Answers by `METHOD /path` (without the query) that go before the fake's own: `/api/places`, a refusal, a failure. */
    val answers = java.util.concurrent.ConcurrentHashMap<String, HttpResponse>()

    /** The key the server takes (a test that pairs this phone again gives the new one). */
    @Volatile var key: String = LegacyRig.ACCOUNT.token

    /** While set, every request waits on it (to see what happens when the server is slow). */
    @Volatile var hold: java.util.concurrent.CountDownLatch? = null

    /** Called when the server has its answer ready, just before the phone gets it. */
    @Volatile var during: () -> Unit = {}

    fun put(vararg task: JsonObject) = synchronized(this) { task.forEach { tasks[it.text("id")!!] = it } }

    fun task(id: String): JsonObject? = synchronized(this) { tasks[id] }

    /** Every request so far as `METHOD /path`. */
    fun lines(): List<String> = requests.map { "${it.method} ${URI(it.url).rawPath}" }

    /** The requests that change something on the server, with their body. */
    fun writes(): List<String> = requests.filter { it.method != "GET" }.map { "${it.method} ${URI(it.url).rawPath} ${it.body.orEmpty()}" }

    override fun send(request: HttpRequest): HttpResponse {
        requests += request
        hold?.await()
        if (offline) throw IOException("no network")
        val answer = synchronized(this) { answer(request) }
        during()
        return answer
    }

    private fun answer(r: HttpRequest): HttpResponse {
        val uri = URI(r.url)
        val path = uri.rawPath
        // Trading a pairing code for a key needs no key.
        if (r.method == "POST" && path == "/api/pair/redeem") return answers["POST $path"] ?: HttpResponse(404, """{"error":"no","key":"err.pair_invalid","vars":{}}""")
        if (r.headers["Authorization"] != "Bearer $key") return HttpResponse(401, """{"error":"no","key":"err.unauthorized","vars":{}}""")
        answers["${r.method} $path"]?.let { return it }
        linked?.answer(r)?.let { return it }
        return when {
            r.method == "GET" && path == "/api/tasks" && uri.rawQuery.orEmpty().contains("done=1") -> HttpResponse(200, JsonArray(tasks.values.filter { it.flag("done") == true }).toString())
            r.method == "GET" && path == "/api/tasks" -> HttpResponse(200, JsonArray(tasks.values.filter { it.flag("done") != true }).toString())
            r.method == "GET" && path == "/api/lists" -> HttpResponse(200, JsonArray(lists.map { buildJsonObject { put("name", it) } }).toString())
            r.method == "GET" && path == "/api/config" -> HttpResponse(200, """{"testFeatures":["placecheck"]}""")
            r.method == "GET" && path == "/config.js" -> HttpResponse(200, "export default {\"timeZone\":\"Europe/Amsterdam\",\"userId\":\"u1\",\"userName\":\"Sam\",\"calendarFeeds\":$calendars,\"calendarUnlink\":$unlink};\n")
            r.method == "POST" && path == "/api/tasks" -> {
                val body = TickJson.parseToJsonElement(r.body ?: "{}") as JsonObject
                val id = body.text("id") ?: return HttpResponse(400, """{"error":"no","key":"err.id_uuid","vars":{}}""")
                // As the server: the rhythm comes back as an object with the rule.
                val repeat = body.text("repeat")?.let { rule -> buildJsonObject { put("rule", rule) } } ?: JsonNull
                tasks[id] = JsonObject(serverTask(id) + body + mapOf("repeat" to repeat, "position" to JsonPrimitive(-1000 * (tasks.size + 1))))
                HttpResponse(201, tasks.getValue(id).toString())
            }
            r.method == "PATCH" && path.startsWith("/api/tasks/") -> {
                val id = path.removePrefix("/api/tasks/")
                val t = tasks[id] ?: return HttpResponse(404, """{"error":"no","key":"err.not_found","vars":{}}""")
                val body = TickJson.parseToJsonElement(r.body ?: "{}") as JsonObject
                tasks[id] = JsonObject(t + body.filterKeys { it !in setOf("occurrence", "action", "undo", "at", "sent", "claimed") })
                HttpResponse(200, tasks.getValue(id).toString())
            }
            r.method == "POST" && path == "/api/device" -> HttpResponse(200, """{"ok":true}""")
            else -> HttpResponse(404, """{"error":"no","key":"err.not_found","vars":{}}""")
        }
    }
}

/**
 * The data layer of `:core` on a [FakeTick], with the adapter the copied classes read through ([LegacyTasks]). By
 * default everything runs on the calling thread, so a test sees the outcome at once.
 */
class LegacyRig(account: Account? = ACCOUNT, dispatcher: CoroutineDispatcher = Dispatchers.Unconfined) {
    var now: Long = java.time.Instant.parse("2030-01-07T09:00:00Z").toEpochMilli()
    val server = FakeTick()
    val accounts = MemoryAccountStore(account)
    val sessions = Sessions(accounts)
    val store = MemoryStore()

    /** Called when somebody has read the open tasks, just before they get them: what changes right then is too late for that read. */
    @Volatile var onRead: () -> Unit = {}
    private val read = object : LocalStore by store {
        override fun openTasks(): Flow<List<Task>> = store.openTasks().onEach { onRead() }
    }
    private val api = Api(server)
    private var ids = 0
    private val newId = { "00000000-0000-4000-8000-%012d".format(++ids) }
    val engine = SyncEngine(api, sessions, store, clock = { now }, io = dispatcher, newId = newId)
    val scope = CoroutineScope(SupervisorJob() + dispatcher)
    var wiped = 0
    val repo = TickRepository(
        sessions, read, engine, Login(api, "Test phone (Tick Next)"),
        scope = scope, io = dispatcher, clock = { now }, newId = newId,
        onWiped = { wiped++ },
        besides = { KeepsUnsent.all(FeatureList.keeps, RuntimeEnvironment.getApplication(), it) },
        sending = { Aftermath.sending(RuntimeEnvironment.getApplication())::end },
    )

    init {
        // As TickCore does.
        engine.onRound = { round -> if (round.result == SyncResult.Ok) AfterCreates.afterRound(RuntimeEnvironment.getApplication(), repo, { FeatureList.afterCreates }, scope) }
    }

    /** How often the job that sends what waits was asked for. */
    var flushes = 0
    val tasks = LegacyTasks(repo, engine, scope) { flushes++ }

    /**
     * Ends what the test left running, and waits for it. A tick on the phone (`tasks.done`) syncs by itself, and what
     * follows that round (`LocationSync`) runs on a thread of its own: it can still be busy when the test is over, and
     * would then ask the fakes of the next test (they are found through static fields).
     *
     * The threads of the widget are waited for as well. A tap that was still being handled asked for a drawing after its
     * test was over; [WidgetDraw] takes everybody who asks before that drawing begins along with it, so the first
     * drawing of the next test was one for the phone of this test, and its own widget stayed empty.
     */
    fun end() {
        widgetAtRest { waitFor(over = it) }
        val work = scope.coroutineContext.job
        work.cancel()
        waitFor { work.isCompleted }
    }

    companion object {
        val ACCOUNT = Account("https://tick.test", "tick_test", "u1")
    }
}

/**
 * Nothing of a tap in the widget goes on any more: the tap itself, what follows it and the drawings. Nor of anything
 * else that [Aftermath] keeps the app awake for (the last drawing of a refresh, a place alert). [wait] waits for each.
 */
internal fun widgetAtRest(wait: (() -> Boolean) -> Unit) {
    // These threads do one thing after the other: when this is done, so is all that was in line before it.
    fun emptied(thread: Executor) {
        val last = CountDownLatch(1)
        thread.execute(last::countDown)
        wait { last.count == 0L }
    }
    emptied(WidgetAfter.TAPS) // a tap that is handled still asks for a drawing and for what follows
    val after = WidgetAfter.reset() // that goes on for six seconds
    wait { after.isTerminated }
    val awake = Aftermath.letGo()
    wait { awake.isTerminated }
    emptied(WidgetDraw.thread)
}

/** What the other threads are doing in the app now, for the message when a test waited in vain. */
internal fun atWork(): String = Thread.getAllStackTraces()
    .filter { (thread, at) -> thread !== Thread.currentThread() && at.any { it.className.startsWith("nl.detussenpartij") } }
    .map { (thread, at) -> "\n${thread.name}, ${thread.state}\n" + at.joinToString("\n") { "    $it" } }.joinToString("")

/**
 * Waits at most [ms] of this test's own time until [over] is true, and says whether it is. That is counted in turns, not
 * by the clock: on a machine short of memory the whole process stands still for seconds now and then, and the clock then
 * said "too late" before the work, or this test, had had one turn.
 */
internal fun waited(ms: Long, over: () -> Boolean): Boolean {
    repeat(ms.toInt()) {
        if (over()) return true
        Thread.sleep(1)
    }
    return over()
}

/** Waits until [over] is true, while the main thread takes Android's answers. */
fun waitFor(what: String = "work on another thread ends", ms: Long = 10_000, over: () -> Boolean) {
    val done = waited(ms) {
        shadowOf(Looper.getMainLooper()).idle()
        over()
    }
    if (!done) throw AssertionError("not in time: $what" + atWork())
}

/**
 * Runs [work] as the app does: off the main thread, while the main thread takes Android's answers (they arrive there,
 * and `Geo` waits for them).
 */
fun offMain(work: () -> Unit) {
    var failed: Throwable? = null
    val worker = thread {
        try {
            work()
        } catch (e: Throwable) {
            failed = e
        }
    }
    while (worker.isAlive) {
        shadowOf(Looper.getMainLooper()).idle()
        worker.join(5)
    }
    shadowOf(Looper.getMainLooper()).idle()
    failed?.let { throw it }
}

/** What the copied classes asked Android about geofences, in order: `add <id>,<id>` (with `!` for "also when already there"), `remove <id>,…`, `remove all`. */
class FakeGeofences {
    val calls = CopyOnWriteArrayList<String>()

    /** The request ids that are registered now. */
    val registered = LinkedHashSet<String>()

    /** Taking places away never gets an answer: the process stops while Android is at it. */
    var removeHangs = false

    val client: GeofencingClient = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(GeofencingClient::class.java)) { _, method, args ->
        when (method.name) {
            "addGeofences" -> {
                val request = args[0] as GeofencingRequest
                val ids = request.geofences.map { it.requestId }
                registered += ids
                calls += "add${if (request.initialTrigger != 0) "!" else ""} ${ids.joinToString(",")}"
                Tasks.forResult<Void>(null)
            }
            "removeGeofences" -> {
                if (args[0] is PendingIntent) {
                    registered.clear()
                    calls += "remove all"
                } else {
                    val ids = (args[0] as List<*>).map { it.toString() }
                    registered -= ids.toSet()
                    calls += "remove ${ids.joinToString(",")}"
                }
                if (removeHangs) TaskCompletionSource<Void>().task else Tasks.forResult<Void>(null)
            }
            "toString" -> "FakeGeofences"
            "hashCode" -> System.identityHashCode(this)
            "equals" -> false
            else -> null
        }
    } as GeofencingClient
}

/** What the copied classes asked Android about driving and cycling: `subscribe` and `unsubscribe`. */
class FakeActivities {
    val calls = CopyOnWriteArrayList<String>()

    val client: ActivityRecognitionClient = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ActivityRecognitionClient::class.java)) { _, method, _ ->
        when (method.name) {
            "requestActivityTransitionUpdates" -> {
                calls += "subscribe"
                Tasks.forResult<Void>(null)
            }
            "removeActivityTransitionUpdates" -> {
                calls += "unsubscribe"
                Tasks.forResult<Void>(null)
            }
            "toString" -> "FakeActivities"
            "hashCode" -> System.identityHashCode(this)
            "equals" -> false
            else -> null
        }
    } as ActivityRecognitionClient
}

fun JsonObject.flagOf(name: String): Boolean? = (this[name] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull()

/** Runs what a feature starts on the calling thread, so a test sees the outcome at once. */
object InlineWorker : java.util.concurrent.AbstractExecutorService() {
    override fun execute(command: Runnable) = command.run()
    override fun shutdown() = Unit
    override fun shutdownNow(): MutableList<Runnable> = mutableListOf()
    override fun isShutdown() = false
    override fun isTerminated() = false
    override fun awaitTermination(timeout: Long, unit: java.util.concurrent.TimeUnit) = true
}

/**
 * Puts the fakes in place of the phone and the server for the copied classes (their seams are package-private), and
 * takes them out again. For tests outside this package.
 */
object LegacyFakes {
    private val rigs = LinkedHashSet<LegacyRig>()

    // As the app has them. A later test with the real app would else do the work of the places on the main thread.
    private val places = LegacyLocation.worker
    private val phone = LegacyPhone.worker
    private val placesApp = LegacyLocation.application
    private val phoneApp = LegacyPhone.application

    /** What a test with the real app (`TickApp`) still had in line runs before the fakes are there. */
    private fun finish(worker: ExecutorService) {
        val last = worker.submit {}
        waitFor { last.isDone }
    }

    fun install(context: android.content.Context, rig: LegacyRig, geofences: FakeGeofences, activities: FakeActivities) {
        rigs += rig
        LegacyTasks.override = rig.tasks
        Geo.testClient = geofences.client
        Road.testClient = activities.client
        finish(LegacyLocation.worker)
        LegacyLocation.worker = InlineWorker
        LegacyLocation.application = { context }
        LegacyLocation.install()
    }

    /** As [install], for the classes of milestone 4C (calendars on this phone, pairing, the state of the phone). */
    fun installPhone(context: android.content.Context, rig: LegacyRig) {
        rigs += rig
        LegacyTasks.override = rig.tasks
        finish(LegacyPhone.worker)
        LegacyPhone.worker = InlineWorker
        LegacyPhone.application = { context }
        LegacyPhone.install()
    }

    fun reset() {
        rigs.forEach { it.end() }
        rigs.clear()
        LegacyPhone.worker = phone
        LegacyPhone.application = phoneApp
        LegacyLocation.worker = places
        LegacyLocation.application = placesApp
        LegacyTasks.override = null
        Geo.testClient = null
        Road.testClient = null
        Road.testLocation = null
    }
}
