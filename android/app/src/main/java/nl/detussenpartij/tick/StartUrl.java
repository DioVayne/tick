package nl.detussenpartij.tick;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** Adressen waarmee de app de PWA opent. Zonder Android-klassen, zodat het in een gewone JUnit-test draait. */
final class StartUrl {
    private StartUrl() {}

    /** De start van de app; met needsPair vraagt de PWA een koppelcode aan (de app heeft nog geen sleutel). */
    static String launch(String base, boolean needsPair) {
        return base + "/?app=android" + pair(needsPair);
    }

    /** Opent een taak (vanuit een melding of de widget). */
    static String task(String base, String taskId, boolean needsPair) {
        return base + "/?app=android&task=" + URLEncoder.encode(taskId, StandardCharsets.UTF_8) + pair(needsPair);
    }

    /** Opent een lijst (vanuit de kop van een widget die die lijst toont). */
    static String list(String base, String name, boolean needsPair) {
        return base + "/?app=android&list=" + URLEncoder.encode(name, StandardCharsets.UTF_8) + pair(needsPair);
    }

    /**
     * Het adres uit een intent (een taak uit Launch.task of een link naar je Tick): alleen als het op base ligt, anders de
     * gewone start. De app opent zo nooit een andere site schermvullend. Zonder sleutel komt er pair=1 bij, met het
     * koppelgeheim van de app (pairnonce, zie PairNonce). Een pairnonce uit het intent zelf gaat er altijd uit: alleen
     * de app kiest dat geheim.
     */
    static String fromIntent(String base, String url, boolean needsPair, String nonce) {
        String start = TickAddress.sameOrigin(base, url) ? url : launch(base, false);
        int hash = start.indexOf('#');
        String head = without(hash < 0 ? start : start.substring(0, hash), "pairnonce");
        String tail = hash < 0 ? "" : start.substring(hash);
        if (!needsPair) return head + tail;
        if (!head.matches(".*[?&]pair=[^&#]*.*")) head += (head.contains("?") ? "&" : "?") + "pair=1";
        if (nonce != null && !nonce.isEmpty()) {
            head += "&pairnonce=" + URLEncoder.encode(nonce, StandardCharsets.UTF_8);
        }
        return head + tail;
    }

    /** head (zonder #…) zonder de parameter name; de rest blijft zoals hij was. */
    private static String without(String head, String name) {
        int q = head.indexOf('?');
        if (q < 0) return head;
        StringBuilder kept = new StringBuilder();
        for (String part : head.substring(q + 1).split("&", -1)) {
            if (part.equals(name) || part.startsWith(name + "=")) continue;
            if (kept.length() > 0) kept.append('&');
            kept.append(part);
        }
        return kept.length() == 0 ? head.substring(0, q) : head.substring(0, q + 1) + kept;
    }

    private static String pair(boolean needsPair) {
        return needsPair ? "&pair=1" : "";
    }
}
