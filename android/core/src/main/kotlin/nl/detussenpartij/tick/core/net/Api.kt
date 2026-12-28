package nl.detussenpartij.tick.core.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.SessionMark
import java.io.File
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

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
    /** As the server wrote it, for [parse]. */
    fun body(): String = buildJsonObject {
        put("error", message)
        put("key", key)
        put("vars", JsonObject(vars.mapValues { JsonPrimitive(it.value) }))
    }.toString()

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

/**
 * The header `Retry-After`: how long a server (or what stands in front of it, such as Cloudflare) wants to be left
 * alone. In seconds, or as a date; a date is compared with the answer's own `Date`, so the phone's clock may be off.
 */
internal object RetryAfter {
    fun ms(headers: Map<String, List<String>>, now: Long = System.currentTimeMillis()): Long? {
        val value = headers["retry-after"]?.firstOrNull()?.trim() ?: return null
        if (value.isNotEmpty() && value.all { it in '0'..'9' }) return (value.toLongOrNull() ?: Long.MAX_VALUE).coerceAtMost(MOST_S) * 1000
        val at = date(value) ?: return null
        return (at - (headers["date"]?.firstOrNull()?.let(::date) ?: now)).coerceIn(0, MOST_S * 1000)
    }

    private fun date(value: String): Long? = try {
        ZonedDateTime.parse(value.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
    } catch (_: DateTimeParseException) {
        null
    }

    private const val MOST_S = 24 * 60 * 60L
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

    /** 401 of Tick itself: the key (or the login) is not accepted. With a key that means it was revoked: the app forgets the account. */
    data class Unauthorized(val error: ServerError) : ApiResult

    /** No answer: no connection, a time-out, an address that does not resolve. Try again later. */
    data object Offline : ApiResult

    /** Tick said no (another 4xx, with its reason): trying the same thing again will not help. [error] says why. */
    data class Refused(val status: Int, val error: ServerError, val retryAfterMs: Long? = null) : ApiResult

    /**
     * Anything else: a server error (5xx), or an answer that is not Tick's own (the page of a hotel's wifi, a proxy or
     * a firewall that says 403 or 404 for itself). Says nothing about what was asked: may work later.
     *
     * @property retryAfterMs how long the answer says to wait ([RetryAfter]), or null.
     */
    data class Failed(val status: Int, val error: ServerError, val retryAfterMs: Long? = null) : ApiResult

    companion object {
        /** An answer of this kind says nothing about what was asked: the server failed, or it was too busy. */
        fun passing(status: Int): Boolean = status >= 500 || status in setOf(401, 408, 425, 429)
    }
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
 *
 * Everything the app asks as somebody goes through the functions that take a [SessionMark]: they send to the address
 * and with the newest key of that login, and nothing any more once it is over ([ApiResult.Offline], also when it ended
 * while the server was answering: the answer is not for whoever is there now). The functions that take an address and an
 * [Auth] are for logging in and for ending a key, where there is no login (yet, or any more).
 */
class Api(private val transport: HttpTransport) {
    /** [method] [path] as the login of [mark]; see [call] with an address for the rest. */
    fun call(
        mark: SessionMark,
        method: String,
        path: String,
        body: JsonElement? = null,
        headers: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
    ): ApiResult = asked(mark) { base, key -> call(base, method, path, body, key, headers, connectTimeoutMs, readTimeoutMs) }

    /** Sends [data] as the login of [mark]; see [upload] with an address. */
    fun upload(
        mark: SessionMark,
        path: String,
        contentType: String,
        data: ByteArray,
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
    ): ApiResult = asked(mark) { base, key -> upload(base, path, contentType, data, key, connectTimeoutMs, readTimeoutMs) }

    /** Sends [file] as the login of [mark]; see [uploadFile] with an address. */
    fun uploadFile(mark: SessionMark, path: String, contentType: String, file: File, onSent: ((sent: Long, total: Long) -> Unit)? = null): ApiResult =
        asked(mark) { base, key -> uploadFile(base, path, contentType, file, key, onSent = onSent) }

    /** Fetches a file as the login of [mark]; see [download] with an address. When the login ended meanwhile no file is left. */
    fun download(mark: SessionMark, path: String, into: File, connectTimeoutMs: Int = CONNECT_TIMEOUT_MS, readTimeoutMs: Int = TRANSFER_TIMEOUT_MS): ApiResult {
        val res = asked(mark) { base, key -> download(base, path, into, key, connectTimeoutMs, readTimeoutMs) }
        if (res == ApiResult.Offline) into.delete()
        return res
    }

    private inline fun asked(mark: SessionMark, send: (base: String, key: Auth.Key) -> ApiResult): ApiResult {
        val account = mark.account ?: return ApiResult.Offline
        var res = send(account.base, Auth.Key(account.token))
        // The same person logged in again while this was under way: the old key ended, the new one is right there.
        if (res is ApiResult.Unauthorized) mark.account?.takeIf { it.token != account.token }?.let { res = send(it.base, Auth.Key(it.token)) }
        return if (mark.live) res else ApiResult.Offline
    }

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
        // The API answers in JSON and /config.js is a script: a web page comes from something in between.
        if (res.status in 200..299) return if (res.body.trimStart().startsWith("<")) ApiResult.Failed(res.status, ServerError.NONE) else ApiResult.Ok(res.status, res.body, res.headers)
        val error = ServerError.parse(res.body)
        return when {
            // Every refusal of Tick carries its key (`errorBody` in src/errors.ts). Without one it is not Tick's word.
            res.status !in 400..499 || error.key?.startsWith("err.") != true -> ApiResult.Failed(res.status, error, RetryAfter.ms(res.headers))
            res.status == 401 -> ApiResult.Unauthorized(error)
            else -> ApiResult.Refused(res.status, error, RetryAfter.ms(res.headers))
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
