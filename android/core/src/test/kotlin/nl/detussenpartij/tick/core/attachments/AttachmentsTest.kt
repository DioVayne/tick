package nl.detussenpartij.tick.core.attachments

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.refusal
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant

/**
 * The attachments of a task through the repository, against a small server that answers as src/attachments.ts does.
 * Each test names what it mirrors in public/attachments.js (the web app) or src/attachments.ts (the server).
 */
class AttachmentsTest {
    private val dir: File = Files.createTempDirectory("tick-att").toFile()

    @After fun clean() {
        dir.deleteRecursively()
    }

    private fun file(name: String, text: String = "hello"): File = File(dir, name).also { it.writeText(text) }

    private fun meta(id: String, name: String, mime: String = "text/plain", size: Int = 5, width: Int? = null, height: Int? = null): JsonObject = buildJsonObject {
        put("id", id)
        put("name", name)
        put("mime", mime)
        put("size", size)
        if (width != null) put("width", width) else put("width", null as Int?)
        if (height != null) put("height", height) else put("height", null as Int?)
        put("created_at", "2030-01-07T09:00:00.000Z")
        put("user_id", "u1")
    }

    private fun attached(id: String, vararg list: JsonObject): JsonObject = task(id, "attachments" to JsonArray(list.toList()))

    /** A phone that has the task [id] with [list] as its attachments, as the server gave it. */
    private fun rig(id: String = "a", vararg list: JsonObject): Rig = Rig().also { rig ->
        runBlocking {
            rig.repo.load()
            rig.server.put(attached(id, *list))
            rig.repo.refresh()
            rig.transport.clear()
        }
    }

    private suspend fun Rig.of(id: String): List<Attachment> = Attachment.of(repo.task(id)!!)
    private suspend fun Rig.waiting(): Int = store.read { it.ops() }.size

    // ---------- what a task has ----------

    /** `isImage` and `task.attachments` in attachments.js; the order is the server's (the order they were added in). */
    @Test fun `the attachments of a task are read in the server's order, a picture is one of the viewable types`() {
        val t = attached(
            "a",
            meta("1", "notes.txt"),
            meta("2", "photo.jpg", "image/jpeg", 2048, 1600, 1200),
            meta("3", "drawing.svg", "image/svg+xml"),
            meta("4", "scan.heic", "image/heic"),
            meta("5", "moving.gif", "image/gif"),
        ).asTask()
        val list = Attachment.of(t)
        assertEquals(listOf("1", "2", "3", "4", "5"), list.map { it.id })
        assertEquals(listOf(false, true, false, false, true), list.map { it.isImage })
        assertEquals(Attachment("2", "photo.jpg", "image/jpeg", 2048, 1600, 1200, Instant.parse("2030-01-07T09:00:00Z"), "u1"), list[1])
        assertNull("a file has no size in pixels", list[0].width)
        assertEquals(5, Attachment.count(t))
    }

    /** `(task.attachments ?? []).length` in render.js: nearly every task has none, and that costs no parsing. */
    @Test fun `a task without attachments counts none, with or without the field`() {
        assertEquals(0, Attachment.count(task("a").asTask()))
        assertEquals(0, Attachment.count(attached("a").asTask()))
        assertEquals(emptyList<Attachment>(), Attachment.of(attached("a").asTask()))
        // A title that happens to say it is not an attachment.
        assertEquals(0, Attachment.count(task("a", "title" to str("\"attachments\":[{")).asTask()))
    }

    // ---------- upload ----------

    /** `send` in attachments.js: POST /api/tasks/:id/attachments?name=&w=&h=, the file as the body, its type as Content-Type. */
    @Test fun `an upload sends the file with its name, type and size in pixels, and the task has it at once`() = runBlocking {
        val rig = rig("a")
        var sent: HttpRequest? = null
        rig.server.intercept = { r ->
            if (r.method == "POST" && "/attachments" in r.url) {
                sent = r
                r.onSent?.invoke(2, 4)
                r.onSent?.invoke(4, 4)
                json(meta("att-1", "garden plan.jpg", "image/jpeg", 4, 800, 600).toString(), 201)
            } else null
        }
        val heard = ArrayList<Float>()
        val res = rig.repo.attachments.upload("a", file("out.jpg", "abcd"), "garden plan.jpg", "image/jpeg", 800, 600) { heard += it }
        assertEquals("att-1", (res as AttachResult.Ok).attachment?.id)
        assertEquals("POST /api/tasks/a/attachments?name=garden%20plan.jpg&w=800&h=600", sent!!.line())
        assertEquals("image/jpeg", sent!!.headers["Content-Type"])
        assertEquals("Bearer tick_test", sent!!.headers["Authorization"])
        assertEquals("abcd", sent!!.file!!.readText())
        assertNull("the file is the body, nothing else", sent!!.body)
        assertEquals(listOf(0.5f, 1f), heard)
        // On the phone at once, from the server's answer; nothing waits to be sent (attachments is the server's field).
        assertEquals(listOf("att-1"), rig.of("a").map { it.id })
        assertEquals(0, rig.waiting())
        assertEquals(0, rig.state().waiting)
    }

