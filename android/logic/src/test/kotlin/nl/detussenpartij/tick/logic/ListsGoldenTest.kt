package nl.detussenpartij.tick.logic

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test

/** [Lists] against public/lists.js (golden/lists.json). */
class ListsGoldenTest {
    private val golden = Golden.load("lists")

    private data class Task(override val id: String, override val list: String, override val done: Boolean, override val parentId: String?, val json: JsonObject) : ListTask

    private fun task(o: JsonObject) = Task(
        id = (o.getValue("id") as JsonPrimitive).content,
        list = (o.getValue("list") as JsonPrimitive).content,
        done = Golden.truthy(o["done"]),
        parentId = o["parent_id"].takeUnless { it == null || it is JsonNull }?.let { (it as JsonPrimitive).content },
        json = o,
    )

    private fun text(el: JsonElement?): String? = el.takeUnless { it == null || it is JsonNull }?.let { (it as JsonPrimitive).content }

    /** `normName`. */
    @Test fun norm() = golden.each("norm") { c -> c.expect(Lists.normName(c.stringOrNull("name"))) }

    /** `sameName`, both ways round. */
    @Test fun same() = golden.each("same") { c ->
        c.expect(Lists.sameName(c.string("a"), c.string("b")))
        c.expect(Lists.sameName(c.string("b"), c.string("a")))
    }

    /** `findList`. */
    @Test fun find() = golden.each("find") { c -> c.expect(Lists.findList(c.strings("names"), c.string("name"))) }

    /** `pillTarget`. */
    @Test fun pill() = golden.each("pill") { c ->
        val v = c.obj("view")
        val view = ListView(text(v["list"]), Golden.truthy(v["showDone"]), Golden.truthy(v["showTrash"]), Golden.truthy(v["showToday"]))
        c.expect(Lists.pillTarget(c.string("name"), c.strings("names"), view))
    }

    /** `mergeLists`; what the server says about sharing is passed on as it came. */
    @Test fun merge() = golden.each("merge") { c ->
        val server = c.objects("server").map { ServerList(text(it["name"])!!, text(it["id"]), it["shared"].takeUnless { s -> s == null || s is JsonNull }) }
        val got = Lists.mergeLists(server, c.objects("tasks").map(::task), c.strings("extra"))
        c.expect(got.map { e -> listOfNotNull("name" to e.name, "open" to e.open, e.id?.let { "id" to it }, e.shared?.let { "shared" to it }).toMap() })
    }

    /** `applyListOp`: the tasks that are left, each as it was but for its list. */
    @Test fun ops() = golden.each("ops") { c ->
        val o = c.obj("op")
        val op = if (text(o["type"]) == "list-rename") ListOp.Rename(text(o["from"])!!, text(o["to"])!!) else ListOp.Delete(text(o["name"])!!, deleteTasks = text(o["tasks"]) != "inbox")
        val got = Lists.applyListOp(c.objects("tasks").map(::task), op) { t, list -> t.copy(list = list, json = JsonObject(t.json + ("list" to JsonPrimitive(list)))) }
        c.expect(got.map { it.json })
    }

    /** `listColor` of every name, and [Lists.colors] for all of them at once. */
    @Test fun colors() = golden.each("colors") { c ->
        val names = c.strings("names")
        val expect = c.obj("expect")
        c.expect(expect.keys.associateWith { Lists.color(it, names) })
        // All at once gives the same as one by one, for the names that are in the list and are not the Inbox.
        val all = Lists.colors(names)
        for (name in names) if (Lists.normName(name) != Lists.INBOX) org.junit.Assert.assertEquals("${c.label} $name", text(expect[name]), all[name])
        org.junit.Assert.assertEquals(c.label, names.filter { Lists.normName(it) != Lists.INBOX }.toSet(), all.keys)
    }
}
