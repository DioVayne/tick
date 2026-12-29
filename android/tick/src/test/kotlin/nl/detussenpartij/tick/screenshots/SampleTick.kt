package nl.detussenpartij.tick.screenshots

import android.content.Context
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.LegacyTasks
import nl.detussenpartij.tick.PhoneFacts
import nl.detussenpartij.tick.RightsPhone
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.account.Login
import nl.detussenpartij.tick.core.account.MemoryAccountStore
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.design.MemoryLookStore
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.KeepsUnsent
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.Api
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.news.NewsSeenStore
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.MemoryStore
import nl.detussenpartij.tick.core.sync.LogicRepeatEngine
import nl.detussenpartij.tick.core.sync.SyncEngine
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.taskedit.AfterCreates
import nl.detussenpartij.tick.core.tasklist.ListActions
import nl.detussenpartij.tick.core.tasklist.TaskActions
import nl.detussenpartij.tick.feature.news.NewsState
import nl.detussenpartij.tick.ui.FeatureList
import nl.detussenpartij.tick.feature.places.PlaceBarPhone
import org.robolectric.RuntimeEnvironment
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

/**
 * Puts on the (Robolectric) phone what [tick] says it has seen of "What's new", and lets the app read it on the
 * calling thread; and gives it the permissions for place alerts that [tick] says it has. Before a screen of [tick] is drawn.
 */
internal fun seeNews(tick: SampleTick) {
    val app = RuntimeEnvironment.getApplication()
    app.getSharedPreferences(NewsSeenStore.FILE, Context.MODE_PRIVATE).edit().putString(NewsSeenStore.KEY, tick.newsSeen).commit()
    NewsState.reader = Dispatchers.Unconfined
    NewsState.forget()
    PlaceBarPhone.read = { tick.places }
    RightsPhone.read = { tick.phone ?: RightsPhone.real(it) }
}

/** A phone that allows everything Tick asks for. */
internal val ALLOWED = PhoneFacts(notifications = true, exactAlarms = true, location = true, locationAlways = true, activity = true, calendar = true, microphone = true, battery = true)

/** The moment every screenshot is taken: Wednesday 9 January 2030, 11:15 in Amsterdam. */
internal val NOW: Long = Instant.parse("2030-01-09T10:15:00Z").toEpochMilli()

/**
 * The app's real data layer for a screenshot: a made-up Tick in memory (tidy tasks of a made-up household, in the
 * language of the screenshot), the real sync, repository, ticking and feature registry on top of it, a clock that
 * stands still at [NOW], and everything on the calling thread so a screen is complete when it is drawn.
 *
 * @param lang "nl" for Dutch tasks and lists, anything else for English.
 * @param empty a Tick without tasks.
 * @param loggedIn false for the login screens.
 * @param wrap a server in front of the sample one, that answers more than it does (see `PlanServer`).
 * @param kind the kind of the key that is logged in: `Account.KIND_APP` for the key of the app itself, empty for a
 *   login from before that existed (or a pasted key).
 * @param store where the phone keeps it; a test can give one that takes its time, or that an earlier run left ([firstId]:
 *   this run gives its new tasks other ids; [at]: what time it is by now).
 * @param lastBase the address the phone knows, the last one used or the one the build starts on; empty: none yet.
 */
internal class SampleTick(lang: String = "en", empty: Boolean = false, loggedIn: Boolean = true, wrap: (SampleServer) -> HttpTransport = { it }, kind: String = "", private val store: LocalStore = MemoryStore(), firstId: Int = 0, at: Long = NOW, lastBase: String = if (loggedIn) BASE else "") {
    val server = SampleServer(if (empty) emptyList() else SampleData.tasks(lang))
    private val accounts = MemoryAccountStore(if (loggedIn) Account(BASE, "tick_sample", "u1", kind) else null, base = lastBase)
    private val sessions = Sessions(accounts)
    private val gate = Gate(wrap(server))
    private val api = Api(gate)
    private val io = SwitchDispatcher()
    private var ids = firstId

