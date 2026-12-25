package nl.detussenpartij.tick.core.web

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

    private const val MAX_PATH = 400
    private val ENCODED = listOf("%2f", "%5c", "%2e", "%25")
    private val TOKEN = Regex("^[A-Za-z0-9_-]{43}$")
    private val REASONS = setOf("closed", "logout", "deleted")
}
