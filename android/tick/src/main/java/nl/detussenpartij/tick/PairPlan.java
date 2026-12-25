package nl.detussenpartij.tick;

import nl.detussenpartij.tick.core.account.TickAddress;

/**
 * Wat er met een koppellink (tick://pair?code=…&base=…) moet gebeuren: de beslissing die in de oude app in
 * PairActivity.onCreate stond, hier los van Android zodat hij te testen is. Dezelfde regels:
 * - geen code, of geen adres in de link en ook geen adres in de app: mislukt (INVALID);
 * - de link is van de Tick waar de app al op staat: zonder vraag alleen als de app nog geen sleutel heeft én de link
 *   het koppelgeheim van deze app terugbrengt (PairNonce.silent); anders eerst vragen (LINK zonder sleutel, RELINK
 *   met). Een koppellink kan ook van een ander komen (een webpagina, een bericht) en zou de app anders stil aan
 *   diens account hangen;
 * - een andere of eerste Tick: altijd eerst vragen (NEW zonder adres, SWITCH met), zodat een willekeurige link de app
 *   niet naar een andere server kan sturen. De sleutel van de oude Tick gaat dan niet mee.
 */
final class PairPlan {
    enum Kind {
        /** Geen bruikbare link: melden dat koppelen mislukt is. */
        INVALID,
        /** Meteen koppelen, zonder vraag. */
        SILENT,
        /** Zelfde Tick, nog niet ingelogd: "Deze telefoon verbinden?". */
        LINK,
        /** Zelfde Tick, al ingelogd: "Deze telefoon opnieuw verbinden?". */
        RELINK,
        /** De eerste Tick van deze app: "Verbinden met host?". */
        NEW,
        /** Een andere Tick dan waar de app op staat: "Verbinden met host?", met wat er van de oude verdwijnt. */
        SWITCH
    }

    /** De beslissing: wat te doen, met de code, het adres en (voor de teksten) de hosts. */
    static final class Step {
        final Kind kind;
        final String code;
        /** Het adres waar de code ingewisseld wordt ("https://host"), of leeg bij INVALID. */
        final String base;
        /** De host van base, om te tonen. */
        final String host;
        /** De host van de Tick waar de app nu op staat (voor SWITCH), of leeg. */
        final String currentHost;

        Step(Kind kind, String code, String base, String host, String currentHost) {
            this.kind = kind;
            this.code = code;
            this.base = base;
            this.host = host;
            this.currentHost = currentHost;
        }

        /** Moet de gebruiker eerst ja zeggen? */
        boolean asks() {
            return kind == Kind.LINK || kind == Kind.RELINK || kind == Kind.NEW || kind == Kind.SWITCH;
        }
    }

    private PairPlan() {}

    /**
     * @param link de link zoals de app hem kreeg
     * @param current het adres waar de app nu op staat, of leeg
     * @param hasKey is de app ingelogd
     * @param storedNonce het bewaarde koppelgeheim en wanneer het gemaakt is (Prefs.pairNonce, pairNonceAt)
     */
    static Step decide(String link, String current, boolean hasKey, String storedNonce, long nonceAt, long now) {
        String code = PairLink.code(link);
        // Het adres uit de link (nieuwere PWA), anders het adres dat de app al heeft.
        String linked = PairLink.base(link);
        String here = current == null ? "" : current;
        String base = linked != null ? linked : here;
        if (code == null || base.isEmpty()) return new Step(Kind.INVALID, "", "", "", "");
        String host = TickAddress.INSTANCE.host(base);
        if (sameOrigin(here, base)) {
            if (PairNonce.silent(hasKey, storedNonce, nonceAt, PairLink.nonce(link), now)) return new Step(Kind.SILENT, code, base, host, host);
            return new Step(hasKey ? Kind.RELINK : Kind.LINK, code, base, host, host);
        }
        return here.isEmpty() ? new Step(Kind.NEW, code, base, host, "")
                : new Step(Kind.SWITCH, code, base, host, TickAddress.INSTANCE.host(here));
    }

    /** Ligt url op deze Tick (zelfde schema, host en poort)? Ook false als een van beide geen geldig adres is. Als TickAddress.sameOrigin in de oude app. */
    static boolean sameOrigin(String base, String url) {
        String a = TickAddress.INSTANCE.normalize(base);
        if (a == null || url == null || !url.contains("://")) return false;
        return a.equals(TickAddress.INSTANCE.normalize(url));
    }
}
