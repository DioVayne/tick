package nl.detussenpartij.tick.logic

/**
 * Which addresses a description may link to: `safeHref` of public/markdown.js. There an address is safe when
 * JavaScript's `new URL(url)` reads it and its scheme is http, https or mailto. Nothing on the JVM reads an address
 * the way `URL` does (the URL standard of WHATWG), so the part of that standard that decides "can be read" is written
 * out here, for these three schemes:
 *
 * - control characters and spaces around the address do not count, tabs and line ends nowhere;
 * - "http:" and "https:" need a host, with or without slashes ("http:a.nl" is read, "https://" is not); a backslash
 *   counts as a slash; a name and password before `@` are fine, a port is a number up to 65535;
 * - the host has no space, `#`, `%`, `/`, `:`, `<`, `>`, `?`, `@`, `[`, `\`, `]`, `^`, `|` or control character
 *   (after `%41` is read as "A"); a host that ends in a number is an IPv4 address and must be one ("1.2.3.4",
 *   "0x7f.1", not "1.2.3.4.5" or "example.123"); between `[` and `]` stands an IPv6 address;
 * - "mailto:" with anything after it is read; only "mailto://…" has a host, with the same rules for `[…]` and the
 *   port, and a shorter list of characters it may not have.
 *
 * One step is NOT here: for a host with a character outside ASCII or a part that starts with "xn--" the standard asks
 * the Unicode tables for international domain names (UTS #46) whether the name is allowed and what it becomes, and
 * those tables are not in the JVM. Two things they say are known here: white space of any kind is refused (a
 * no-break space at the end of a pasted address), and so is U+FFFD. For the rest such a host is accepted when it
 * passes the rules above: "münchen.de" is fine in both, but "xn--a.nl" (not a name in that writing), a name with a
 * character that is not allowed, or digits of full width that make a wrong IPv4 address are a link here and plain
 * text in the PWA. That never makes an address that runs something safe: the scheme is checked in full. HrefTest
 * lists examples; on Android `android.icu.text.IDNA` could close the gap in the app.
 */
internal object Href {
    /** [url] when it is safe to link to, else null. */
    fun safe(url: String): String? = if (reads(url)) url else null

    /** Would `new URL(url)` succeed, with the protocol `http:`, `https:` or `mailto:`? */
    private fun reads(url: String): Boolean {
        val s = url.trim { it <= ' ' }.filterNot { it == '\t' || it == '\n' || it == '\r' }
        if (s.isEmpty() || !isAlpha(s[0])) return false
        var i = 1
        while (i < s.length && (isAlpha(s[i]) || s[i] in '0'..'9' || s[i] in "+-.")) i++
        if (s.getOrNull(i) != ':') return false
        val rest = s.substring(i + 1)
        return when (s.substring(0, i).lowercase()) {
            "http", "https" -> authority(rest.trimStart('/', '\\'), special = true)
            "mailto" -> !rest.startsWith("//") || authority(rest.substring(2), special = false)
            else -> false
        }
    }

