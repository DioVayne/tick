package nl.detussenpartij.tick.screenshots

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import java.io.IOException
import java.net.URI
import java.net.URLDecoder

/**
 * What sharing asks of a Tick server, in front of the [SampleServer] (which answers the rest): who is on a task and
 * in a list, the invitations, taking a task on, and who ticked what in a shared list. Answers as src/shares.ts and
 * src/sharedlists.ts do for the plain cases, and keeps what the app changes, so a test sees the app's own requests
 * come back in the next sync.
 *
 * The made-up household: Sam is logged in (`u1`); Alex (`u2`) and Sanne (`u3`) are the others. Real names never.
 *
 * @param lang "nl" for Dutch tasks and lists, anything else for English.
 */
internal class ShareServer(private val inner: SampleServer, lang: String = "en") : HttpTransport {
    private val nl = lang == "nl"
    private fun t(en: String, dutch: String) = if (nl) dutch else en

    class Person(val id: String, val name: String, val email: String)

    class Member(val shareId: String, val person: Person, var status: String)

    class SharedList(val id: String, val name: String, val mine: Boolean, val owner: Person, val members: MutableList<Member>, var notify: Boolean = false)

    val sam = Person("u1", "Sam", "sam@example.com")
    val alex = Person("u2", "Alex", "alex@example.com")
    val sanne = Person("u3", "Sanne", "sanne@example.com")

    /** The other people on this Tick; empty is a Tick for one person. */
    val people: MutableList<Person> = mutableListOf(alex, sanne)

    /** The tasks of Sam that others are on, by task id. */
    val shares: MutableMap<String, MutableList<Member>> = LinkedHashMap()

    /** The tasks of someone else that Sam is on: the owner and the others on it. */
    val theirs: MutableMap<String, Pair<Person, MutableList<Member>>> = LinkedHashMap()

    /** The tasks that wait for Sam's answer: id, who offers it, the title. */
    val invites: MutableList<Triple<String, Person, String>> = ArrayList()

    /** The lists that wait for Sam's answer: id, who offers it, the name; each has two open tasks. */
    val listInvites: MutableList<Triple<String, Person, String>> = ArrayList()

    val lists: MutableMap<String, SharedList> = LinkedHashMap()

    /** Who took a task of a shared list on, and who ticked one, by task id. */
    val claimed: MutableMap<String, Person> = LinkedHashMap()
    val doneBy: MutableMap<String, Person> = LinkedHashMap()

    /**
     * Someone's copy of a task of Sam (src/copies.ts): [taken] false while the offer waits for an answer; of a copy
     * that was taken Sam sees only that it is [done] and how far it is ([progress], null: nothing to count).
     */
    class Copy(val person: Person, var taken: Boolean, var done: Boolean = false, var progress: Double? = null)

    /** The copies of Sam's tasks, by task id. */
    val copies: MutableMap<String, MutableList<Copy>> = LinkedHashMap()

    /** The tasks that are Sam's own copy of someone else's task: who sent it. */
    val copyFrom: MutableMap<String, Person> = LinkedHashMap()

    /** The changes the app asked of this server, as "POST /api/shares". */
    val asked: MutableList<String> = ArrayList()

    /** What the app sent with every `POST /api/shares`. */
    val invited: MutableList<JsonObject> = ArrayList()

    /** `celebration` of `/config.js`: the party the person chose in the web app. */
    @Volatile var celebration = "confetti"

    /** A public Tick (`openSignup` of `/config.js`): reporting and blocking exist. */
    @Volatile var public = false

    /** Who Sam blocked, and what was reported (the task and the reason). */
    val blocked: MutableList<Person> = ArrayList()
    val reports: MutableList<Pair<String, String>> = ArrayList()

    /** What the last report or block said, as it was sent. */
    @Volatile var lastReport: JsonObject? = null

