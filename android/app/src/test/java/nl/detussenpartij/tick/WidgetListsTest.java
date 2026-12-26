package nl.detussenpartij.tick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.junit.Test;

import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;

public class WidgetListsTest {
    private static JSONArray lists(String json) throws Exception {
        return new JSONArray(json.replace('\'', '"'));
    }

    private static Set<String> names(String... names) {
        Set<String> s = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        s.addAll(Arrays.asList(names));
        return s;
    }

    @Test
    public void hernoemdeLijstWordtGevondenOpZijnId() throws Exception {
        JSONArray lists = lists("[{'name':'Inbox','id':'i'},{'name':'Kantoor','id':'w'},{'name':'Werk','id':'n'}]");
        assertEquals("Kantoor", WidgetLists.match("w", "Werk", lists).optString("name"));
    }

    @Test
    public void zonderIdOfMetEenLijstDieWegIsTeltDeNaam() throws Exception {
        JSONArray lists = lists("[{'name':'werk','id':'a'},{'name':'Werk','id':'b'}]");
        assertEquals("b", WidgetLists.match("", "Werk", lists).optString("id"));
        assertEquals("b", WidgetLists.match("weg", "Werk", lists).optString("id"));
        assertEquals("a", WidgetLists.match("", "WERK", lists).optString("id"));
        assertNull(WidgetLists.match("weg", "Thuis", lists));
        assertNull(WidgetLists.match("", "Werk", lists("[{'name':'Werk'}]"))); // oudere Tick, zonder id's
    }

    @Test
    public void lijstenAlleenOphalenAlsHetNodigIs() {
        assertTrue(WidgetLists.needed("Werk", "", names("Werk")));
        assertTrue(WidgetLists.needed("Werk", "w", names("Kantoor")));
        assertFalse(WidgetLists.needed("Werk", "w", names("werk")));
        for (String v : new String[] {"", WidgetFilter.TODAY, WidgetFilter.INBOX}) assertFalse(WidgetLists.needed(v, "", names()));
    }

    @Test
    public void dezelfdeVraagHooguitEensPerUur() {
        long t = 1_700_000_000_000L;
        assertTrue(WidgetLists.due("a", "", 0, t));
        assertFalse(WidgetLists.due("a", "a", t, t + 5 * 60_000));
        assertTrue(WidgetLists.due("b", "a", t, t + 5 * 60_000));
        assertTrue(WidgetLists.due("a", "a", t, t + WidgetLists.AGAIN_MS));
        assertTrue(WidgetLists.due("a", "a", t, t - 1)); // klok teruggezet
    }
}