    /** What the clock of the data layer says; stands still unless a test moves it. */
    @Volatile var now = at
    private val newId = { "00000000-0000-4000-8000-%012d".format(++ids) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val engine = SyncEngine(api, sessions, store, clock = { now }, io = io, newId = newId).also { it.repeatEngine = LogicRepeatEngine }

    val repo = TickRepository(sessions, store, engine, Login(api, "Screenshots (Tick Next)"), scope = scope, io = io, clock = { now }, newId = newId, besides = { KeepsUnsent.all(FeatureList.keeps, RuntimeEnvironment.getApplication(), it) }, carryOut = { AfterCreates.rest(RuntimeEnvironment.getApplication(), it, FeatureList.afterCreates) })
    val actions = TaskActions(repo, scope, clock = { NOW }, autoExpire = false)
    val listActions = ListActions(repo, scope, clock = { NOW }, autoExpire = false)
    val features = FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore = false), MemoryUserSwitches())
    val look = MemoryLookStore()

    /** The same Tick for the classes that were copied from the old app (`LegacyTasks.override`). */
    val legacy = LegacyTasks(repo, engine, scope)

    /**
     * The day this phone has seen "What's new" up to (kept on the phone, not on the Tick): everything, so no screen
     * has the dot that says there is news. Null for a phone that has seen none of it. See [seeNews].
     */
    var newsSeen: String? = "2999-12-31"

    /** What this phone allows for place alerts: everything, so no list has the bar that says they do not work. */
    var places = LegacyLocation.PlacesState(notifications = true, channelBlocked = false, fine = true, background = true, systemLocation = true)

    /**
     * What this phone allows, for the dot on the gear and the line on Today: everything, so neither is there. Null: as
     * the (Robolectric) phone itself says. A test may change it while the app is not on the screen.
     */
    @Volatile var phone: PhoneFacts? = ALLOWED

    init {
        // As TickCore does.
        engine.onRound = { round -> if (round.result == SyncResult.Ok) AfterCreates.afterRound(RuntimeEnvironment.getApplication(), repo, { FeatureList.afterCreates }, scope) }
        runBlocking {
            repo.load()
            if (loggedIn) repo.refresh()
        }
    }

    /**
     * From now on the server is slow, on a thread of its own as in the app: what [which] says of a request, its answer
     * waits until [Gate.release]. The server itself has done what was asked by then.
     */
    fun slow(which: (HttpRequest) -> Boolean): Gate {
        io.to = Dispatchers.IO
        return gate.also { it.hold = which }
    }

    /** The open task with this id as the phone has it, with its open subtasks: what a tap on its tick box ticks. */
    fun tick(id: String) = runBlocking {
        val open = repo.openTasks.first()
        actions.tick(open.first { it.id == id }, open.filter { it.parentId == id })
    }

    /** The open task with this id as the phone has it. */
    fun task(id: String): Task = runBlocking { repo.openTasks.first().first { it.id == id } }

    companion object {
        const val BASE = "https://tick.example.com"
    }
}

/** A server whose answers can be held back: see [SampleTick.slow]. */
internal class Gate(private val inner: HttpTransport) : HttpTransport {
    @Volatile var hold: (HttpRequest) -> Boolean = { false }
    private val held = Semaphore(0)
    private val asked = Semaphore(0)

    override fun send(request: HttpRequest): HttpResponse {
        val wait = hold(request)
        val answer = runCatching { inner.send(request) }
        if (wait) {
            asked.release()
            check(held.tryAcquire(30, TimeUnit.SECONDS)) { "nobody let the answer go" }
        }
        return answer.getOrThrow()
    }

    /** Waits until a request whose answer is held has reached the server. */
    fun arrived() = check(asked.tryAcquire(10, TimeUnit.SECONDS)) { "the server was not asked" }

    /** Has another one reached the server? */
    fun another(): Boolean = asked.tryAcquire(200, TimeUnit.MILLISECONDS)