    /** The files on the tasks, by task id, and what is in each file, by its own id: see [attach]. */
    private val files: MutableMap<String, MutableList<JsonObject>> = LinkedHashMap()
    private val contents: MutableMap<String, ByteArray> = LinkedHashMap()

    /** Puts a file of [by] on a task; this Tick then keeps files. Returns its id. */
    fun attach(taskId: String, name: String, mime: String, by: Person, bytes: ByteArray): String {
        val id = "att-${contents.size + 1}"
        contents[id] = bytes
        files.getOrPut(taskId) { ArrayList() } += buildJsonObject {
            put("id", id)
            put("name", name)
            put("mime", mime)
            put("size", bytes.size)
            put("created_at", "2030-01-09T08:00:00.000Z")
            put("user_id", by.id)
        }
        return id
    }

    private var ids = 0
    private val shopping = t("Groceries", "Boodschappen")

    init {
        // A task of Sam's own that Alex joined and Sanne was asked for; a task of Alex that Sam is on.
        shares["birthday"] = mutableListOf(Member("s1", alex, "accepted"), Member("s2", sanne, "pending"))
        theirs["parcel"] = alex to mutableListOf(Member("m-parcel", sam, "accepted"), Member("s3", sanne, "accepted"))
        // The groceries are a list of Sam's with Alex in it and Sanne invited.
        lists[shopping] = SharedList("sl1", shopping, mine = true, owner = sam, members = mutableListOf(Member("", alex, "accepted"), Member("", sanne, "pending")))
        add("charcoal", t("Buy charcoal for the barbecue", "Houtskool kopen voor de barbecue"), shopping)
        add("cake", t("Order the cake", "Taart bestellen"), shopping)
        claimed["charcoal"] = alex
        claimed["cake"] = sam
        for ((id, title, who) in listOf(Triple("towels", t("Beach towels", "Strandlakens"), sanne), Triple("coffee", t("Coffee beans", "Koffiebonen"), alex))) {
            add(id, title, shopping)
            inner.send(HttpRequest("PATCH", BASE + "/api/tasks/" + id, body = """{"done":true}"""))
            doneBy[id] = who
        }
        invites += Triple("i1", alex, t("Book the cabin for the weekend", "Huisje boeken voor het weekend"))
        listInvites += Triple("sl9", sanne, t("Camping trip", "Kampeertrip"))
    }

    private fun add(id: String, title: String, list: String = Task.INBOX) {
        inner.send(HttpRequest("POST", "$BASE/api/tasks", body = buildJsonObject { put("id", id); put("title", title); put("list", list) }.toString()))
    }

    private fun person(p: Person) = buildJsonObject { put("id", p.id); put("name", p.name) }

    private fun members(of: List<Member>, withShare: Boolean) = JsonArray(of.map { m ->
        buildJsonObject {
            if (withShare) put("share_id", m.shareId)
            put("user_id", m.person.id)
            put("name", m.person.name)
            put("status", m.status)
        }
    })

    private fun shared(l: SharedList) = buildJsonObject {
        put("id", l.id)
        put("mine", l.mine)
        put("owner", person(l.owner))
        // Only the owner sees who was asked and did not answer yet.
        put("members", members(l.members.filter { l.mine || it.status == "accepted" }, withShare = false))
        put("notify_done", l.notify)
    }

