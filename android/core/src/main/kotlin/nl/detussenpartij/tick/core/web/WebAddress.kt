package nl.detussenpartij.tick.core.web

import nl.detussenpartij.tick.core.places.PlaceMapRequest
import nl.detussenpartij.tick.core.places.PlaceRules
import nl.detussenpartij.tick.logic.TextCut
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Locale

/**
 * What came of asking the server for a one-time link to one of the Tick's own pages
 * (`TickRepository.webLink`, `POST /api/app/weblogin`).
 */
sealed interface WebLink {
    /** [url] logs the page in once, within a minute. It is a secret for that minute: never log it. */
    class Ok(val url: String) : WebLink {
        override fun toString(): String = "Ok(***)"
    }

    /** No connection: nothing was asked. */
    data object Offline : WebLink

    /**
     * This login cannot open web pages: it was made before the app could, or with a pasted key. Logging in again in
     * the app gives a key that can.
     */
    data object NeedsLogin : WebLink

    /** The server said no for another reason, failed, or answered something that is not a link of this Tick. */
    data object Failed : WebLink
}

/**
 * The place the map page gave back (`why=place` in [WebAddress.DONE_PATH]): the only four values the app ever takes
 * from a page, each checked by [WebAddress.placeResult].
 *
 * @property radius in metres, within [PlaceRules.RADIUS_MIN] and [PlaceRules.RADIUS_MAX].
 * @property name plain text of at most [WebAddress.MAX_PLACE_NAME] characters; empty when the page named nothing.
 */
data class PickedPlace(val lat: Double, val lng: Double, val radius: Int, val name: String)

/** What the web page host does with an address the page wants to go to. */
enum class WebTarget {
    /** A page of the logged-in Tick itself: it loads in the page host. */
    OWN,

    /** The fixed address a page goes to when it is finished ([WebAddress.DONE_PATH]): the host closes. */
    DONE,

    /** The Tick's login page: the session of the page ended (or the one-time link did not work). */
    LOGIN,

    /** A web address of another site: it opens in the phone's browser, never in the page host. */
    EXTERNAL,

    /** Anything else (`intent:`, `file:`, `javascript:`, a custom scheme, something that is no address): refused. */
    REFUSED,
}

/**
 * The addresses of "a web page in the app": which path the app may ask for, what it adds to it, and where a page may
 * go. Pure text work, no Android: every rule here has a test.
 *
 * The base is the address the app is logged in to (`https://host[:port]`, see `TickAddress.normalize`).
 */
object WebAddress {
    /** The fixed address a page navigates to when it is finished (`public/native.js`, `src/weblogin.ts`). */
    const val DONE_PATH = "/app-done"

    /** Where the server sends a page without a session. */
    const val LOGIN_PATH = "/login"

    /** Where the one-time link lives; the server only takes it with [APP_HEADER]. */
    const val LINK_PATH = "/app-login/"

    /** The header the host sends when it opens the one-time link: a link on some other page cannot add it. */
    const val APP_HEADER = "X-Tick-App"
    const val APP_HEADER_VALUE = "native"

    private val HTTP = Regex("^(https?)://([^/?#\\\\@\\s]*)(?:[/?#].*)?$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val SCHEME = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):")
    private val HOST = Regex("^(\\[[0-9a-f:.]+]|[a-z0-9._-]+)(?::([0-9]{1,5}))?$")

    /**
     * `scheme://host[:port]` of [url] in one spelling (lower case, no default port), or null when it is not a plain
     * http(s) address: another scheme, a name and password in front of the host, a backslash or a space anywhere in
     * the host part. Browsers read `https:\\host` and `https://a@b` in ways that differ from each other; such an
     * address is never "our own".
     */
    fun origin(url: String): String? {
        if (url.any { it == '\\' || it.code < 0x20 || it.code == 0x7f }) return null
        val m = HTTP.find(url) ?: return null
        val scheme = m.groupValues[1].lowercase(Locale.ROOT)
        val host = HOST.find(m.groupValues[2].lowercase(Locale.ROOT)) ?: return null
        val name = host.groupValues[1]
        val port = host.groupValues[2].toIntOrNull()
        if (port != null && port !in 1..65535) return null
        val default = port == null || (scheme == "https" && port == 443) || (scheme == "http" && port == 80)
        return "$scheme://$name" + if (default) "" else ":$port"
    }

