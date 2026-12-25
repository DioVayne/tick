package nl.detussenpartij.tick.core.testing

import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.core.net.UrlConnectionTransport
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI

/**
 * The app's own transport for tests that run on a computer. One difference: the `HttpURLConnection` of a desktop Java
 * refuses the method PATCH ("Invalid HTTP method"), where Android's sends it (the current app has always sent its
 * PATCHes that way). So here a PATCH goes over a plain socket and everything else through [UrlConnectionTransport].
 */
class JvmTransport : HttpTransport {
    private val real = UrlConnectionTransport()
    private val socket = SocketTransport()
    override fun send(request: HttpRequest): HttpResponse = if (request.method == "PATCH") socket.send(request) else real.send(request)
}

/** HTTP/1.1 by hand, one request per connection, plain `http://` only: enough to talk to a server on this machine. */
class SocketTransport : HttpTransport {
    override fun send(request: HttpRequest): HttpResponse {
        val uri = URI(request.url)
        require(uri.scheme == "http") { "only http:// to a local test server" }
        val port = if (uri.port < 0) 80 else uri.port
        Socket().use { socket ->
            socket.connect(InetSocketAddress(uri.host, port), request.connectTimeoutMs)
            socket.soTimeout = request.readTimeoutMs
            val body = request.body?.toByteArray(Charsets.UTF_8)
            val head = buildString {
                append("${request.method} ${uri.rawPath}${uri.rawQuery?.let { "?$it" }.orEmpty()} HTTP/1.1\r\n")
                append("Host: ${uri.host}:$port\r\nConnection: close\r\n")
                for ((name, value) in request.headers) append("$name: $value\r\n")
                if (body != null) append("Content-Length: ${body.size}\r\n")
                append("\r\n")
            }
            socket.getOutputStream().apply {
                write(head.toByteArray(Charsets.ISO_8859_1))
                if (body != null) write(body)
                flush()
            }
            val input = socket.getInputStream().buffered()
            val status = line(input).split(' ')[1].toInt()
            val headers = HashMap<String, MutableList<String>>()
            while (true) {
                val l = line(input)
                if (l.isEmpty()) break
                headers.getOrPut(l.substringBefore(':').lowercase()) { ArrayList() } += l.substringAfter(':').trim()
            }
            val out = ByteArrayOutputStream()
            if (headers["transfer-encoding"]?.any { it.equals("chunked", true) } == true) {
                while (true) {
                    val size = line(input).substringBefore(';').trim().toInt(16)
                    if (size == 0) break
                    out.write(input.readNBytes(size))
                    line(input)
                }
            } else {
                val length = headers["content-length"]?.firstOrNull()?.toIntOrNull()
                out.write(if (length != null) input.readNBytes(length) else input.readBytes())
            }
            return HttpResponse(status, out.toString("UTF-8"), headers)
        }
    }

    private fun line(input: InputStream): String {
        val out = ByteArrayOutputStream()
        while (true) {
            val c = input.read()
            if (c < 0 || c == '\n'.code) break
            if (c != '\r'.code) out.write(c)
        }
        return out.toString("ISO-8859-1")
    }
}
