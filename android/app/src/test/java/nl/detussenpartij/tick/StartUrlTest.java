package nl.detussenpartij.tick;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class StartUrlTest {
    @Test public void launchZonderSleutel() { assertEquals("https://t.example/?app=android&pair=1", StartUrl.launch("https://t.example", true)); }
    @Test public void launchMetSleutel() { assertEquals("https://t.example/?app=android", StartUrl.launch("https://t.example", false)); }
    @Test public void taakWordtGecodeerd() { assertEquals("https://t.example/?app=android&task=a%2Fb", StartUrl.task("https://t.example", "a/b", false)); }
    @Test public void lijstWordtGecodeerd() { assertEquals("https://t.example/?app=android&list=Werk+%26+thuis", StartUrl.list("https://t.example", "Werk & thuis", false)); }
    @Test public void lijstZonderSleutel() { assertEquals("https://t.example/?app=android&list=Inbox&pair=1", StartUrl.list("https://t.example", "Inbox", true)); }
    @Test public void taakZonderSleutel() { assertEquals("https://t.example/?app=android&task=x&pair=1", StartUrl.task("https://t.example", "x", true)); }
    @Test public void intentOpDezeTick() {
        assertEquals("https://t.example/?app=android&task=x", StartUrl.fromIntent("https://t.example", "https://t.example/?app=android&task=x", false, null));
        assertEquals("https://t.example/?task=x&pair=1#a", StartUrl.fromIntent("https://t.example", "https://t.example/?task=x#a", true, null));
        assertEquals("https://t.example/?pair=1", StartUrl.fromIntent("https://t.example", "https://t.example/?pair=1", true, null));
        assertEquals("https://t.example/lijst?pair=1", StartUrl.fromIntent("https://t.example", "https://t.example/lijst", true, null));
    }
    @Test public void intentNaarAndereSiteWordtGewoneStart() {
        assertEquals("https://t.example/?app=android", StartUrl.fromIntent("https://t.example", "https://evil.example/", false, null));
        assertEquals("https://t.example/?app=android&pair=1", StartUrl.fromIntent("https://t.example", null, true, null));
    }
    @Test public void koppelgeheimGaatMee() {
        assertEquals("https://t.example/?app=android&pair=1&pairnonce=abc", StartUrl.fromIntent("https://t.example", null, true, "abc"));
        assertEquals("https://t.example/?task=x&pair=1&pairnonce=abc#a", StartUrl.fromIntent("https://t.example", "https://t.example/?task=x#a", true, "abc"));
        assertEquals("https://t.example/?app=android&task=x&pair=1&pairnonce=abc",
                StartUrl.fromIntent("https://t.example", "https://t.example/?app=android&task=x&pair=1", true, "abc"));
        assertEquals("https://t.example/?app=android&pair=1&pairnonce=abc", StartUrl.fromIntent("https://t.example", "https://evil.example/", true, "abc"));
    }
    @Test public void koppelgeheimUitHetIntentTeltNooit() {
        // Een link van buiten met een eigen pairnonce: die gaat eruit, alleen het geheim van de app gaat mee.
        assertEquals("https://t.example/?pair=1&pairnonce=abc", StartUrl.fromIntent("https://t.example", "https://t.example/?pairnonce=evil&pair=1", true, "abc"));
        assertEquals("https://t.example/?task=x", StartUrl.fromIntent("https://t.example", "https://t.example/?task=x&pairnonce=evil", false, null));
        assertEquals("https://t.example/lijst?pair=1", StartUrl.fromIntent("https://t.example", "https://t.example/lijst?pairnonce=evil", true, null));
    }
    @Test public void versieGaatMee() {
        assertEquals("https://t.example/?app=android&appv=44", StartUrl.withVersion("https://t.example/?app=android", 44));
        assertEquals("https://t.example/lijst?appv=44#a", StartUrl.withVersion("https://t.example/lijst#a", 44));
        // Een appv uit een link van buiten telt niet: alleen de app zegt welke versie hij is.
        assertEquals("https://t.example/?task=x&appv=44", StartUrl.withVersion("https://t.example/?appv=999&task=x", 44));
    }
    @Test public void uitloggeheimGaatMee() {
        assertEquals("https://t.example/?app=android&unlink=abc", StartUrl.withUnlink("https://t.example/?app=android", "abc"));
        assertEquals("https://t.example/lijst?unlink=abc#a", StartUrl.withUnlink("https://t.example/lijst#a", "abc"));
        // Een unlink uit een link van buiten telt niet: alleen de app kiest het geheim.
        assertEquals("https://t.example/?task=x&unlink=abc", StartUrl.withUnlink("https://t.example/?unlink=evil&task=x", "abc"));
    }
}
