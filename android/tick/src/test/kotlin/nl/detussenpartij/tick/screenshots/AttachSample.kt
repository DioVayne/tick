package nl.detussenpartij.tick.screenshots

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.net.Uri
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.FileProvider
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.feature.attachments.AttachOpen
import nl.detussenpartij.tick.feature.attachments.AttachPaths
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import kotlin.concurrent.thread

/**
 * A Tick server that keeps files, in front of the [SampleServer] (which answers the rest): `attachments` in
 * `/config.js`, the attachments of each task in the task lists, and the routes of src/attachments.ts answered as the
 * server does for the plain cases (upload, the file itself, delete; too big, 20 per task, no such task).
 */
internal class AttachServer(private val inner: SampleServer) : HttpTransport {
    class Stored(val taskId: String, val meta: JsonObject, val bytes: ByteArray)

    /** What the server keeps, by attachment id, in the order it was added. */
    val files = LinkedHashMap<String, Stored>()

    /** `MAX_UPLOAD_MB`. */
    @Volatile var maxUploadMb = 10

    /** False: a Tick that keeps no files (no `attachments` in its settings). */
    @Volatile var on = true

    /** When set: the answer to every upload (the account is full, the server has a bad moment). */
    @Volatile var refuse: HttpResponse? = null

    /** Called for every upload before it is answered: a test looks at the screen while the file is on its way. */
    @Volatile var onUpload: (HttpRequest) -> Unit = {}

    /** A server that knows `key`: a file that comes again with the key it had is not stored again. */
    @Volatile var knowsKeys = false

    /** When true for an upload: the server did what it does, and its answer never comes. */
    @Volatile var losesAnswer: (HttpRequest) -> Boolean = { false }

    /** When true for an upload: the server has all of it and goes on storing it until [stored]; no answer comes. */
    @Volatile var staysStoring: (HttpRequest) -> Boolean = { false }

    /** The server cannot give any file now. */
    @Volatile var noDownloads = false

    /** The keys the uploads came with, in order; null: without one. */
    val keys: MutableList<String?> = ArrayList()

    // By task and key: the attachment, or null while it is still being stored.
    private val byKey = HashMap<String, String?>()
    private val storing = ArrayList<() -> Unit>()

    /** What was still being stored is there now. */
    @Synchronized
    fun stored() {
        storing.forEach { it() }
        storing.clear()
    }

    /** What the app asked of the attachment routes, as "POST /api/tasks/parcel/attachments?name=…"; the key is in [keys]. */
    val asked: MutableList<String> = ArrayList()

    private var ids = 0

    private companion object {
        /** The route a file is uploaded to; its group is the task. */
        val UPLOAD = Regex("^/api/tasks/([^/]+)/attachments$")
        val UUID_TEXT = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
    }

    /** Puts a file on a task as if it was uploaded before; returns its id. */
    @Synchronized
    fun put(taskId: String, name: String, mime: String, bytes: ByteArray, width: Int? = null, height: Int? = null): String {
        val id = "att-${++ids}"
        files[id] = Stored(
            taskId,
            buildJsonObject {
                put("id", id)
                put("name", name)
                put("mime", mime)
                put("size", bytes.size)
                if (width != null) put("width", width) else put("width", JsonNull)
                if (height != null) put("height", height) else put("height", JsonNull)
                put("created_at", IsoTime.format(NOW))
                put("user_id", "u1")
            },
            bytes,
        )
        return id
    }

    @Synchronized
    fun of(taskId: String): List<JsonObject> = files.values.filter { it.taskId == taskId }.map { it.meta }

    private fun refusal(status: Int, key: String, text: String, max: Int? = null) =
        HttpResponse(status, buildJsonObject { put("error", text); put("key", key); put("vars", buildJsonObject { if (max != null) put("max", max) }) }.toString())

    override fun send(request: HttpRequest): HttpResponse {
        if (inner.offline) throw IOException("no network")
        // A file on its way: part of it is sent, then the test may look (or hold it there). That is before the lock of
        // the answer: a server goes on answering others while one upload takes its time.
        val file = request.file
        if (request.method == "POST" && file != null && UPLOAD.matches(URI(request.url).rawPath)) {
            // What was sent is reported from a thread of its own, as a network stack does. In these tests whoever
            // listens is woken on the thread that reports; from the thread that sends, the screen would only hear of
            // it after the answer, and a test that holds the answer would see an empty bar.
            thread(name = "attach-server-progress") { request.onSent?.invoke(file.length() * 2 / 5, file.length()) }.join()
            onUpload(request)
            return answer(request).also { if (losesAnswer(request)) throw IOException("the answer is lost") }
        }
        return answer(request)
    }