    /** What the server adds to a task about sharing. */
    private fun decorate(o: JsonObject): JsonObject {
        val id = o.text("id")
        val more = LinkedHashMap<String, JsonElement>()
        shares[id]?.takeIf { it.isNotEmpty() }?.let { more["share"] = buildJsonObject { put("owner", person(sam)); put("mine", true); put("members", members(it, true)) } }
        theirs[id]?.let { (owner, others) -> more["share"] = buildJsonObject { put("owner", person(owner)); put("mine", false); put("members", members(others, true)) } }
        val list = lists[o.text("list")]
        // A task in a shared list is shared with everyone who is in the list (src/sharedlists.ts); not with who was only asked.
        list?.members?.filter { it.status == "accepted" && it.person.id != list.owner.id }?.takeIf { it.isNotEmpty() }?.let { others ->
            more["share"] = buildJsonObject {
                put("owner", person(list.owner))
                put("mine", list.mine)
                put("members", members(others.map { Member("l-$id-${it.person.id}", it.person, it.status) }, true))
            }
        }
        val sent = copies[id].orEmpty()
        val from = copyFrom[id]
        if (sent.isNotEmpty() || from != null) {
            more["copies"] = buildJsonObject {
                put("members", JsonArray(sent.filter { it.taken }.map { c ->
                    buildJsonObject {
                        put("name", c.person.name)
                        put("done", c.done)
                        put("done_at", if (c.done) JsonPrimitive("2029-06-12T07:30:00.000Z") else JsonNull)
                        put("progress", c.progress?.let { JsonPrimitive(it) } ?: JsonNull)
                    }
                }))
                put("pending", JsonArray(sent.filter { !it.taken }.map { c -> buildJsonObject { put("name", c.person.name) } }))
                put("self", buildJsonObject { put("total", 0) })
                if (from != null) put("from", from.name)
            }
        }
        if (files.isNotEmpty()) more["attachments"] = JsonArray(files[id].orEmpty())
        more["shared_list"] = list?.let { JsonPrimitive(it.id) } ?: JsonNull
        more["claimed_by"] = claimed[id]?.takeIf { list != null }?.let(::person) ?: JsonNull
        more["done_by"] = doneBy[id]?.let(::person) ?: JsonNull
        return JsonObject(o + more)
    }

    private fun tasks(query: String): List<JsonObject> =
        (TickJson.parseToJsonElement(inner.send(HttpRequest("GET", "$BASE/api/tasks?$query")).body) as JsonArray).map { decorate(it as JsonObject) }

    private fun refusal(status: Int, key: String, message: String) =
        HttpResponse(status, buildJsonObject { put("error", message); put("key", key); put("vars", JsonObject(emptyMap())) }.toString())

    private val ok = HttpResponse(200, """{"ok":true}""")

    /**
     * On a public Tick only a whole e-mail address will do for someone you share nothing with yet (`resolveOpenRecipient`
     * in src/invites.ts). Said in the language of the Tick, here never the one of the app: the app has to say it itself.
     */
    private fun addressNeeded(body: JsonObject): HttpResponse? = if (!public || body.text("to")?.contains('@') != false) null else
        refusal(400, "err.share_email_needed", if (nl) "Type the full email address of the person you want to share with." else "Typ het volledige e-mailadres van wie je wilt delen.")

    /** The person [body] names: `to_user` with an id, or `to` with a name or an e-mail address. */
    private fun whom(body: JsonObject): Person? {
        val id = body.text("to_user")
        val typed = body.text("to")?.trim()?.lowercase()
        return people.firstOrNull { it.id == id || (typed != null && (it.name.lowercase() == typed || it.email == typed)) }
    }

    private val unknown get() = refusal(404, "err.share_user_unknown", t("There is no account with that name or email address.", "Er is geen account met die naam of dat e-mailadres."))