    /** Is [url] an address on the Tick at [base]? */
    fun sameOrigin(base: String, url: String): Boolean {
        val own = origin(base) ?: return false
        return origin(url) == own
    }

    /** The path of an http(s) [url] (from the first `/` after the host up to `?` or `#`); `/` when it has none. */
    fun path(url: String): String {
        val rest = url.substringAfter("://", "").substringBefore('#').substringBefore('?')
        val at = rest.indexOf('/')
        return if (at < 0) "/" else rest.substring(at)
    }

    /**
     * May the app ask a link to [path]? Only a path on the Tick itself: one `/` in front, then no second `/` and no
     * backslash (both mean "another site" to a browser), plain visible ASCII, no encoded slash or backslash. The
     * server checks again (`safePath` in src/weblogin.ts); this keeps a wrong path from leaving the phone at all.
     */
    fun isOwnPath(path: String): Boolean {
        if (path.length > MAX_PATH || !path.startsWith("/") || path.startsWith("//")) return false
        if (path.any { it == '\\' || it.code <= 0x20 || it.code >= 0x7f }) return false
        val before = path.substringBefore('#').substringBefore('?').lowercase(Locale.ROOT)
        return ENCODED.none { it in before } && "/../" !in "$before/" && "/./" !in "$before/"
    }

    /**
     * [path] as the host opens it: with `app=native` (the page hides its own bars, `public/native.js`) and the theme
     * the app shows now. The page keeps both for as long as its window lives.
     */
    fun landing(path: String, dark: Boolean): String {
        val hash = path.indexOf('#').let { if (it < 0) "" else path.substring(it) }
        val plain = path.removeSuffix(hash)
        val extra = "app=native&theme=" + if (dark) "dark" else "light"
        return plain + (if ('?' in plain) "&" else "?") + extra + hash
    }

    /** Is [url] a one-time link of the Tick at [base], as the server makes them? Anything else is not opened. */
    fun isLoginLink(base: String, url: String): Boolean =
        sameOrigin(base, url) && '?' !in url && '#' !in url && path(url).let { it.startsWith(LINK_PATH) && TOKEN.matches(it.removePrefix(LINK_PATH)) }

    /** What the host does with [url] when the page of the Tick at [base] wants to go there. */
    fun target(base: String, url: String): WebTarget {
        if (sameOrigin(base, url)) {
            return when (path(url)) {
                DONE_PATH -> WebTarget.DONE
                LOGIN_PATH -> WebTarget.LOGIN
                else -> WebTarget.OWN
            }
        }
        // Another site: only a plain web address goes to the browser. `intent:`, `market:`, `file:`, `content:`,
        // `javascript:`, `data:`, `blob:`, `about:` and every scheme an app registered are refused.
        return if (origin(url) != null) WebTarget.EXTERNAL else WebTarget.REFUSED
    }

    /** The scheme of [url] in lower case (`https`, `intent`, …), or null when it has none. */
    fun scheme(url: String): String? = SCHEME.find(url)?.groupValues?.get(1)?.lowercase(Locale.ROOT)

    /**
     * Why a finished page says it closed (`why` in [DONE_PATH]: `closed`, `logout`, `deleted`), or null. A hint only:
     * the app never logs out on the word of a page, it asks the server how things stand.
     */
    fun doneReason(url: String): String? {
        val query = url.substringBefore('#').substringAfter('?', "")
        val why = query.split('&').firstOrNull { it.startsWith("why=") }?.removePrefix("why=") ?: return null
        return why.takeIf { it in REASONS }
    }

    /** After these the account may be gone or changed: the app syncs, and the server's answer decides. */
    fun accountMayHaveChanged(reason: String?): Boolean = reason == "logout" || reason == "deleted"

    // ---------- the map of the place chooser ----------

    /** The page that is only the map (`mapRequest` in public/native.js). */
    const val MAP_PATH = "/?map=1"

    /** A place name is at most this long, as on the server (`MAX_LOC_NAME` in src/location.ts). */
    const val MAX_PLACE_NAME = 100