    @Synchronized
    private fun answer(request: HttpRequest): HttpResponse {
        val uri = URI(request.url)
        val path = uri.rawPath
        val query = uri.rawQuery.orEmpty()
        val params = query.split('&').filter { '=' in it }.associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        val upload = UPLOAD.find(path)
        val one = path.removePrefix("/api/attachments/").takeIf { path.startsWith("/api/attachments/") }
        if (upload != null || one != null) asked += "${request.method} $path${if (query.isEmpty()) "" else "?${query.substringBefore("&key=")}"}"
        return when {
            request.method == "GET" && path == "/config.js" && on ->
                HttpResponse(200, """export default {"timeZone":"Europe/Amsterdam","userId":"u1","userName":"Sam","attachments":true,"maxUploadMb":$maxUploadMb};""" + "\n")
            // Every task in a list carries its attachments.
            request.method == "GET" && path == "/api/tasks" -> {
                val res = inner.send(request)
                val list = (if (res.status == 200) TickJson.parseToJsonElement(res.body) as? JsonArray else null) ?: return res
                HttpResponse(200, JsonArray(list.map { t -> (t as JsonObject).let { JsonObject(it + ("attachments" to JsonArray(of(it.text("id")!!)))) } }).toString())
            }
            request.method == "POST" && upload != null -> {
                val file = checkNotNull(request.file) { "an attachment goes as a file, not as text" }
                val key = params["key"]
                keys += key
                refuse?.let { return it }
                val taskId = upload.groupValues[1]
                if (!inner.has(taskId)) return refusal(404, "err.not_found", "Not found")
                if (file.length() > maxUploadMb * 1024L * 1024L) return refusal(413, "err.file_too_big", "This file is too big (at most $maxUploadMb MB).", maxUploadMb)
                if (of(taskId).size >= 20) return refusal(400, "err.too_many_files", "A task can have at most 20 attachments.", 20)
                val known = if (knowsKeys && key != null) upload.groupValues[1] + " " + key else null
                if (known != null) {
                    if (!UUID_TEXT.matches(key!!)) return refusal(400, "err.upload_key", "Not a key")
                    if (known in byKey) byKey[known].let { id ->
                        if (id == null) return refusal(409, "err.upload_busy", "Still being stored")
                        // Deleted since: the key is free again.
                        files[id]?.let { return HttpResponse(200, it.meta.toString()) }
                    }
                }
                request.onSent?.invoke(file.length(), file.length())
                val mime = request.headers["Content-Type"] ?: "application/octet-stream"
                val image = mime.startsWith("image/")
                val bytes = file.readBytes()
                val store = {
                    put(taskId, params["name"] ?: "file", mime, bytes, params["w"]?.toIntOrNull()?.takeIf { image }, params["h"]?.toIntOrNull()?.takeIf { image }).also { if (known != null) byKey[known] = it }
                }
                if (staysStoring(request)) {
                    if (known != null) byKey[known] = null
                    storing += { store() }
                    throw IOException("no answer yet")
                }
                val id = store()
                HttpResponse(201, files.getValue(id).meta.toString())
            }
            request.method == "GET" && one != null && noDownloads -> HttpResponse(503, "busy")
            request.method == "GET" && one != null -> files[one]?.let { HttpResponse(200, "", bytes = it.bytes) } ?: refusal(404, "err.not_found", "Not found")
            request.method == "DELETE" && one != null -> if (files.remove(one) != null) HttpResponse(200, """{"ok":true}""") else refusal(404, "err.not_found", "Not found")
            else -> inner.send(request)
        }
    }
}

