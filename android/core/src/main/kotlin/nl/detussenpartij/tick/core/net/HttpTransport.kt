package nl.detussenpartij.tick.core.net

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpRetryException
import java.net.HttpURLConnection
import java.net.URL

/**
 * One HTTP request. Not a data class on purpose: its text form must never show headers (they carry the key or a
 * session cookie).
 *
 * @property bytes a body that is not text (a recording); it goes instead of [body].
 * @property file a body that is a file (an attachment); it goes instead of [body] and [bytes], and is sent as it is
 *   read: never whole in memory. [onSent] hears how far it is (bytes sent, of how many), on the sending thread.
 * @property into where the body of a 2xx answer goes instead of [HttpResponse.body] (a download). The transport
 *   writes the file itself, or hands the body over as [HttpResponse.bytes].
 */
class HttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
    val connectTimeoutMs: Int = Api.CONNECT_TIMEOUT_MS,
    val readTimeoutMs: Int = Api.READ_TIMEOUT_MS,
    val bytes: ByteArray? = null,
    val file: File? = null,
    val onSent: ((sent: Long, total: Long) -> Unit)? = null,
    val into: File? = null,
) {
    override fun toString(): String = "$method $url"
}

/**
 * The answer to an [HttpRequest], whatever its status. Header names are lowercase.
 *
 * @property bytes the body of a download ([HttpRequest.into]) from a transport that does not write files itself (a
 *   test): [Api.download] saves it.
 */
class HttpResponse(
    val status: Int,
    val body: String,
    val headers: Map<String, List<String>> = emptyMap(),
    val bytes: ByteArray? = null,
) {
    /** All values of the header [name] (any case). */
    fun headers(name: String): List<String> = headers[name.lowercase()].orEmpty()

    override fun toString(): String = "HTTP $status"
}

/**
 * This phone could not keep what came in ([HttpRequest.into]): no room, or a name it does not take. Not a problem of
 * the connection, so it is never told as one ([Api.NOT_SAVED]).
 */
class NotSavedException(cause: IOException) : IOException("the file could not be saved", cause)

/**
 * How [Api] reaches the network. One method, so tests answer requests themselves; the app uses
 * [UrlConnectionTransport].
 */
fun interface HttpTransport {
    /** Sends [request] and waits for the answer (blocking: never on the main thread). Throws when no answer came. */
    @Throws(IOException::class)
    fun send(request: HttpRequest): HttpResponse
}

/**
 * [HttpTransport] over the platform's `HttpURLConnection`, as the current app does (no OkHttp). No cookie jar, no
 * redirects followed (a redirect to the login page is not an answer), nothing logged.
 */
class UrlConnectionTransport : HttpTransport {
    override fun send(request: HttpRequest): HttpResponse {
        val con = URL(request.url).openConnection() as HttpURLConnection
        try {
            con.requestMethod = request.method
            con.connectTimeout = request.connectTimeoutMs
            con.readTimeout = request.readTimeoutMs
            con.instanceFollowRedirects = false
            con.useCaches = false
            for ((name, value) in request.headers) con.setRequestProperty(name, value)
            val file = request.file
            val data = if (file != null) null else request.bytes ?: request.body?.toByteArray(Charsets.UTF_8)
            if (file != null) {
                // A file goes as it is read (an attachment can be many megabytes), which also makes the progress
                // real. The price: the platform cannot read the answer to a 401 then (see below).
                val total = file.length()
                con.doOutput = true
                con.setFixedLengthStreamingMode(total)
                try {
                    con.outputStream.use { out ->
                        file.inputStream().use { input ->
                            val buf = ByteArray(16 * 1024)
                            var sent = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                sent += n
                                request.onSent?.invoke(sent, total)
                            }
                        }
                    }
                } catch (e: IOException) {
                    // The server may answer before it has read everything (too big, storage full) and close the
                    // line: its answer is what counts, when there is one.
                    try {
                        con.responseCode
                    } catch (r: HttpRetryException) {
                        return HttpResponse(r.responseCode(), "")
                    } catch (_: IOException) {
                        throw e
                    }
                }
            } else if (data != null) {
                // Not in streaming mode: with a streamed body the platform refuses to hand over the answer to a 401
                // ("cannot retry"), and the body of that answer says why the login failed.
                con.doOutput = true
                con.outputStream.use { it.write(data) }
            }
            val status = try {
                con.responseCode
            } catch (e: HttpRetryException) {
                // A streamed body and a 401: the status is known, its body is not.
                return HttpResponse(e.responseCode(), "")
            }
            val headers = HashMap<String, List<String>>()
            // The status line is in there under a null name.
            for ((name, values) in con.headerFields) if (name != null) headers[name.lowercase()] = values.toList()
            val into = request.into
            if (into != null && status in 200..299) {
                // A download: straight into the file, never whole in memory.
                con.inputStream.use { save(it, into) }
                return HttpResponse(status, "", headers)
            }
            val text = read(if (status >= 400) con.errorStream else con.inputStream)
            return HttpResponse(status, text, headers)
        } finally {
            con.disconnect()
        }
    }

    /** [input] into the file [into]; what goes wrong with the file is a [NotSavedException], with the line it is itself. */
    private fun save(input: InputStream, into: File) {
        fun <T> onPhone(work: () -> T): T = try {
            work()
        } catch (e: IOException) {
            throw NotSavedException(e)
        }
        val out = onPhone { into.outputStream() }
        try {
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                onPhone { out.write(buf, 0, n) }
            }
        } finally {
            onPhone { out.close() }
        }
    }

    private fun read(stream: InputStream?): String {
        if (stream == null) return ""
        stream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
            }
            return out.toString("UTF-8")
        }
    }
}
