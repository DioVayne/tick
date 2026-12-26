package nl.detussenpartij.tick.core.web

import nl.detussenpartij.tick.core.places.MapPin
import nl.detussenpartij.tick.core.places.Spot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * How the app works the map of the web app's page: what it says to the page holds nothing but its own numbers, what
 * comes back is read strictly, and the page still has what all of this leans on.
 */
class MapScriptTest {
    private val base = "https://tick.example.com"

    @Test fun `what the app says to the map holds numbers only, never a name`() {
        assertTrue(MapScript.show(52.1, -5.25)!!.contains("setView([52.100000,-5.250000]"))
        assertNull(MapScript.show(91.0, 5.0))
        assertNull(MapScript.show(Double.NaN, 5.0))
        assertTrue(MapScript.radius(300).contains("r.value=300;"))
        assertTrue("within what the slider has", MapScript.radius(99_999).contains("r.value=2000;"))
        val others = MapScript.others(listOf(Spot("Home');alert(1)//", 52.0, 5.0, 300), Spot("off the map", 100.0, 5.0, 300), Spot("Shop", 51.0, 4.0, 5)))
        assertTrue(others, others.contains("[[52.000000,5.000000,300],[51.000000,4.000000,200]]"))
        assertFalse(others.contains("alert") || others.contains("Shop"))
        assertTrue(MapScript.others(emptyList()).contains("[].forEach"))
    }

    @Test fun `where the pin is comes back as two numbers and whether it was pushed`() {
        fun said(text: String) = MapScript.pin(base, "\"$text\"")
        assertEquals(MapPin(52.1, 5.3, true), said("1/app-done?why=place&lat=52.100000&lng=5.300000&radius=200&name="))
        // The page host writes & as \u0026 in its JSON.
        assertEquals(MapPin(-33.9, -70.6, false), said("0/app-done?why=place\\u0026lat=-33.9\\u0026lng=-70.6\\u0026radius=200\\u0026name="))
        for (wrong in listOf(
            "", "1", "x/app-done?why=place&lat=1&lng=2&radius=200&name=", "1/app-done?why=closed", "1/app-done?why=place&lat=91&lng=2&radius=200&name=",
            "1/app-done?why=place&lat=1&radius=200&name=", "1.evil.example/app-done?why=place&lat=1&lng=2&radius=200&name=", "1@evil.example/app-done?why=place&lat=1&lng=2&radius=200&name=",
        )) assertNull(wrong, said(wrong))
        for (wrong in listOf(null, "null", "true", "{}", "[1]", "\"", "nonsense")) assertNull(wrong, MapScript.pin(base, wrong))
    }

    /** The page gives the line white behind it whatever the theme, and in the dark its letters are light too. */
    @Test fun `the line with who made the map gets the card behind it, that goes with light and dark`() {
        assertTrue(MapScript.ATTACH.contains("e=s.querySelector('.leaflet-control-attribution');if(e)e.style.background='var(--card)'"))
        val style = File("../../public/style.css").readText()
        assertTrue("its letters are in the colour of the text", Regex("""\.mapscreen [^{]*\.leaflet-control-attribution \{[^}]*color: var\(--text\)""").containsMatchIn(style))
        assertTrue("and the page has that card in both themes", Regex("""--card:""").findAll(style).count() >= 2)
    }

    /** `public/map.js` may be changed by somebody who does not know of this app: then this says so. */
    @Test fun `the page still has what the app leans on`() {
        val page = File("../../public/map.js").readText()
        for (name in listOf("'mapscreen'", "'mapsearch'", "'mapresults'", "'mappanel'", "loc-circle loc-other")) assertTrue("$name in public/map.js", name in page)
        assertTrue("the radius is the one slider of the panel, and the circle listens to it", "type: 'range'" in page && "range.addEventListener('input'" in page)
        assertTrue("Leaflet is the page's own global", "window.L" in page)
        val leaflet = File("../../public/leaflet.js").readText()
        assertTrue("a map looks at its size again when the window changes", Regex("""invalidateSize\(\{\s*debounceMoveend:\s*(!0|true)""").containsMatchIn(leaflet))
        val settings = File("../../public/settingsview.js").readText()
        for (name in listOf("'set-only'", "'set-single'")) assertTrue("$name in public/settingsview.js", name in settings)
    }
}
