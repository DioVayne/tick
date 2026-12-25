package nl.detussenpartij.tick.feature.webpages

import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.places.PlaceMap
import nl.detussenpartij.tick.core.places.Spot
import nl.detussenpartij.tick.core.web.PickedPlace
import nl.detussenpartij.tick.core.web.WebAddress
import nl.detussenpartij.tick.core.web.WebTarget
import nl.detussenpartij.tick.ui.FeatureList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pages the app can open as a web page: a fixed list, and nothing from outside the app can add to it. */
class WebPagesFeatureTest {
    private fun context(server: ServerConfig) = FeatureContext(FeatureList.buildFlags(playStore = false), server, MemoryUserSwitches())

    @Test fun `only on a Tick that offers it, so never while logged out`() {
        // Logged out the app has no answer of a server at all.
        assertFalse(WebPagesFeature.available(context(ServerConfig.NONE)))
        assertFalse("an older Tick does not say it", WebPagesFeature.available(context(ServerConfig(flags = mapOf("voiceTasks" to true)))))
        assertFalse(WebPagesFeature.available(context(ServerConfig(flags = mapOf("webLogin" to false)))))
        assertTrue(WebPagesFeature.available(context(ServerConfig(flags = mapOf("webLogin" to true)))))
        assertFalse("it is a way to reach settings, not something to switch off", WebPagesFeature.userSwitchable)
    }

    @Test fun `every page is a path on the Tick itself`() {
        assertEquals(listOf("account", "data", "calendar", "hatrigger", "advanced", "ai"), WebPagesFeature.PAGES.map { it.id })
        // Each is one block of the web app's Settings, by the name NATIVE_SECTIONS in public/native.js knows it.
        assertEquals(WebPagesFeature.PAGES.map { "/?settings=${it.id}" }, WebPagesFeature.PAGES.map { it.path })
        for (page in WebPagesFeature.PAGES) {
            assertTrue(page.path, WebAddress.isOwnPath(page.path))
            assertTrue(WebAddress.isOwnPath(WebAddress.landing(page.path, dark = true)))
            assertEquals(WebTarget.OWN, WebAddress.target("https://tick.example.com", "https://tick.example.com${page.path}"))
        }
    }

    @Test fun `the destination takes the id of a page, never an address`() {
        for (id in listOf("account", "data", "calendar", "hatrigger", "advanced", "ai")) assertNotNull(id, WebPagesFeature.page(id))
        // What an intent, a notification or a link could carry: none of it is a page.
        val outside = listOf(
            null, "", "Account", "account ", "admin", "map", "places", "devices", "users", "accounts", "/?settings=account", "/?map=1", "/admin", "//evil.example", "https://evil.example", "https://evil.example/?settings=account",
            "javascript:alert(1)", "intent://x#Intent;end", "account/../admin", "account?x=https://evil.example", "data\u0000", "*",
        )
        for (arg in outside) assertNull("$arg", WebPagesFeature.page(arg))
    }

    @Test fun `the screen is an overlay of its own, and only there with the feature`() {
        val web = WebPagesFeature.destinations().single()
        assertEquals("web", web.id)
        assertTrue("over the whole screen, with its own top bar", web.overlay)
        val on = FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore = false), MemoryUserSwitches())
        assertNull("no server answer yet: no web pages", on.destination(WebPagesFeature.WEB))
        assertTrue(WebPagesFeature in FeatureList.all)
    }

    // ---------- which rows a person gets ----------

    private fun ids(vararg flags: Pair<String, Boolean>) = WebPagesFeature.rows(ServerConfig(flags = mapOf("webLogin" to true) + flags)).map { it.id }

    @Test fun `a row is only there when the web app has that block for this person`() {
        // Always: the account, the data, Home Assistant and Advanced (public/settingsview.js draws them for everyone).
        assertEquals(listOf("account", "data", "hatrigger", "advanced"), ids())
        assertEquals(listOf("account", "data", "calendar", "hatrigger", "advanced"), ids("calendarFeeds" to true))
        assertEquals(listOf("account", "data", "hatrigger", "advanced"), ids("calendarFeeds" to false))
        // "AI features" as soon as one of them is on for this person (aiFeatures in public/aifeatures.js).
        for (flag in listOf("voiceTasks", "makeSmaller", "aiDuration", "aiManager")) assertEquals(flag, listOf("account", "data", "hatrigger", "advanced", "ai"), ids(flag to true))
        assertEquals(listOf("account", "data", "hatrigger", "advanced"), ids("voiceTasks" to false, "makeSmaller" to false, "aiSort" to true))
        assertEquals(WebPagesFeature.PAGES.map { it.id }, ids("calendarFeeds" to true, "aiManager" to true))
    }

    @Test fun `places and devices have their own screens, and the administrator's pages are not in the app`() {
        for (id in listOf("places", "devices", "phone", "accounts", "users", "reports", "admin", "instance")) assertNull(id, WebPagesFeature.page(id))
        assertFalse(WebPagesFeature.adminRow(ServerConfig.NONE))
        assertFalse(WebPagesFeature.adminRow(ServerConfig(flags = mapOf("webLogin" to true, "isAdmin" to false))))
        assertTrue("an administrator gets the row that opens the Tick in the browser", WebPagesFeature.adminRow(ServerConfig(flags = mapOf("isAdmin" to true))))
    }

    // ---------- the map of the place chooser ----------

    @Test fun `the map is offered only while it can open, and taken away again`() {
        val before = PlaceMap.screen
        try {
            WebPagesFeature.offerMap(true)
            assertNotNull(PlaceMap.screen)
            WebPagesFeature.offerMap(false)
            assertNull("a login that cannot open web pages: the chooser has no map", PlaceMap.screen)
            WebPagesFeature.offerMap(true)
            WebPagesFeature.stop()
            assertNull("the feature went off", PlaceMap.screen)
        } finally {
            PlaceMap.screen = before
        }
    }

    @Test fun `the place of the map gets the name of the page, else the name it had, else Pinned place`() {
        val home = Spot("Home", 52.1, 5.3, 300)
        assertEquals(Spot("Markt 1", 52.2, 5.4, 500), mapSpot(PickedPlace(52.2, 5.4, 500, "Markt 1"), home, "Pinned place"))
        assertEquals("as the web app: a place that is moved keeps its name", Spot("Home", 52.2, 5.4, 500), mapSpot(PickedPlace(52.2, 5.4, 500, ""), home, "Pinned place"))
        assertEquals(Spot("Pinned place", 52.2, 5.4, 500), mapSpot(PickedPlace(52.2, 5.4, 500, "  "), null, "Pinned place"))
        assertEquals(Spot("Pinned place", 52.2, 5.4, 500), mapSpot(PickedPlace(52.2, 5.4, 500, ""), Spot("", 1.0, 2.0, 200), "Pinned place"))
        // The radius once more within what the chooser has, whatever came in.
        assertEquals(2000, mapSpot(PickedPlace(1.0, 2.0, 99_999, "x"), null, "p").radius)
        assertEquals(200, mapSpot(PickedPlace(1.0, 2.0, 1, "x"), null, "p").radius)
        assertEquals(100, mapSpot(PickedPlace(1.0, 2.0, 300, "n".repeat(400)), null, "p").name.length)
    }
}