    @Test fun `a file has no size in pixels in its upload, and a second attachment comes after the first`() = runBlocking {
        val rig = rig("a", meta("att-1", "first.txt"))
        var line = ""
        rig.server.intercept = { r ->
            if (r.method == "POST" && "/attachments" in r.url) {
                line = r.line()
                json(meta("att-2", "second.txt").toString(), 201)
            } else null
        }
        assertTrue(rig.repo.attachments.upload("a", file("second.txt"), "second.txt", "text/plain") is AttachResult.Ok)
        assertEquals("POST /api/tasks/a/attachments?name=second.txt", line)
        assertEquals(listOf("att-1", "att-2"), rig.of("a").map { it.id })
    }

    /** `&key=`: the same file once more. A server that knows it gives what it has (200), or says that it is still storing it (409). */
    @Test fun `an upload carries its key, and what the server has already counts as arrived`() = runBlocking {
        val rig = rig("a", meta("att-1", "first.txt"))
        var line = ""
        var answer = json("""{"error":"Busy","key":"err.whatever","vars":{}}""", 409)
        rig.server.intercept = { r -> if (r.method == "POST") answer.also { line = r.line() } else null }
        suspend fun send() = rig.repo.attachments.upload("a", file("first.txt"), "first.txt", "text/plain", key = "0b1c2d3e-0000-4000-8000-000000000001")
        val busy = send() as AttachResult.Refused
        assertEquals("POST /api/tasks/a/attachments?name=first.txt&key=0b1c2d3e-0000-4000-8000-000000000001", line)
        assertTrue("not a no", busy.storing && busy.passing)
        answer = json(meta("att-1", "first.txt").toString(), 200)
        assertTrue(send() is AttachResult.Ok)
        assertEquals("once", listOf("att-1"), rig.of("a").map { it.id })
    }

    /** The server's refusals (src/attachments.ts): too big 413, the account's room 413, 20 per task 400; each with its key and number. */
    @Test fun `a refused upload gives the server's key and numbers, and the task stays as it was`() = runBlocking {
        val rig = rig("a", meta("att-1", "first.txt"))
        val answers = listOf(
            413 to """{"error":"This file is too big (at most 2 MB).","key":"err.file_too_big","vars":{"max":2}}""",
            413 to """{"error":"Your storage is full","key":"err.storage_full","vars":{"max":3}}""",
            400 to """{"error":"A task can have at most 20 attachments.","key":"err.too_many_files","vars":{"max":20}}""",
            411 to """{"error":"The size of the file is missing.","key":"err.length_required","vars":{}}""",
            403 to """{"error":"Not allowed","key":"err.forbidden","vars":{}}""",
        )
        for ((status, body) in answers) {
            rig.server.intercept = { r -> if (r.method == "POST") json(body, status) else null }
            val res = rig.repo.attachments.upload("a", file("x.bin"), "x.bin", "application/octet-stream") as AttachResult.Refused
            assertEquals(status, res.status)
            assertTrue(body, res.error.key!! in body)
        }
        rig.server.intercept = { r -> if (r.method == "POST") json("""{"error":"too big","key":"err.file_too_big","vars":{"max":2}}""", 413) else null }
        val tooBig = rig.repo.attachments.upload("a", file("x.bin"), "x.bin", "") as AttachResult.Refused
        assertEquals(ServerError("err.file_too_big", mapOf("max" to "2"), "too big"), tooBig.error)
        assertEquals("a file without a type goes as plain bytes", "application/octet-stream", rig.transport.requests.last().headers["Content-Type"])
        assertEquals(listOf("att-1"), rig.of("a").map { it.id })
        assertEquals(0, rig.waiting())
    }

    /** A streamed upload that the server answers with 401 has no body to read: the result still says "not logged in". */
    @Test fun `a 401 to an upload is a refusal with the key for not logged in`() = runBlocking {
        val rig = rig("a")
        rig.server.intercept = { r -> if (r.method == "POST") HttpResponse(401, "") else null }
        val res = rig.repo.attachments.upload("a", file("x.txt"), "x.txt", "text/plain") as AttachResult.Refused
        assertEquals(401, res.status)
        assertEquals("err.unauthorized", res.error.key)
    }

    /** `addFiles`: without a connection nothing is sent and nothing is kept for later. */
    @Test fun `without a connection an upload is Offline and nothing is queued`() = runBlocking {
        val rig = rig("a")
        rig.server.offline = true
        assertEquals(AttachResult.Offline, rig.repo.attachments.upload("a", file("x.txt"), "x.txt", "text/plain"))
        assertEquals(emptyList<Attachment>(), rig.of("a"))
        assertEquals(0, rig.waiting())
        assertEquals(AttachResult.Offline, Rig(account = null).repo.attachments.upload("a", file("y.txt"), "y.txt", "text/plain"))
    }

    // ---------- delete ----------

