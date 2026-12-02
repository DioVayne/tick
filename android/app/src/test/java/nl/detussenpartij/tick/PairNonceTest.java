package nl.detussenpartij.tick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PairNonceTest {
    private static final long T = 1_000_000_000L;

    @Test public void nieuwGeheimIsLangEnUniek() {
        String a = PairNonce.create();
        assertEquals(32, a.length());
        assertTrue(a.matches("[0-9a-f]{32}"));
        assertNotEquals(a, PairNonce.create());
    }

    @Test public void hergebruikBinnenDeTermijn() {
        assertTrue(PairNonce.reusable("abc", T, T));
        assertTrue(PairNonce.reusable("abc", T, T + PairNonce.REUSE_MS - 1));
        assertFalse(PairNonce.reusable("abc", T, T + PairNonce.REUSE_MS));
        assertFalse(PairNonce.reusable("", T, T));
        assertFalse(PairNonce.reusable(null, T, T));
        // Klok teruggezet: liever een nieuw geheim.
        assertFalse(PairNonce.reusable("abc", T, T - 1));
    }

    @Test public void zelfdeGeheimBinnenDeTermijn() {
        assertTrue(PairNonce.matches("abc", T, "abc", T + PairNonce.VALID_MS - 1));
        assertFalse(PairNonce.matches("abc", T, "abc", T + PairNonce.VALID_MS));
        assertFalse(PairNonce.matches("abc", T, "abd", T));
        assertFalse(PairNonce.matches("abc", T, null, T));
        assertFalse(PairNonce.matches("abc", T, "", T));
        assertFalse(PairNonce.matches("", T, "", T));
        assertFalse(PairNonce.matches(null, T, null, T));
        assertFalse(PairNonce.matches("abc", T, "abc", T - 1));
    }

    @Test public void stilAlleenZonderSleutelEnMetHetEigenGeheim() {
        // De app opende Tick zelf om te koppelen: meteen.
        assertTrue(PairNonce.silent(false, "abc", T, "abc", T + 1000));
        // Een koppellink van een ander (zonder geheim, of met een ander): eerst vragen.
        assertFalse(PairNonce.silent(false, "abc", T, null, T + 1000));
        assertFalse(PairNonce.silent(false, "abc", T, "xyz", T + 1000));
        // De app heeft nog nooit een geheim gemaakt (bijvoorbeeld een oudere PWA in de browser): eerst vragen.
        assertFalse(PairNonce.silent(false, "", 0, "abc", T));
        // Al gekoppeld: altijd vragen.
        assertFalse(PairNonce.silent(true, "abc", T, "abc", T + 1000));
        // Te oud.
        assertFalse(PairNonce.silent(false, "abc", T, "abc", T + PairNonce.VALID_MS));
    }
}