    /** Lets the answer of one request go. */
    fun release() = held.release()
}

/** Everything on the calling thread, until a test wants it otherwise. */
private class SwitchDispatcher : CoroutineDispatcher() {
    @Volatile var to: CoroutineDispatcher = Dispatchers.Unconfined
    override fun isDispatchNeeded(context: CoroutineContext): Boolean = to.isDispatchNeeded(context)
    override fun dispatch(context: CoroutineContext, block: Runnable) = to.dispatch(context, block)
}

/** The tasks of the made-up household, as the server presents them. Names of people: Sam, Alex and Sanne only. */
internal object SampleData {
    fun tasks(lang: String): List<JsonObject> {
        val nl = lang == "nl"
        fun t(en: String, dutch: String) = if (nl) dutch else en
        val home = t("Home", "Thuis")
        val work = t("Work", "Werk")
        val shop = t("Groceries", "Boodschappen")
        val weekly = buildJsonObject { put("rule", "FREQ=WEEKLY"); put("start", "2030-01-02T17:00:00.000Z"); put("at", "2030-01-09T17:00:00.000Z") }
        val daily = buildJsonObject { put("rule", "FREQ=DAILY"); put("start", "2030-01-01T07:00:00.000Z"); put("at", "2030-01-09T07:00:00.000Z") }
        val postOffice = buildJsonObject { put("name", t("Post office", "Postkantoor")); put("lat", 52.09); put("lng", 5.12); put("radius", 150); put("trigger", "enter") }
        var position = 0
        fun task(id: String, title: String, list: String = Task.INBOX, vararg more: Pair<String, JsonElement>) = buildJsonObject {
            put("id", id)
            put("user_id", "u1")
            put("title", title)
            put("description", "")
            put("list", list)
            put("parent_id", JsonNull)
            put("position", ++position)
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
        fun at(iso: String) = "remind_at" to JsonPrimitive(iso)
        fun under(id: String) = "parent_id" to JsonPrimitive(id)
        fun deleted(iso: String) = "deleted_at" to JsonPrimitive(iso)
        val yes = JsonPrimitive(true)
        fun doneAt(iso: String) = arrayOf("done" to yes, "done_at" to JsonPrimitive(iso))
        return listOf(
            task("meeting", t("Prepare the team meeting", "Teamoverleg voorbereiden"), work, at("2030-01-09T13:00:00.000Z"), "pinned" to yes, "sub_done" to JsonPrimitive(1)),
            task("room", t("Book a room", "Ruimte reserveren"), work, under("meeting")),
            task("agenda", t("Send the agenda to Alex", "Agenda naar Alex sturen"), work, under("meeting")),
            task("figures", t("Collect the figures", "Cijfers verzamelen"), work, under("meeting"), *doneAt("2030-01-09T08:40:00.000Z")),
            task("bill", t("Pay the energy bill", "Energierekening betalen"), Task.INBOX, at("2030-01-07T08:00:00.000Z"), "notified" to yes),
            task("call", t("Call Sanne about the weekend", "Sanne bellen over het weekend"), home, at("2030-01-09T08:30:00.000Z"), "notified" to yes),
            task("vitamins", t("Take the vitamins", "Vitamines innemen"), home, at("2030-01-09T07:00:00.000Z"), "repeat" to daily, "notified" to yes),
            task("plants", t("Water the plants", "Planten water geven"), home, at("2030-01-09T17:00:00.000Z"), "repeat" to weekly),
            task("parcel", t("Pick up the parcel", "Pakket ophalen"), Task.INBOX, "location" to postOffice),
            task("shopping", t("Weekly shopping", "Weekboodschappen"), shop),
            task("milk", t("Milk", "Melk"), shop, under("shopping")),
            task("bread", t("Bread", "Brood"), shop, under("shopping")),
            task("apples", t("Apples", "Appels"), shop, under("shopping")),
            task("passport", t("Renew the passport", "Paspoort verlengen"), Task.INBOX, at("2030-01-15T09:00:00.000Z")),
            task(
                "birthday",
                t("Plan Sam's birthday: order the cake, send the invitations and think of a present", "Verjaardag van Sam plannen: taart bestellen, uitnodigingen sturen en een cadeau bedenken"),
                home,
            ),
            task("dentist", t("Make an appointment with the dentist", "Afspraak maken bij de tandarts"), Task.INBOX, *doneAt("2030-01-09T09:05:00.000Z")),
            task("invoice", t("Send the invoice to Alex", "Factuur naar Alex sturen"), work, *doneAt("2030-01-08T15:20:00.000Z")),
            task("books", t("Return the library books", "Bibliotheekboeken terugbrengen"), home, *doneAt("2030-01-08T10:00:00.000Z")),
            task("holiday", t("Book the summer holiday", "Zomervakantie boeken"), home, *doneAt("2030-01-06T19:30:00.000Z")),
            task("tickets", t("Compare the train tickets", "Treinkaartjes vergelijken"), home, under("holiday"), *doneAt("2030-01-06T19:30:00.000Z")),
            // In the trash.
            task("gift", t("Buy a present for Alex", "Cadeau kopen voor Alex"), Task.INBOX, deleted("2030-01-09T09:40:00.000Z")),
            task("bike", t("Take the bike to the repair shop", "Fiets naar de fietsenmaker brengen"), home, deleted("2030-01-08T18:05:00.000Z")),
            task("report", t("Finish the quarterly report: figures, summary and the slides for Monday", "Kwartaalrapport afmaken: cijfers, samenvatting en de dia's voor maandag"), work, deleted("2030-01-03T11:30:00.000Z")),
            task("slides", t("Make the slides", "Dia's maken"), work, under("report"), deleted("2030-01-03T11:30:00.000Z")),
            task("minutes", t("Write the minutes of the meeting with Sanne", "Notulen van het overleg met Sanne uitwerken"), work, deleted("2030-01-02T16:00:00.000Z"), "user_id" to JsonPrimitive("u2")),
        )
    }
}

/**
 * A very small Tick server in memory: what the app asks while it syncs and ticks, answered as `src/index.ts` does for
 * the plain cases. [offline] makes every request fail as without a network; [refuse] makes it refuse changes.
 */
internal class SampleServer(tasks: List<JsonObject>) : HttpTransport {
    private val tasks = LinkedHashMap(tasks.associateBy { it.text("id")!! })