    /**
     * The path of the map page for [request]: the place in hand as `at=<lat>,<lng>,<radius>`, `exit=1` for a circle
     * that is for leaving, and the other places of the task as `others=<place>;<place>`. Only numbers go out, never a
     * name. Other places that would make the path too long ([isOwnPath]) are left out: they are only drawn.
     */
    fun mapPath(request: PlaceMapRequest): String {
        val sb = StringBuilder(MAP_PATH)
        request.spot?.let { spot(it.lat, it.lng, it.radius) }?.let { sb.append("&at=").append(it) }
        if (request.exit) sb.append("&exit=1")
        val others = request.others.mapNotNull { spot(it.lat, it.lng, it.radius) }.take(PlaceRules.MAX_PLACES - 1)
        var list = ""
        for (o in others) {
            val next = if (list.isEmpty()) o else "$list;$o"
            if (sb.length + "&others=".length + next.length + LANDING_ROOM > MAX_PATH) break
            list = next
        }
        if (list.isNotEmpty()) sb.append("&others=").append(list)
        return sb.toString()
    }

    // "<lat>,<lng>,<radius>" in plain digits (never 1.0E-5), or null for a place that is not on the map.
    private fun spot(lat: Double, lng: Double, radius: Int): String? {
        if (!lat.isFinite() || !lng.isFinite() || lat !in -90.0..90.0 || lng !in -180.0..180.0) return null
        return String.format(Locale.ROOT, "%.6f,%.6f,%d", lat, lng, radius.coerceIn(PlaceRules.RADIUS_MIN, PlaceRules.RADIUS_MAX))
    }

    /**
     * The place the map page chose, when [url] is the finished address of the Tick at [base] with `why=place`
     * (`placeUrl` in public/native.js); null for everything else, which the host treats as "closed without choosing".
     *
     * Read strictly. The query holds exactly `why`, `lat`, `lng`, `radius` and `name`, each once and nothing else.
     * `lat` and `lng` are plain decimal numbers within the world; `radius` is whole metres and comes within
     * [PlaceRules.RADIUS_MIN] and [PlaceRules.RADIUS_MAX]; `name` is well-formed text, without control characters, cut
     * to [MAX_PLACE_NAME]. The name is only ever shown and stored as text.
     */
    fun placeResult(base: String, url: String): PickedPlace? {
        if (url.length > MAX_RESULT || target(base, url) != WebTarget.DONE || '#' in url) return null
        val query = url.substringAfter('?', "")
        val parts = HashMap<String, String>()
        for (pair in query.split('&')) {
            val key = pair.substringBefore('=')
            if (key !in PLACE_KEYS || '=' !in pair || parts.put(key, pair.substringAfter('=')) != null) return null
        }
        if (parts.size != PLACE_KEYS.size || parts["why"] != "place") return null
        val lat = number(parts["lat"]) ?: return null
        val lng = number(parts["lng"]) ?: return null
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return null
        val radius = parts["radius"]?.takeIf { WHOLE.matches(it) }?.toIntOrNull() ?: return null
        val name = text(parts["name"].orEmpty()) ?: return null
        return PickedPlace(lat, lng, radius.coerceIn(PlaceRules.RADIUS_MIN, PlaceRules.RADIUS_MAX), name)
    }

    private fun number(text: String?): Double? = text?.takeIf { DECIMAL.matches(it) }?.toDoubleOrNull()?.takeIf { it.isFinite() }