    /** `removeAttachment`: DELETE /api/attachments/:id, and a 404 (already gone) counts as deleted. */
    @Test fun `deleting takes the attachment off the task, also when the server no longer has it`() = runBlocking {
        val rig = rig("a", meta("att-1", "first.txt"), meta("att-2", "second.txt"), meta("att-3", "third.txt"))
        val lines = ArrayList<String>()
        rig.server.intercept = { r -> if (r.method == "DELETE") { lines += r.line(); json("""{"ok":true}""") } else null }
        assertEquals(AttachResult.Ok(), rig.repo.attachments.delete("a", "att-2"))
        assertEquals(listOf("DELETE /api/attachments/att-2"), lines)
        assertEquals(listOf("att-1", "att-3"), rig.of("a").map { it.id })
        rig.server.intercept = { r -> if (r.method == "DELETE") refusal(404, "err.not_found") else null }
        assertEquals(AttachResult.Ok(), rig.repo.attachments.delete("a", "att-1"))
        assertEquals(listOf("att-3"), rig.of("a").map { it.id })
        assertEquals(0, rig.waiting())
    }

    @Test fun `a delete the server refuses or that has no connection leaves the attachment`() = runBlocking {
        val rig = rig("a", meta("att-1", "first.txt"))
        rig.server.intercept = { r -> if (r.method == "DELETE") refusal(403, "err.forbidden") else null }
        val refused = rig.repo.attachments.delete("a", "att-1") as AttachResult.Refused
        assertEquals(403, refused.status)
        assertEquals("err.forbidden", refused.error.key)
        rig.server.intercept = { null }
        rig.server.offline = true
        assertEquals(AttachResult.Offline, rig.repo.attachments.delete("a", "att-1"))
        assertEquals(listOf("att-1"), rig.of("a").map { it.id })
        assertEquals(0, rig.waiting())
    }

    // ---------- the file itself ----------

    /** `src(a)` in attachments.js: GET /api/attachments/:id; here with the key of the app instead of the cookie. */
    @Test fun `a download saves the file, and a failure leaves nothing behind`() = runBlocking {
        val rig = rig("a", meta("att-1", "first.txt"))
        var asked: HttpRequest? = null
        rig.server.intercept = { r ->
            if (r.method == "GET" && "/api/attachments/" in r.url) {
                asked = r
                HttpResponse(200, "", bytes = "the file".toByteArray())
            } else null
        }
        val into = File(dir, "cache/owner/att-1/first.txt")
        assertEquals(AttachResult.Ok(), rig.repo.attachments.download("att-1", into))
        assertEquals("the file", into.readText())
        assertEquals("GET /api/attachments/att-1", asked!!.line())
        assertEquals("Bearer tick_test", asked!!.headers["Authorization"])
        assertEquals(listOf("first.txt"), into.parentFile!!.list()!!.toList())

        val gone = File(dir, "cache/owner/att-9/gone.txt")
        rig.server.intercept = { r -> if ("/api/attachments/" in r.url) refusal(404, "err.not_found") else null }
        assertEquals("err.not_found", (rig.repo.attachments.download("att-9", gone) as AttachResult.Refused).error.key)
        assertFalse(gone.exists())
        rig.server.offline = true
        assertEquals(AttachResult.Offline, rig.repo.attachments.download("att-9", gone))
        assertEquals(emptyList<String>(), gone.parentFile!!.list()!!.toList())
    }

    /** `load()` after an upload or a delete: the server has the last word. */
    @Test fun `refresh brings what the server has`() = runBlocking {
        val rig = rig("a", meta("att-1", "first.txt"))
        rig.server.put(attached("a", meta("att-1", "first.txt"), meta("att-7", "from the web app.pdf", "application/pdf")))
        rig.repo.attachments.refresh()
        assertEquals(listOf("att-1", "att-7"), rig.of("a").map { it.id })
    }

    // ---------- the limit and the folder ----------

    /** `(CONFIG.maxUploadMb || 10)` in attachments.js. */
    @Test fun `the largest upload comes from the server's settings, 10 MB when they do not say`() = runBlocking {
        assertEquals(10, Attachments.maxMbOf(null))
        assertEquals(10, Attachments.maxMbOf("""{"timeZone":"Europe/Amsterdam"}"""))
        assertEquals(10, Attachments.maxMbOf("""{"maxUploadMb":0}"""))
        assertEquals(10, Attachments.maxMbOf("not json"))
        assertEquals(25, Attachments.maxMbOf("""{"attachments":true,"maxUploadMb":25}"""))
        assertEquals(10, rig("a").repo.attachments.maxUploadMb())
    }

    @Test fun `the folder of an account is the same for the same person and Tick, and another for anyone else`() = runBlocking {
        val sam = Attachments.ownerKey(Account("https://tick.test", "tick_one", "u1"))
        assertEquals("another key of the same person", sam, Attachments.ownerKey(Account("https://tick.test", "tick_two", "u1")))
        assertTrue(sam, Regex("[0-9a-f]{16}").matches(sam))
        assertFalse(sam == Attachments.ownerKey(Account("https://tick.test", "tick_one", "u2")))
        assertFalse(sam == Attachments.ownerKey(Account("https://other.test", "tick_one", "u1")))
        assertEquals(sam, rig("a").repo.attachments.owner())
        assertNull(Rig(account = null).repo.attachments.owner())
    }
}