    @Volatile var offline = false

    @Volatile var refuse = false

    /** Searching the done tasks fails, as when the server has a bad moment. */
    @Volatile var searchFails = false

    /** It knows lists by their id and takes `ids` (`listIds` and `seenIds` in `/api/config`), as a Tick of now. */
    @Volatile var points = false

    /** The name of a list that belongs to somebody else's shared list now: a task that names another list by it is refused. */
    @Volatile var taken: String? = null

    private val listIds = HashMap<String, String>()

    @Synchronized
    fun has(id: String): Boolean = id in tasks

    /** The id of the task with this title, wherever it is. */
    @Synchronized
    fun id(title: String): String? = tasks.values.firstOrNull { it.text("title") == title }?.text("id")

    /** The task with this title is gone for good. */
    @Synchronized
    fun forget(title: String) {
        id(title)?.let(tasks::remove)
    }

    /** Another device gives the list [from] the name [to]: it keeps its id. */
    @Synchronized
    fun renameList(from: String, to: String) {
        listIds[to] = listIds.remove(from) ?: "list-$from"
        for (t in tasks.values.filter { it.text("list") == from }) set(t, "list" to JsonPrimitive(to))
    }

    /** Another device deletes the list [name], its tasks go to Inbox. */
    @Synchronized
    fun deleteList(name: String) {
        listIds.remove(name)
        for (t in tasks.values.filter { it.text("list") == name }) set(t, "list" to JsonPrimitive(Task.INBOX))
    }