    // A percent-encoded value as text: only well-formed UTF-8, no control characters, trimmed and cut. Null when it is
    // not that. A `+` is a plus (the page encodes a space as %20).
    private fun text(encoded: String): String? {
        val bytes = ByteArray(encoded.length)
        var n = 0
        var i = 0
        while (i < encoded.length) {
            val c = encoded[i]
            when {
                c == '%' -> {
                    val hex = encoded.substring(i + 1, minOf(i + 3, encoded.length))
                    if (hex.length != 2 || !hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
                    bytes[n++] = hex.toInt(16).toByte()
                    i += 3
                }
                c.code in 0x21..0x7e -> {
                    bytes[n++] = c.code.toByte()
                    i++
                }
                else -> return null
            }
        }
        val decoded = try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, 0, n)).toString()
        } catch (_: CharacterCodingException) {
            return null
        }
        if (decoded.any { it.isISOControl() || it == '\u2028' || it == '\u2029' || it == '\u202e' || it == '\u202d' || it == '\ufeff' }) return null
        return TextCut.to(decoded.trim(), MAX_PLACE_NAME).trim()
    }

    // ---------- the map without a login ----------

    /** The page that is only a map and needs no login (src/appmap.ts). Nothing is ever added to it. */
    const val OPEN_MAP_PATH = "/app-map"

    /** The one address of that page on the Tick at [base]; null for a base that is no plain address. */
    fun openMap(base: String): String? = origin(base)?.let { it + OPEN_MAP_PATH }

    /**
     * What the page host of that map does with [url]. The page is one address, to the letter: not its path with
     * something behind it, no query, no fragment. Of other sites only an https address may go to the phone's browser
     * (the line that says who made the map), and only when the host saw a tap ([MapWebClient]).
     */
    fun mapTarget(base: String, url: String): MapTarget = when {
        url == openMap(base) -> MapTarget.OWN
        sameOrigin(base, url) -> MapTarget.REFUSED
        origin(url)?.startsWith("https://") == true -> MapTarget.EXTERNAL
        else -> MapTarget.REFUSED
    }

    // ---------- pages without a login (making an account, a forgotten password) ----------

    /** The page where an account is made, and the one that mails a link for a new password (src/signup.ts, src/forgot.ts). */
    const val SIGNUP_PATH = "/signup"
    const val FORGOT_PATH = "/forgot"

    /** The Tick's page that starts a demo; never inside the app (a demo cannot get a key): the phone's browser. */
    const val DEMO_PATH = "/demo"

    /**
     * What the page host WITHOUT a session does with [url]. Only the pages a person without an account needs load:
     * making an account, the forgotten password, and what those link to (privacy, the terms). The login page means
     * "back to the app's own login" ([WebTarget.LOGIN]); the start page `/` means the page logged someone in
     * ([PublicTarget.ARRIVED]): it is never loaded, the host looks for the session instead. Every other page of the
     * Tick is refused, also with a session: this host is not a browser for the Tick.
     */
    fun publicTarget(base: String, url: String): PublicTarget {
        if (!sameOrigin(base, url)) return if (origin(url) != null) PublicTarget.EXTERNAL else PublicTarget.REFUSED
        return when (path(url)) {
            in PUBLIC_PAGES -> PublicTarget.OWN
            LOGIN_PATH, DONE_PATH -> PublicTarget.LOGIN
            "/" -> PublicTarget.ARRIVED
            else -> PublicTarget.REFUSED
        }
    }

    /** [path] ([SIGNUP_PATH] or [FORGOT_PATH]) on the Tick at [base] as the host opens it, in the app's theme. */
    fun publicLanding(base: String, path: String, dark: Boolean): String? {
        if (origin(base) != base || path !in PUBLIC_START) return null
        return base + landing(path, dark)
    }

    private val PUBLIC_START = setOf(SIGNUP_PATH, FORGOT_PATH)
    private val PUBLIC_PAGES = PUBLIC_START + setOf("/privacy", "/terms", "/voorwaarden", "/delete-account")

    private const val MAX_PATH = 400

    // What [landing] adds to a path at most ("&app=native&theme=light").
    private const val LANDING_ROOM = 24
    private const val MAX_RESULT = 2000
    private val PLACE_KEYS = setOf("why", "lat", "lng", "radius", "name")
    private val DECIMAL = Regex("^-?[0-9]{1,3}(?:\\.[0-9]{1,7})?$")
    private val WHOLE = Regex("^[0-9]{1,5}$")
    private val ENCODED = listOf("%2f", "%5c", "%2e", "%25")
    private val TOKEN = Regex("^[A-Za-z0-9_-]{43}$")
    private val REASONS = setOf("closed", "logout", "deleted")
}

/** What the page host of the map without a login does with an address ([WebAddress.mapTarget]). */
enum class MapTarget {
    /** The page itself: the only one that loads. */
    OWN,

    /** An https address of another site: the phone's browser, after a tap. */
    EXTERNAL,

    /** Everything else, every other page of the Tick included. */
    REFUSED,
}

/** What the page host without a session does with an address ([WebAddress.publicTarget]). */
enum class PublicTarget {
    /** One of the few pages a person without an account needs: it loads. */
    OWN,

    /** The Tick's login page (or the finished address): back to the app's own login screen. */
    LOGIN,

    /** The Tick's start page: the page logged someone in. Never loaded; the host looks for the session. */
    ARRIVED,

    /** A web address of another site: the phone's browser. */
    EXTERNAL,

    /** Every other page of the Tick, and everything that is no plain web address: refused. */
    REFUSED,
}
