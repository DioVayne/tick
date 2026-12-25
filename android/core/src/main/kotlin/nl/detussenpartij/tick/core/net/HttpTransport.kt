package nl.detussenpartij.tick.core.net

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * One HTTP request. Not a data class on purpose: its text form must never show headers (they carry the key or a
 * session cookie).
 *
 * @property bytes a body that is not text (a recording); it goes instead of [body].
 */
class HttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
    val connectTimeoutMs: Int = Api.CONNECT_TIMEOUT_MS,
    val readTimeoutMs: Int = Api.READ_TIMEOUT_MS,
    val bytes: ByteArray? = null,
) {
    override fun toString(): String = "$method $url"
}

/** The answer to an [HttpRequest], whatever its status. Header names are lowercase. */
class HttpResponse(
    val status: Int,
    val body: String,
    val headers: Map<String, List<String>> = emptyMap(),
) {
    /** All values of the header [name] (any case). */
    fun headers(name: String): List<String> = headers[name.lowercase()].orEmpty()

    override fun toString(): String = "HTTP $status"
}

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
            val data = request.bytes ?: request.body?.toByteArray(Charsets.UTF_8)
            if (data != null) {
                // Not in streaming mode: with a streamed body the platform refuses to hand over the answer to a 401
                // ("cannot retry"), and the body of that answer says why the login failed.
                con.doOutput = true
                con.outputStream.use { it.write(data) }
            }
            val status = con.responseCode
            val text = read(if (status >= 400) con.errorStream else con.inputStream)
            val headers = HashMap<String, List<String>>()
            // The status line is in there under a null name.
            for ((name, values) in con.headerFields) if (name != null) headers[name.lowercase()] = values.toList()
            return HttpResponse(status, text, headers)
        } finally {
            con.disconnect()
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