    /** The requests that change something, as "POST /api/lists/clear-done {…}". */
    val changes: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())

    private fun seen(body: JsonObject): Set<String>? = (body["ids"] as? JsonArray)?.takeIf { points }?.map { (it as JsonPrimitive).content }?.toSet()

    private fun JsonObject.deleted() = (this["deleted_at"] ?: JsonNull) !is JsonNull
    private fun kids(id: String) = tasks.values.filter { it.text("parent_id") == id }
    private fun set(t: JsonObject, vararg fields: Pair<String, JsonElement>) {
        tasks[t.text("id")!!] = JsonObject(tasks.getValue(t.text("id")!!) + fields)
    }

    @Synchronized
    override fun send(request: HttpRequest): HttpResponse {
        if (offline) throw IOException("no network")
        val uri = URI(request.url)
        val path = uri.rawPath
        val query = uri.rawQuery.orEmpty()
        val id = path.removePrefix("/api/tasks/").substringBefore('/')
        if (request.method != "GET") changes += "${request.method} $path ${request.body.orEmpty()}".trim()
        return when {
            path == "/api/hello" -> HttpResponse(200, """{"app":"tick"}""")
            // The trash, the newest first.
            request.method == "GET" && path == "/api/tasks" && "deleted=1" in query ->
                HttpResponse(200, JsonArray(tasks.values.filter { it.deleted() }.sortedByDescending { it.text("deleted_at") }).toString())
            request.method == "GET" && path == "/api/tasks" -> {
                val params = query.split('&').filter { '=' in it }.associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
                val done = params["done"] == "1"
                val q = params["q"]?.lowercase()
                if (q != null && searchFails) return HttpResponse(503, """{"error":"Unavailable","key":"err.server","vars":{}}""")
                val found = tasks.values.filter { !it.deleted() && (it.flag("done") == true) == done }
                    .filter { q == null || q in it.text("title").orEmpty().lowercase() }
                    .filter { params["list"] == null || it.text("list") == params["list"] }
                HttpResponse(200, JsonArray(found).toString())
            }
            request.method == "GET" && path == "/api/lists" -> HttpResponse(
                200,
                JsonArray(tasks.values.filter { !it.deleted() }.map { it.text("list")!! }.distinct().map { name -> buildJsonObject { put("name", name); put("id", listIds[name] ?: "list-$name"); put("open", 0) } }).toString(),
            )
            request.method == "GET" && path == "/api/config" -> HttpResponse(200, """{"vapidPublicKey":"x","testFeatures":[],"listIds":$points,"seenIds":$points}""")
            request.method == "GET" && path == "/config.js" -> HttpResponse(200, """export default {"timeZone":"Europe/Amsterdam","userId":"u1","userName":"Sam"};""" + "\n")
            refuse -> HttpResponse(403, """{"error":"Not allowed","key":"err.forbidden","vars":{}}""")
            request.method == "POST" && path == "/api/tasks" -> {
                val body = TickJson.parseToJsonElement(request.body ?: "{}") as JsonObject
                if (taken != null && body.text("list") == taken && body.text("list_id") != null) return HttpResponse(409, """{"error":"Changed","key":"err.list_changed","vars":{"name":"$taken"}}""")
                // A subtask is in the list of its parent.
                val list = body.text("parent_id")?.let { tasks[it]?.text("list") } ?: Task.INBOX
                // A new task goes on top, a new subtask below its siblings.
                val position = if (body.text("parent_id") != null) tasks.size else -tasks.size
                val made = JsonObject(mapOf("user_id" to JsonPrimitive("u1"), "position" to JsonPrimitive(position), "done" to JsonPrimitive(false), "list" to JsonPrimitive(list)) + body)
                tasks[made.text("id")!!] = made
                HttpResponse(201, made.toString())
            }
            request.method == "DELETE" && tasks[id] != null -> {
                if ("purge=1" in query) (kids(id).map { it.text("id")!! } + id).forEach(tasks::remove)
                else for (x in listOf(tasks.getValue(id)) + kids(id)) if (!x.deleted()) set(x, "deleted_at" to JsonPrimitive(IsoTime.format(NOW)))
                HttpResponse(200, """{"ok":true}""")
            }
            request.method == "POST" && path.endsWith("/restore") && tasks[id] != null -> {
                for (x in listOf(tasks.getValue(id)) + kids(id)) set(x, "deleted_at" to JsonNull)
                HttpResponse(200, """{"ok":true}""")
            }
            request.method == "POST" && path == "/api/trash/empty" -> {
                val seen = seen(TickJson.parseToJsonElement(request.body ?: "{}") as JsonObject)
                tasks.values.filter { it.deleted() && (seen == null || it.text("id") in seen) }.map { it.text("id")!! }.forEach(tasks::remove)
                HttpResponse(200, """{"deleted":1}""")
            }
            request.method == "POST" && path == "/api/lists/clear-done" -> {
                val body = TickJson.parseToJsonElement(request.body ?: "{}") as JsonObject
                val seen = seen(body)
                val gone = tasks.values.filter { !it.deleted() && it.flag("done") == true && it["parent_id"] is JsonNull && it.text("list") == body.text("name") && (seen == null || it.text("id") in seen) }
                for (x in gone + gone.flatMap { kids(it.text("id")!!) }) set(x, "deleted_at" to JsonPrimitive(IsoTime.format(NOW)))
                HttpResponse(200, """{"ok":true,"deleted":${gone.size}}""")
            }
            request.method == "PATCH" && tasks[id] != null -> {
                val body = TickJson.parseToJsonElement(request.body ?: "{}") as JsonObject
                if (taken != null && body.text("list") == taken && body.text("list_id") != null) return HttpResponse(409, """{"error":"Changed","key":"err.list_changed","vars":{"name":"$taken"}}""")
                // Its subtasks go along to another list.
                body.text("list")?.let { list -> for (kid in kids(id)) set(kid, "list" to JsonPrimitive(list)) }
                val done = body.flag("done")
                val changed = LinkedHashMap(tasks.getValue(id) + body.filterKeys { it !in setOf("done", "occurrence", "action", "undo", "at", "sent", "claimed") })
                val repeat = changed["repeat"] as? JsonObject
                if (done == true && repeat != null) {
                    // A repeating task moves on to its next time and stays open.
                    val next = LogicRepeatEngine.next(repeat.text("rule")!!, repeat.text("start")!!, IsoTime.parse(repeat.text("at"))!!.toEpochMilli(), ZoneId.of("Europe/Amsterdam"))
                    if (next != null) {
                        changed["remind_at"] = JsonPrimitive(next)
                        changed["repeat"] = JsonObject(repeat + mapOf("at" to JsonPrimitive(next)))
                    }
                } else if (done != null && repeat == null) {
                    changed["done"] = JsonPrimitive(done)
                    changed["done_at"] = if (done) JsonPrimitive(IsoTime.format(NOW)) else JsonNull
                    for (kid in tasks.values.filter { it.text("parent_id") == id }) {
                        tasks[kid.text("id")!!] = JsonObject(kid + mapOf("done" to JsonPrimitive(done), "done_at" to changed.getValue("done_at")))
                    }
                }
                tasks[id] = JsonObject(changed)
                HttpResponse(200, tasks.getValue(id).toString())
            }
            else -> HttpResponse(404, """{"error":"Not found","key":"err.not_found","vars":{}}""")
        }
    }
}

/** The Tick behind [inner] with other settings in its `/config.js`: [json] holds `"timeZone":"America/New_York"` and so on. */
internal fun withSettings(inner: HttpTransport, json: String): HttpTransport = object : HttpTransport {
    override fun send(request: HttpRequest): HttpResponse =
        if (request.url.endsWith("/config.js")) HttpResponse(200, "export default {$json,\"userId\":\"u1\",\"userName\":\"Sam\"};\n") else inner.send(request)
}
