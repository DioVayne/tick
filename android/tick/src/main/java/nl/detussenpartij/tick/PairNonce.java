package nl.detussenpartij.tick;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * Een eenmalig geheim dat de app meegeeft als hij Tick opent om te koppelen (pairnonce=… naast pair=1). De PWA geeft het
 * terug in de koppellink (tick://pair?…&nonce=…). Zit het er goed in, dan begon het koppelen in deze app en mag het
 * zonder vraag; een koppellink van een ander (een webpagina, een bericht) kent het niet en krijgt altijd de vraag.
 * Zonder Android-klassen, voor een gewone JUnit-test.
 */
final class PairNonce {
    private PairNonce() {}

    /** Zolang hergebruikt de app hetzelfde geheim bij een nieuwe start (twee keer openen tijdens het inloggen). */
    static final long REUSE_MS = 30 * 60 * 1000L;
    /** Zolang na het aanmaken telt het in een koppellink: ruim voor inloggen of een account maken na de laatste start. */
    static final long VALID_MS = 60 * 60 * 1000L;

    private static final SecureRandom RANDOM = new SecureRandom();

    /** Een nieuw geheim: 128 bits als 32 hextekens (veilig in een URL, zonder codering). */
    static String create() {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        StringBuilder s = new StringBuilder(32);
        for (byte x : b) s.append(String.format("%02x", x & 0xff));
        return s.toString();
    }

    /** Mag het bewaarde geheim mee bij deze start, of is er een nieuw nodig? */
    static boolean reusable(String stored, long createdAt, long now) {
        return stored != null && !stored.isEmpty() && now >= createdAt && now - createdAt < REUSE_MS;
    }

    /** Hoort het geheim uit de koppellink bij dit bewaarde (en nog geldige) geheim? */
    static boolean matches(String stored, long createdAt, String fromLink, long now) {
        if (stored == null || stored.isEmpty() || fromLink == null || fromLink.isEmpty()) return false;
        if (now < createdAt || now - createdAt >= VALID_MS) return false;
        return MessageDigest.isEqual(stored.getBytes(StandardCharsets.UTF_8), fromLink.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Koppelen zonder vraag? Alleen als de app nog geen sleutel heeft én de link het geheim van deze app draagt. Al
     * gekoppeld, of een link zonder (of met een ander) geheim: eerst vragen.
     */
    static boolean silent(boolean hasKey, String stored, long createdAt, String fromLink, long now) {
        return !hasKey && matches(stored, createdAt, fromLink, now);
    }
}
