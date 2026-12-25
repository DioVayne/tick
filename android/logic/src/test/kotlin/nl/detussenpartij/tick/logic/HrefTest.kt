package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [Href] where it is not the JavaScript `URL`: a host outside ASCII. Everything else it decides is replayed against
 * `safeHref` in MarkdownGoldenTest (hrefs).
 */
class HrefTest {
    @Test fun `the address comes back as it was given`() {
        for (url in listOf("https://a.nl", " HTTPS://Sam@A.NL:443/x y?q#f\n", "mailto:sam@example.com", "http:a.nl")) assertEquals(url, Href.safe(url))
        for (url in listOf("javascript:alert(1)", "data:text/html,x", "a.nl", "//a.nl", "https://", "")) assertNull(Href.safe(url))
    }

    @Test fun `a host outside ASCII - what is known without the tables for international names`() {
        for (url in listOf("https://münchen.de", "https://例え.jp/x", "https://a\uFEFFb.nl", "https://%C3%A9.nl")) assertEquals(url, Href.safe(url))
        // White space of any kind, U+FFFD, bytes that are not UTF-8 and half a character are never part of a host.
        for (url in listOf("https://a.nl\u00A0", "https://a\u3000b.nl", "https://a%C2%A0b.nl", "https://a\uFFFDb.nl", "https://%FF.nl", "https://a\uD83Cb.nl")) assertNull(url, Href.safe(url))
    }

    /**
     * The known difference with the PWA. JavaScript's `URL` refuses each of these, because the Unicode tables for
     * international domain names (UTS #46) say so; those tables are not in the JVM, so here they are accepted, and
     * the app shows a link where the PWA shows plain text. When the app checks hosts with `android.icu.text.IDNA`,
     * this test is the list to make null.
     */
    @Test fun `known difference - what only the tables for international names refuse is accepted`() {
        val refusedInJavaScript = listOf(
            "https://xn--a.nl", // "xn--" and then not a name in that writing
            "https://a\u200Cb.nl", // a joiner where none belongs
            "https://a\uFF05b.nl", // a full-width % becomes %, which no host may have
            "https://\uFF11.\uFF12.\uFF13.\uFF14.\uFF15", // full-width digits become 1.2.3.4.5, not an IPv4 address
            "https://%EF%BC%85", // the same full-width %, written as bytes
            "https://\u05D0a.nl", // right-to-left and left-to-right mixed the wrong way
            "https://\u0301.nl", // starts with a combining mark
            "https://a\u0378b.nl", // a code point that is no character
            "https://a\u0085b.nl", // a control character outside ASCII
        )
        for (url in refusedInJavaScript) assertEquals(url, Href.safe(url))
    }
}
