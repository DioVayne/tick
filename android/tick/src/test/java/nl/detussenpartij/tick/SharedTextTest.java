package nl.detussenpartij.tick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SharedTextTest {
    @Test public void nothing() {
        assertNull(SharedText.of(null, null));
        assertNull(SharedText.of(" ", ""));
    }

    @Test public void chromePage() {
        SharedText s = SharedText.of("Recept: pompoensoep", "https://example.com/soep");
        assertEquals("Recept: pompoensoep", s.title);
        assertEquals("https://example.com/soep", s.description);
    }

    @Test public void textWithLink() {
        SharedText s = SharedText.of(null, "Kijk dit artikel eens https://example.com/a.");
        assertEquals("Kijk dit artikel eens", s.title);
        assertEquals("https://example.com/a", s.description);
    }

    @Test public void plainTextStaysTitle() {
        SharedText s = SharedText.of(null, "Melk halen");
        assertEquals("Melk halen", s.title);
        assertEquals("", s.description);
    }

    @Test public void multipleLines() {
        SharedText s = SharedText.of(null, "Boodschappen\nmelk\nbrood");
        assertEquals("Boodschappen", s.title);
        assertEquals("melk\nbrood", s.description);
    }

    @Test public void onlyLink() {
        SharedText s = SharedText.of(null, "https://example.com/x");
        assertEquals("https://example.com/x", s.title);
        assertEquals("https://example.com/x", s.description);
    }

    @Test public void linkAsSubject() {
        SharedText s = SharedText.of("https://example.com/x", "https://example.com/x");
        assertEquals("https://example.com/x", s.title);
        assertEquals("https://example.com/x", s.description);
    }

    @Test public void subjectRepeatedInText() {
        SharedText s = SharedText.of("Soep", "Soep https://example.com/soep");
        assertEquals("Soep", s.title);
        assertEquals("https://example.com/soep", s.description);
    }

    @Test public void longTitle() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 60; i++) b.append(i == 0 ? "" : " ").append("woord");
        SharedText s = SharedText.of(null, b.toString());
        assertTrue(s.title.length() <= SharedText.MAX_TITLE);
        assertTrue(s.title.endsWith("…"));
        assertEquals(b.toString(), s.description);
    }

    /** Een andere app kan sturen wat ze wil: wat hier uitkomt neemt de server aan (src/index.ts), zonder een halve emoji. */
    @Test public void tooMuch() {
        String much = new String(new char[200_000]).replace("\0", "\uD83D\uDE00 woord ");
        for (SharedText s : new SharedText[] {
            SharedText.of(null, much), SharedText.of(much, much), SharedText.of(much, null),
            SharedText.of(null, "https://example.com/" + new String(new char[50_000]).replace('\0', 'a')),
        }) {
            assertTrue(s.title.length() <= 500);
            assertTrue(s.description.length() <= 10_000);
            assertTrue(s.title.endsWith("…"));
            assertTrue(s.description.endsWith("…"));
            assertTrue(!Character.isHighSurrogate(s.description.charAt(s.description.length() - 2)));
        }
        String fits = new String(new char[9_000]).replace('\0', 'a');
        assertEquals("a\n" + fits, "a\n" + SharedText.of("a", fits).description);
    }
}