    override fun send(request: HttpRequest): HttpResponse {
        if (inner.offline) throw IOException("no network")
        val uri = URI(request.url)
        val path = uri.rawPath
        val query = uri.rawQuery.orEmpty()
        val parts = path.split('/').filter { it.isNotEmpty() }.map { URLDecoder.decode(it, "UTF-8") }
        val body by lazy { TickJson.parseToJsonElement(request.body ?: "{}") as JsonObject }
        val get = request.method == "GET"
        if (!get) asked += request.method + " " + path
        return when {
            get && path == "/config.js" ->
                HttpResponse(200, """export default {"timeZone":"Europe/Amsterdam","userId":"u1","userName":"Sam","celebration":"$celebration","openSignup":$public,"attachments":${files.isNotEmpty()}};""" + "\n")
            get && parts.size == 3 && parts[1] == "attachments" -> contents[parts[2]]?.let { HttpResponse(200, "", bytes = it) } ?: refusal(404, "err.not_found", "Not found")
            get && path == "/api/shares/people" -> HttpResponse(200, JsonArray(people.map(::person)).toString())
            get && path == "/api/shares/incoming" -> HttpResponse(200, JsonArray(invites.map { (id, from, title) ->
                buildJsonObject {
                    put("id", id)
                    put("mode", "shared")
                    put("from", buildJsonObject { put("name", from.name) })
                    put("task", buildJsonObject { put("title", title); put("subtasks", 0) })
                }
            }).toString())
            get && path == "/api/shared-lists/incoming" -> HttpResponse(200, JsonArray(listInvites.map { (id, from, name) ->
                buildJsonObject { put("id", id); put("name", name); put("from", buildJsonObject { put("name", from.name) }); put("open", 2) }
            }).toString())
            // What was ticked in the shared lists, by whom.
            get && path == "/api/tasks" && "shared_done=1" in query ->
                HttpResponse(200, JsonArray(tasks("done=1").filter { it.text("list") in lists && it.text("parent_id") == null }).toString())
            get && path == "/api/tasks" && "deleted=1" !in query && "q=" !in query -> HttpResponse(200, JsonArray(tasks(query)).toString())
            get && path == "/api/lists" -> {
                val all = TickJson.parseToJsonElement(inner.send(request).body) as JsonArray
                HttpResponse(200, JsonArray(all.map { el -> JsonObject((el as JsonObject) + ("shared" to (lists[el.text("name")]?.let(::shared) ?: JsonNull))) }).toString())
            }

            // ── a shared task ──
            // `POST /api/shares` and `switchMode` of src/shares.ts: shared or a copy, and from the one into the other.
            request.method == "POST" && path == "/api/shares" -> {
                invited += body
                addressNeeded(body)?.let { return it }
                val to = whom(body) ?: return unknown
                val task = body.text("task_id")!!
                val copy = body.text("mode") == "copy"
                val on = shares.getOrPut(task) { ArrayList() }
                val sent = copies.getOrPut(task) { ArrayList() }
                val exists = refusal(409, "err.share_exists", t("This task is already shared with that person.", "Deze taak is al met die persoon gedeeld."))
                val hasCopy = refusal(409, "err.copy_exists", t("That person already has a copy of this task.", "Die persoon heeft al een kopie van deze taak."))
                val shared = on.firstOrNull { it.person.id == to.id }
                val copied = sent.firstOrNull { it.person.id == to.id }
                when {
                    shared != null && !copy -> exists
                    // A waiting invitation becomes the other form; someone who joined gets a copy only after a yes.
                    shared != null && shared.status != "accepted" -> {
                        on.remove(shared)
                        sent += Copy(to, taken = false)
                        HttpResponse(200, """{"ok":true,"status":"pending","mode":"copy","changed":"mode"}""")
                    }
                    shared != null && body.flag("convert") != true ->
                        refusal(428, "err.share_to_copy_confirm", t("They get a copy of their own. Confirm first.", "Die persoon krijgt een eigen kopie. Bevestig dat eerst."))
                    shared != null -> {
                        on.remove(shared)
                        sent += Copy(to, taken = true)
                        HttpResponse(200, """{"ok":true,"changed":"copy"}""")
                    }
                    copied != null && (copy || copied.taken) -> hasCopy
                    copied != null -> {
                        sent.remove(copied)
                        on += Member("s" + (100 + ++ids), to, "pending")
                        HttpResponse(200, """{"ok":true,"status":"pending","mode":"shared","changed":"mode"}""")
                    }
                    copy -> {
                        sent += Copy(to, taken = false)
                        HttpResponse(201, ok.body)
                    }
                    else -> {
                        on += Member("s" + (100 + ++ids), to, "pending")
                        HttpResponse(201, ok.body)
                    }
                }
            }
            request.method == "POST" && parts.size == 4 && parts[1] == "shares" -> {
                val invite = invites.firstOrNull { it.first == parts[2] }
                    ?: return refusal(410, "err.share_gone", t("This task no longer exists.", "Deze taak bestaat niet meer."))
                invites.remove(invite)
                if (parts[3] == "accept") {
                    // It lands in the Inbox, as a task of its owner that Sam is on.
                    add("got-" + invite.first, invite.third)
                    theirs["got-" + invite.first] = invite.second to mutableListOf(Member("m-" + invite.first, sam, "accepted"))
                }
                ok
            }
            request.method == "DELETE" && parts.size == 3 && parts[1] == "shares" -> {
                // The owner takes someone off, or Sam stops sharing someone else's task: that task is gone here.
                shares.values.forEach { on -> on.removeAll { it.shareId == parts[2] } }
                theirs.entries.firstOrNull { (_, v) -> v.second.any { it.shareId == parts[2] && it.person.id == sam.id } }?.let { (id, _) ->
                    theirs.remove(id)
                    inner.send(HttpRequest("DELETE", "$BASE/api/tasks/$id?purge=1"))
                }
                ok
            }

            // ── reporting and blocking (src/reports.ts, src/blocks.ts): only on a public Tick, and only what someone else shares ──
            request.method == "POST" && (path == "/api/reports" || path == "/api/blocks") -> {
                if (!public) return refusal(404, "err.not_found", "Not found")
                lastReport = body
                // The server looks up itself who it is about; for a file that is who added it.
                val file = body.text("attachment_id")
                val id = body.text("task_id") ?: files.entries.firstOrNull { (_, on) -> on.any { it.text("id") == file } }?.key
                val invite = invites.firstOrNull { it.first == body.text("share_id") }
                val listInvite = listInvites.firstOrNull { it.first == body.text("list_id") }
                val list = lists.values.firstOrNull { it.id == body.text("list_id") && !it.mine }
                val owner = invite?.second ?: listInvite?.second ?: list?.owner ?: theirs[id]?.first
                    ?: return refusal(400, "err.report_own", t("You cannot report your own content.", "Je kunt je eigen inhoud niet melden."))
                val report = path == "/api/reports"
                if (report) reports += (file ?: id ?: invite?.first ?: listInvite?.first ?: list!!.id) to body.text("reason").orEmpty()
                if (!report || body.flag("block") == true) blocked += owner
                // The sharing ends for Sam: the task, the list or the invitation is gone here.
                invites.remove(invite)
                listInvites.remove(listInvite)
                val gone = if (list != null) tasks("list=" + java.net.URLEncoder.encode(list.name, "UTF-8")).map { it.text("id") } else listOfNotNull(id)
                if (list != null) lists.remove(list.name)
                for (task in gone) {
                    theirs.remove(task)
                    inner.send(HttpRequest("DELETE", "$BASE/api/tasks/$task?purge=1"))
                }
                HttpResponse(if (report) 201 else 200, ok.body)
            }

            // ── a shared list ──
            request.method == "POST" && path == "/api/shared-lists" -> {
                addressNeeded(body)?.let { return it }
                val to = whom(body) ?: return unknown
                val name = body.text("name")!!
                val list = lists.getOrPut(name) { SharedList("sl" + (100 + ++ids), name, mine = true, owner = sam, members = ArrayList()) }
                if (list.members.any { it.person.id == to.id }) {
                    return refusal(409, "err.list_member_exists", t("That person is already in this list or has been invited.", "Die persoon zit al in deze lijst of is al uitgenodigd."))
                }
                list.members += Member("", to, "pending")
                HttpResponse(201, ok.body)
            }
            request.method == "POST" && parts.size == 4 && parts[1] == "shared-lists" -> {
                val invite = listInvites.firstOrNull { it.first == parts[2] } ?: return refusal(404, "err.not_found", "Not found")
                listInvites.remove(invite)
                if (parts[3] == "accept") {
                    lists[invite.third] = SharedList(invite.first, invite.third, mine = false, owner = invite.second, members = mutableListOf(Member("", sam, "accepted"), Member("", alex, "accepted")))
                    add("tent", t("Check the tent", "Tent nakijken"), invite.third)
                    add("stove", t("Buy gas for the stove", "Gas kopen voor het brandertje"), invite.third)
                }
                ok
            }
            request.method == "DELETE" && parts.size == 5 && parts[1] == "shared-lists" && parts[3] == "members" -> {
                val list = lists.values.firstOrNull { it.id == parts[2] } ?: return refusal(404, "err.not_found", "Not found")
                if (parts[4] == sam.id) {
                    if (list.mine) return refusal(400, "err.shared_list_owner_leave", t("The owner cannot leave the list. Delete it instead.", "De eigenaar kan de lijst niet verlaten. Verwijder hem in plaats daarvan."))
                    // Leaving: the list and its tasks are gone here.
                    lists.remove(list.name)
                    for (task in tasks("list=" + java.net.URLEncoder.encode(list.name, "UTF-8"))) inner.send(HttpRequest("DELETE", "$BASE/api/tasks/${task.text("id")}?purge=1"))
                } else {
                    list.members.removeAll { it.person.id == parts[4] }
                }
                ok
            }
            request.method == "PATCH" && parts.size == 4 && parts[1] == "shared-lists" && parts[3] == "me" -> {
                lists.values.firstOrNull { it.id == parts[2] }?.notify = body.flag("notify_done") == true
                ok
            }
            request.method == "POST" && path == "/api/lists/clear-done" -> {
                val done = tasks("done=1").filter { it.text("list") == body.text("name") && it.text("parent_id") == null }
                for (task in done) inner.send(HttpRequest("DELETE", "$BASE/api/tasks/${task.text("id")}"))
                HttpResponse(200, """{"deleted":${done.size}}""")
            }

            // ── a task: taking it on, and who ticked it ──
            request.method == "PATCH" && parts.size == 3 && parts[1] == "tasks" -> {
                val id = parts[2]
                body.flag("claimed")?.let { on ->
                    val by = claimed[id]
                    if (by != null && by.id != sam.id) return refusal(403, "err.claimed", t("${by.name} is already on this.", "${by.name} pakt dit al op."))
                    if (on) claimed[id] = sam else claimed.remove(id)
                }
                body.flag("done")?.let { done -> if (done) doneBy[id] = sam else doneBy.remove(id) }
                val res = inner.send(request)
                if (res.status == 200) HttpResponse(200, decorate(TickJson.parseToJsonElement(res.body) as JsonObject).toString()) else res
            }
            else -> inner.send(request)
        }
    }

    private companion object {
        const val BASE = SampleTick.BASE
    }
}

/**
 * A [SampleTick] with [ShareServer] in front of it, after one round of what sharing fetches: the people, the
 * invitations and what was ticked in the shared lists. The features hear what the server said, as in the app.
 *
 * @param setup changes the server before the app looks at it (a Tick for one person, no invitations, …).
 */
internal class ShareTick(lang: String = "en", setup: ShareServer.() -> Unit = {}) {
    lateinit var share: ShareServer
        private set
    val tick = SampleTick(lang, wrap = { inner -> ShareServer(inner, lang).also { it.setup(); share = it } })

    init {
        again()
    }

    /** Another round: the tasks and lists, what sharing keeps, and the features' view of the server. */
    fun again() = runBlocking {
        tick.repo.refresh()
        tick.repo.sharing.refresh()
        tick.features.setServerConfig(tick.repo.serverConfig.first())
    }

    fun open(): List<Task> = runBlocking { tick.repo.openTasks.first() }
}