    private fun isAlpha(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z'

    /** The part up to the path: `name:password@host:port`. [special]: http and https, which need a host. */
    private fun authority(rest: String, special: Boolean): Boolean {
        val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' || (special && it == '\\') }
        val all = if (end < 0) rest else rest.substring(0, end)
        val at = all.lastIndexOf('@')
        if (at >= 0 && at == all.length - 1) return false // a name and no host
        val hostPort = all.substring(at + 1)
        var colon = -1
        var inBrackets = false
        for ((k, c) in hostPort.withIndex()) {
            if (c == ':' && !inBrackets) { colon = k; break }
            if (c == '[') inBrackets = true
            if (c == ']') inBrackets = false
        }
        if (colon < 0) return !(special && hostPort.isEmpty()) && host(hostPort, special)
        if (colon == 0 || !host(hostPort.substring(0, colon), special)) return false
        val port = hostPort.substring(colon + 1)
        if (port.any { it !in '0'..'9' }) return false
        val digits = port.trimStart('0')
        return digits.length <= 5 && (digits.isEmpty() || digits.toInt() <= 65535)
    }

    private fun host(input: String, special: Boolean): Boolean {
        if (input.startsWith("[")) return input.endsWith("]") && ipv6(input.substring(1, input.length - 1))
        if (!special) return input.none { it in FORBIDDEN_HOST }
        val domain = percentDecoded(input)
        // Here the standard maps the name with the tables of UTS #46; see the top for what that leaves open. Known
        // without them: white space becomes a space or is not allowed (only U+FEFF is dropped), and U+FFFD, which is
        // also what bytes that are not UTF-8 become, is never allowed.
        if (domain.isEmpty() || domain.any { it in FORBIDDEN_HOST || it < ' ' || it == '%' || it == '\u007F' || it == '\uFFFD' || (Js.isSpace(it) && it != '\uFEFF') }) return false
        return !endsInNumber(domain) || ipv4(domain)
    }

    /**
     * `%41` read as "A": the bytes of the text in UTF-8, with every `%` and two hex digits as that byte, read as
     * UTF-8 again. (Half of a character outside the first 65 536 becomes "?", which no host may have; in JavaScript
     * it becomes U+FFFD, which no host may have either.)
     */
    private fun percentDecoded(input: String): String {
        val bytes = input.toByteArray(Charsets.UTF_8)
        val out = java.io.ByteArrayOutputStream(bytes.size)
        var i = 0
        while (i < bytes.size) {
            if (bytes[i].toInt() == '%'.code && i + 2 < bytes.size && hex(bytes[i + 1]) >= 0 && hex(bytes[i + 2]) >= 0) {
                out.write(hex(bytes[i + 1]) * 16 + hex(bytes[i + 2]))
                i += 3
            } else {
                out.write(bytes[i].toInt())
                i++
            }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    /** The value of a hex digit in ASCII, or -1. */
    private fun hex(b: Byte): Int = if (b < 0) -1 else Character.digit(b.toInt(), 16)

    private fun endsInNumber(domain: String): Boolean {
        val parts = domain.split('.').toMutableList()
        if (parts.last().isEmpty()) {
            if (parts.size == 1) return false
            parts.removeAt(parts.lastIndex)
        }
        val last = parts.last()
        return (last.isNotEmpty() && last.all { it in '0'..'9' }) || ipv4Number(last) != null
    }

    /** A part of an IPv4 address: decimal, octal with a 0 in front, or hexadecimal with 0x; null when it is not a number. */
    private fun ipv4Number(part: String): Long? {
        if (part.isEmpty()) return null
        var digits = part
        var radix = 10
        if (digits.length >= 2 && (digits.startsWith("0x") || digits.startsWith("0X"))) {
            digits = digits.substring(2)
            radix = 16
        } else if (digits.length >= 2 && digits[0] == '0') {
            digits = digits.substring(1)
            radix = 8
        }
        var value = 0L
        for (c in digits) {
            val d = if (c.code < 128) Character.digit(c, radix) else -1
            if (d < 0) return null
            value = minOf(value * radix + d, TOO_LARGE) // any number of digits may follow
        }
        return value
    }

    private fun ipv4(domain: String): Boolean {
        val parts = domain.split('.').toMutableList()
        if (parts.last().isEmpty() && parts.size > 1) parts.removeAt(parts.lastIndex)
        if (parts.size > 4) return false
        val numbers = parts.map { ipv4Number(it) ?: return false }
        if (numbers.dropLast(1).any { it > 255 }) return false
        var limit = 1L
        repeat(5 - numbers.size) { limit *= 256 }
        return numbers.last() < limit
    }

    /** An IPv6 address as it stands between `[` and `]`: eight groups of hex digits, `::` once, an IPv4 address at the end. */
    private fun ipv6(input: String): Boolean {
        var piece = 0
        var compress = -1
        var p = 0
        /** The character at [i], or -1 at the end. */
        fun at(i: Int): Int = if (i < input.length) input[i].code else -1
        fun digit(c: Int, radix: Int): Boolean = c in 0..127 && Character.digit(c, radix) >= 0
        if (at(p) == ':'.code) {
            if (at(p + 1) != ':'.code) return false
            p += 2
            compress = ++piece
        }
        while (at(p) != -1) {
            if (piece == 8) return false
            if (at(p) == ':'.code) {
                if (compress != -1) return false
                p++
                compress = ++piece
                continue
            }
            var length = 0
            while (length < 4 && digit(at(p), 16)) { p++; length++ }
            if (at(p) == '.'.code) {
                // The last two groups written as an IPv4 address: four numbers up to 255, without a 0 in front.
                if (length == 0) return false
                p -= length
                if (piece > 6) return false
                var seen = 0
                while (at(p) != -1) {
                    if (seen > 0) {
                        if (at(p) == '.'.code && seen < 4) p++ else return false
                    }
                    if (!digit(at(p), 10)) return false
                    var number = -1
                    while (digit(at(p), 10)) {
                        val d = at(p) - '0'.code
                        number = if (number == -1) d else if (number == 0) return false else number * 10 + d
                        if (number > 255) return false
                        p++
                    }
                    seen++
                    if (seen == 2 || seen == 4) piece++
                }
                if (seen != 4) return false
                break
            } else if (at(p) == ':'.code) {
                p++
                if (at(p) == -1) return false
            } else if (at(p) != -1) {
                return false
            }
            piece++
        }
        return compress != -1 || piece == 8
    }

    private const val TOO_LARGE = 1L shl 40
    private const val FORBIDDEN_HOST = "\u0000\t\n\r #/:<>?@[\\]^|"
}
