package nl.detussenpartij.tick;

import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLDecoder;

/**
 * Leest tick://pair?code=…&base=… (de PWA geeft hem zo door): de eenmalige code en het adres van de Tick die hem gaf.
 * Zonder Android-klassen, voor een gewone JUnit-test.
 */
final class PairLink {
    private PairLink() {}

    /** De code, of null bij een ander schema of host, een kapot adres of een lege code. */
    static String code(String uri) {
        return param(uri, "pair", "code");
    }

    /** Het adres van de Tick (genormaliseerd, zie TickAddress), of null als de link er geen (geldig) adres in heeft. */
    static String base(String uri) {
        return TickAddress.normalize(param(uri, "pair", "base"));
    }

    /** Het geheim dat de app meegaf bij het openen (zie PairNonce), of null bij een oudere PWA of een link van een ander. */
    static String nonce(String uri) {
        return param(uri, "pair", "nonce");
    }

    /** Een parameter uit tick://<host>?…, of null (ook bij een ander schema of een andere host). */
    static String param(String uri, String host, String name) {
        if (uri == null) return null;
        URI u;
        try {
            u = new URI(uri);
        } catch (Exception e) {
            return null;
        }
        if (!"tick".equalsIgnoreCase(u.getScheme()) || !host.equalsIgnoreCase(u.getHost())) return null;
        String query = u.getRawQuery();
        if (query == null) return null;
        for (String part : query.split("&")) {
            if (!part.startsWith(name + "=")) continue;
            String value;
            try {
                value = URLDecoder.decode(part.substring(name.length() + 1), "UTF-8"); // de variant met een Charset bestaat pas vanaf Android 13
            } catch (UnsupportedEncodingException | IllegalArgumentException e) {
                return null;
            }
            return value.isEmpty() ? null : value;
        }
        return null;
    }
}
