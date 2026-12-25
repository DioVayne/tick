package nl.detussenpartij.tick.feature.webpages

import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.feature.ServerConfig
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
        assertEquals(listOf("account", "data"), WebPagesFeature.PAGES.map { it.id })
        assertEquals(listOf("/?settings=account", "/?settings=data"), WebPagesFeature.PAGES.map { it.path })
        for (page in WebPagesFeature.PAGES) {
            assertTrue(page.path, WebAddress.isOwnPath(page.path))
            assertTrue(WebAddress.isOwnPath(WebAddress.landing(page.path, dark = true)))
            assertEquals(WebTarget.OWN, WebAddress.target("https://tick.example.com", "https://tick.example.com${page.path}"))
        }
    }

    @Test fun `the destination takes the id of a page, never an address`() {
        assertNotNull(WebPagesFeature.page("account"))
        assertNotNull(WebPagesFeature.page("data"))
        // What an intent, a notification or a link could carry: none of it is a page.
        val outside = listOf(
            null, "", "Account", "account ", "admin", "/?settings=account", "/admin", "//evil.example", "https://evil.example", "https://evil.example/?settings=account",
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
}
