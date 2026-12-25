package nl.detussenpartij.tick.core.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.IOException

/**
 * What the server said in an error answer: the body of an `HttpError` (`src/errors.ts`) is
 * `{ "error": text, "key": i18n key, "vars": {…} }`. The app shows [key] in its own language (the keys are those of
 * `public/i18n.js`); [message] is the server's text in the language of the request, for when the app does not know the
 * key.
 */
data class ServerError(
    val key: String? = null,
    val vars: Map<String, String> = emptyMap(),
    val message: String? = null,
) {
    companion object {
        val NONE = ServerError()

        /** Reads an error body; anything that is not the expected JSON gives [NONE]. */
        fun parse(body: String): ServerError {
            val o = try {
                TickJson.parseToJsonElement(body) as? JsonObject
            } catch (_: Exception) {
                null
            } ?: return NONE
            val vars = (o["vars"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.let { k to it.content } }?.toMap().orEmpty()
            return ServerError(o.text("key"), vars, o.text("error"))
        }
    }
}

/** The outcome of one call to the Tick API. */
sealed interface ApiResult {
    /** The server did it (2xx). [body] is the answer as text; [json] the same as JSON, or null when it is not JSON. */
    class Ok(val status: Int, val body: String, private val headers: Map<String, List<String>> = emptyMap()) : ApiResult {
        val json: JsonElement? by lazy {
            try {
                TickJson.parseToJsonElement(body)
            } catch (_: Exception) {
                null
            }
        }
        val obj: JsonObject? get() = json as? JsonObject
        val array: JsonArray? get() = json as? JsonArray

        /** All values of the response header [name] (any case). */
        fun headers(name: String): List<String> = headers[name.lowercase()].orEmpty()

        override fun toString(): String = "Ok($status)"
    }

    /** 401: the key (or the login) is not accepted. With a key that means it was revoked: the app forgets the account. */
    data class Unauthorized(val error: ServerError) : ApiResult

    /** No answer: no connection, a time-out, an address that does not resolve. Try again later. */
    data object Offline : ApiResult

    /** The server said no (another 4xx): trying the same thing again will not help. [error] says why. */
    data class Refused(val status: Int, val error: ServerError) : ApiResult

    /** Anything else: a server error (5xx) or an answer that makes no sense. May work later. */
    data class Failed(val status: Int, val error: ServerError) : ApiResult
}

/** How a call proves who it is. */
sealed interface Auth {
    data object None : Auth

    /** An API key (`Authorization: Bearer tick_…`). */
    class Key(val token: String) : Auth

    /** A session cookie (`tick_session=…`), only during login. */
    class Session(val cookie: String) : Auth
}

/**
 * The Tick API: JSON in, a typed [ApiResult] out. Blocking: call it from a background thread. Never logs, so a key or
 * cookie cannot end up in a log.
 */
class Api(private val transport: HttpTransport) {
    /**
     * [method] [path] on the Tick at [base] (`https://host`, no trailing slash); [path] starts with `/`.
     * [body] is sent as JSON; [headers] are added as they are.
     */
    fun call(
        base: String,
        method: String,
        path: String,
        body: JsonElement? = null,
        auth: Auth = Auth.None,
        headers: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
    ): ApiResult {
        if (base.isEmpty()) return ApiResult.Offline
        val all = LinkedHashMap<String, String>()
        all["Accept"] = "application/json"
        if (body != null) all["Content-Type"] = "application/json"
        when (auth) {
            is Auth.Key -> all["Authorization"] = "Bearer ${auth.token}"
            is Auth.Session -> all["Cookie"] = auth.cookie
            Auth.None -> Unit
        }
        all.putAll(headers)
        return send(HttpRequest(method, base + path, all, body?.toString(), connectTimeoutMs, readTimeoutMs))
    }

    /**
     * `POST` [path] with [data] as the body, as it is (a recording); [contentType] says what it is. The answer is
     * read as that of [call].
     */
    fun upload(
        base: String,
        path: String,
        contentType: String,
        data: ByteArray,
        auth: Auth = Auth.None,
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
    ): ApiResult {
        if (base.isEmpty()) return ApiResult.Offline
        val all = LinkedHashMap<String, String>()
        all["Accept"] = "application/json"
        all["Content-Type"] = contentType
        when (auth) {
            is Auth.Key -> all["Authorization"] = "Bearer ${auth.token}"
            is Auth.Session -> all["Cookie"] = auth.cookie
            Auth.None -> Unit
        }
        return send(HttpRequest("POST", base + path, all, null, connectTimeoutMs, readTimeoutMs, data))
    }

    /**
     * `POST` [path] with the [file] as the body, sent as it is read (an attachment): [onSent] hears how far it is, on
     * the calling thread. The answer is read as that of [call]; a 401 comes without the server's reason.
     */
    fun uploadFile(
        base: String,
        path: String,
        contentType: String,
        file: File,
        auth: Auth = Auth.None,
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = TRANSFER_TIMEOUT_MS,
        onSent: ((sent: Long, total: Long) -> Unit)? = null,
    ): ApiResult {
        if (base.isEmpty()) return ApiResult.Offline
        val all = LinkedHashMap<String, String>()
        all["Accept"] = "application/json"
        all["Content-Type"] = contentType
        authorize(all, auth)
        return send(HttpRequest("POST", base + path, all, null, connectTimeoutMs, readTimeoutMs, file = file, onSent = onSent))
    }

    /**
     * `GET` [path] and saves the body of the answer as [into] (a file of the server, not JSON): [ApiResult.Ok] with
     * an empty body when the file is there, complete. Any other outcome leaves no file behind. When it is this phone
     * that could not keep the file, that is [ApiResult.Failed] with the key [NOT_SAVED], not [ApiResult.Offline].
     */
    fun download(
        base: String,
        path: String,
        into: File,
        auth: Auth = Auth.None,
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = TRANSFER_TIMEOUT_MS,
    ): ApiResult {
        if (base.isEmpty()) return ApiResult.Offline
        val all = LinkedHashMap<String, String>()
        authorize(all, auth)
        // First under another name: a download that stops half-way never looks like the file.
        // That name is short whatever the file is called: a name may be as long as the disk takes.
        val part = File(into.parentFile, Integer.toHexString(into.name.hashCode()) + ".part")
        val res = try {
            part.parentFile?.mkdirs()
            val answer = transport.send(HttpRequest("GET", base + path, all, null, connectTimeoutMs, readTimeoutMs, into = part))
            if (answer.status in 200..299 && answer.bytes != null) {
                try {
                    part.writeBytes(answer.bytes)
                } catch (e: IOException) {
                    throw NotSavedException(e)
                }
            }
            answer
        } catch (_: NotSavedException) {
            part.delete()
            return ApiResult.Failed(0, ServerError(NOT_SAVED))
        } catch (_: IOException) {
            part.delete()
            return ApiResult.Offline
        } catch (_: RuntimeException) {
            part.delete()
            return ApiResult.Offline
        }
        val result = result(res)
        // An answer that says yes and has no file in it.
        val empty = result is ApiResult.Ok && !part.isFile
        if (result is ApiResult.Ok && !empty && part.renameTo(into)) return result
        part.delete()
        return if (result is ApiResult.Ok) ApiResult.Failed(res.status, if (empty) ServerError.NONE else ServerError(NOT_SAVED)) else result
    }

    private fun authorize(headers: MutableMap<String, String>, auth: Auth) {
        when (auth) {
            is Auth.Key -> headers["Authorization"] = "Bearer ${auth.token}"
            is Auth.Session -> headers["Cookie"] = auth.cookie
            Auth.None -> Unit
        }
    }

    private fun send(request: HttpRequest): ApiResult {
        val res = try {
            transport.send(request)
        } catch (_: IOException) {
            return ApiResult.Offline
        } catch (_: RuntimeException) {
            // The platform's HTTP stack sometimes fails with something else than an IOException; it is still "no answer".
            return ApiResult.Offline
        }
        return result(res)
    }

    private fun result(res: HttpResponse): ApiResult {
        return when {
            res.status in 200..299 -> ApiResult.Ok(res.status, res.body, res.headers)
            res.status == 401 -> ApiResult.Unauthorized(ServerError.parse(res.body))
            res.status in 400..499 -> ApiResult.Refused(res.status, ServerError.parse(res.body))
            else -> ApiResult.Failed(res.status, ServerError.parse(res.body))
        }
    }

    companion object {
        /** The key of a [download] that this phone could not save; the app's own, no server sends it. */
        const val NOT_SAVED = "app.not_saved"

        const val CONNECT_TIMEOUT_MS = 10_000
        const val READ_TIMEOUT_MS = 15_000

        /** How long the server may stay silent while a file goes up or comes down. */
        const val TRANSFER_TIMEOUT_MS = 60_000
    }
}

/** The one JSON setting of the app: unknown keys are fine (the server may send more than this version knows). */
val TickJson: Json = Json { ignoreUnknownKeys = true; isLenient = false; explicitNulls = true }

/** The text at [key], or null when it is absent, null or not a text. */
fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

/** The yes/no at [key]: `true`/`false`, also `1`/`0` as some rows have it; null when absent or something else. */
fun JsonObject.flag(key: String): Boolean? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.let {
    when (it) {
        "true", "1" -> true
        "false", "0" -> false
        else -> null
    }
}

/** The number at [key], or null. */
fun JsonObject.number(key: String): Double? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()

/** The object at [key], or null (also for JSON null). */
fun JsonObject.child(key: String): JsonObject? = this[key] as? JsonObject