/** Made-up photos for the screenshots and tests: drawn here, so no real photo (and nothing personal) is in the repo. */
internal object SamplePictures {
    /** A small landscape: sky, a sun and two hills, in colours that follow [seed]. */
    fun bitmap(width: Int, height: Int, seed: Int = 0): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val skies = listOf(0xFF8EC5FC.toInt() to 0xFFE0C3FC.toInt(), 0xFFFFD3A5.toInt() to 0xFFFD6585.toInt(), 0xFFA1FFCE.toInt() to 0xFFFAFFD1.toInt())
        val (top, bottom) = skies[seed % skies.size]
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), top, bottom, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
        paint.color = 0xFFFFF3B0.toInt()
        canvas.drawCircle(width * (0.25f + 0.2f * (seed % 3)), height * 0.3f, height * 0.12f, paint)
        for ((i, color) in listOf(0xFF4F8A6B.toInt(), 0xFF2F5D50.toInt()).withIndex()) {
            paint.color = color
            val base = height * (0.62f + 0.12f * i)
            canvas.drawPath(
                Path().apply {
                    moveTo(0f, base)
                    cubicTo(width * 0.3f, base - height * (0.25f - 0.1f * i), width * 0.6f, base + height * 0.1f, width.toFloat(), base - height * 0.12f)
                    lineTo(width.toFloat(), height.toFloat())
                    lineTo(0f, height.toFloat())
                    close()
                },
                paint,
            )
        }
        return bitmap
    }

    /** A picture of one [colour], so a test sees which one is on the screen. */
    fun plain(colour: Int, side: Int = 300): ByteArray = encoded(Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).also { it.eraseColor(colour) }, Bitmap.CompressFormat.PNG, 100)

    fun jpeg(width: Int, height: Int, seed: Int = 0): ByteArray = encoded(bitmap(width, height, seed), Bitmap.CompressFormat.JPEG, 85)

    fun png(width: Int, height: Int, seed: Int = 0): ByteArray = encoded(bitmap(width, height, seed), Bitmap.CompressFormat.PNG, 100)

    /** A picture of noise: it does not shrink as a PNG, so it is a large file for its size in pixels. */
    fun noisyPng(width: Int, height: Int, clear: Boolean = false): ByteArray {
        val random = java.util.Random(7)
        val pixels = IntArray(width * height) { Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256)) }
        // The top rows see-through, to show what a JPEG makes of that.
        if (clear) for (i in 0 until width * 8) pixels[i] = Color.TRANSPARENT
        return encoded(Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888), Bitmap.CompressFormat.PNG, 100)
    }

    fun encoded(bitmap: Bitmap, format: Bitmap.CompressFormat, quality: Int): ByteArray = ByteArrayOutputStream().also { bitmap.compress(format, quality, it) }.toByteArray()
}

/**
 * Files as the system's pickers hand them to the app: each a `content://` address that the app can read while it
 * lives. Here they are files in the app's own attachments folder, served by the app's own file provider, so the app
 * reads them with the code it uses for a real pick.
 */
internal object Picked {
    private var n = 0

    /**
     * Call before each test. The file provider remembers where the app's cache folder is for as long as the process
     * lives; a real app has one cache folder, but every test gets its own, so what it remembered is forgotten here.
     */
    fun reset() {
        val cache = FileProvider::class.java.getDeclaredField("sCache").also { it.isAccessible = true }.get(null) as MutableMap<*, *>
        synchronized(cache) { cache.clear() }
    }

    fun file(context: Context, name: String, bytes: ByteArray): Uri {
        val file = File(AttachPaths.root(context.cacheDir), "picked/${++n}/$name")
        file.parentFile!!.mkdirs()
        file.writeBytes(bytes)
        return AttachOpen.uri(context, file)
    }

    /** The file behind an address of the app's file provider. */
    fun fileOf(context: Context, uri: Uri): File = File(AttachPaths.root(context.cacheDir), uri.pathSegments.drop(1).joinToString("/"))
}

/**
 * The system's pickers for a test: nothing is launched, each answers at once with what the test put ready. Give it to
 * the screen with `LocalActivityResultRegistryOwner`.
 */
internal class FakePickers(private val context: Context) : ActivityResultRegistryOwner {
    init {
        Picked.reset()
    }

    /** What the photo picker and the file picker give; empty when the user goes back. */
    var next: List<Uri> = emptyList()

    /** The photo the camera app takes; null when the user goes back without one. */
    var photo: ByteArray? = null

    /** The person takes their time in the camera app or over a permission: what they do comes with [answer]. */
    var waits = false
    private var waiting: (() -> Unit)? = null

    /** The camera app or the question closes, and the system tells the app what came of it. */
    fun answer() = checkNotNull(waiting) { "no camera is open" }.invoke()

    /** Where "save as" puts a download; null when the user goes back. */
    var saveTo: Uri? = null

    /** Which pickers were asked, by the name of their contract ("PickMultipleVisualMedia"), with what they were given. */
    val launched: MutableList<String> = ArrayList()

    override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            launched += contract.javaClass.simpleName
            when (contract) {
                is ActivityResultContracts.TakePicture -> {
                    val bytes = photo
                    // The camera app writes to the address it was given.
                    if (bytes != null) Picked.fileOf(context, input as Uri).also { it.parentFile?.mkdirs() }.writeBytes(bytes)
                    val done = { dispatchResult(requestCode, bytes != null); Unit }
                    if (waits) waiting = done else done()
                }
                is ActivityResultContracts.CreateDocument -> dispatchResult(requestCode, saveTo)
                is ActivityResultContracts.RequestMultiplePermissions -> {
                    // What the person answered is read from the phone itself.
                    @Suppress("UNCHECKED_CAST")
                    val done = { dispatchResult(requestCode, (input as Array<String>).associateWith { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }); Unit }
                    if (waits) waiting = done else done()
                }
                else -> dispatchResult(requestCode, next)
            }
        }
    }
}
