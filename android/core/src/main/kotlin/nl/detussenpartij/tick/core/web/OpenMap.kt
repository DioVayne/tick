package nl.detussenpartij.tick.core.web

import android.webkit.WebView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.TickColors
import nl.detussenpartij.tick.core.design.TickPalettes
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.places.MapPin
import nl.detussenpartij.tick.core.places.PlaceMapControl
import nl.detussenpartij.tick.core.places.PlaceMapDriver
import nl.detussenpartij.tick.core.places.PlaceMapPhase
import nl.detussenpartij.tick.core.places.PlaceMapRequest
import nl.detussenpartij.tick.core.places.PlaceRules
import nl.detussenpartij.tick.core.places.Spot
import java.util.Locale

/** Where the page host of the map without a login is. No Android in here, so every step has a test. Main thread only. */
internal class OpenMapState : OpenMapEvents {
    var phase by mutableStateOf(WebPhase.LOADING)
        private set

    /** With [WebPhase.FAILED]: this Tick does not have the page. */
    var gone = false
        private set

    override fun shown() {
        // The error page of a load that failed is "a page on screen" too: it comes after, and never counts.
        if (phase == WebPhase.LOADING) phase = WebPhase.SHOWN
    }

    override fun missing() {
        if (phase == WebPhase.OFFLINE || phase == WebPhase.FAILED) return
        gone = true
        phase = WebPhase.FAILED
    }

    override fun failed(offline: Boolean) {
        if (phase == WebPhase.OFFLINE || phase == WebPhase.FAILED) return
        phase = if (offline) WebPhase.OFFLINE else WebPhase.FAILED
    }

    override fun crashed() {
        phase = WebPhase.FAILED
    }
}

/**
 * The map without a login (`GET /app-map`, "The map of the native app" in ARCHITECTURE.md): its one address in a page host
 * of its own ([MapWebClient]). No one-time link and no key: the page knows nothing of the account, and what it has to
 * know (the place, the other places, the theme) the app says to it once it is there ([OpenMapScript]), never in the
 * address. Nothing of it is kept, and the session of the other pages is neither used nor ended.
 *
 * It does not try again by itself: "Try again" makes a new [PlaceMapControl], and with it a new page.
 */
@Composable
internal fun OpenMapPage(map: PlaceMapControl, base: String) {
    val repo = LocalRepository.current
    val colors = TickTheme.colors
    val now by rememberUpdatedState(colors)
    val language = if (LocalConfiguration.current.locales[0].language == "nl") "nl" else "en"
    val state = remember { OpenMapState() }
    val keep = remember { WebKeep() }

    LaunchedEffect(state.phase) {
        map.driver = null
        map.phase = when (state.phase) {
            WebPhase.LOADING -> PlaceMapPhase.LOADING
            WebPhase.OFFLINE -> PlaceMapPhase.OFFLINE
            WebPhase.SHOWN -> {
                val view = keep.view
                val up = view != null && withTimeoutOrNull(MAP_MS) { begin(view, map.start, now) } == true
                if (view != null && up) map.driver = OpenMapDriver(view)
                if (up) PlaceMapPhase.SHOWN else PlaceMapPhase.FAILED
            }
            // The Tick says it has this map no more: then the other one takes its place, or the reason why there is none.
            else -> if (state.gone && repo.openMapMissing()) PlaceMapPhase.LOADING else PlaceMapPhase.FAILED
        }
    }
    LaunchedEffect(colors, map.phase) {
        if (map.phase == PlaceMapPhase.SHOWN) keep.view?.evaluateJavascript(OpenMapScript.theme(colors.isDark, retro(colors)), null)
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            pageHost(ctx, keep, { state.failed(offline = false) }) {
                WebHost.configure(this)
                // This page keeps nothing.
                settings.domStorageEnabled = false
                setBackgroundColor(colors.fill.toArgb())
                webViewClient = MapWebClient(base, state) { url -> WebHost.openInBrowser(ctx, url) }
                keep.view = this
                val url = WebAddress.openMap(base)
                // The app may speak another language than the phone, and the page only has this to know it by.
                if (url == null) state.failed(offline = false) else loadUrl(url, mapOf("Accept-Language" to language))
            }
        },
        onRelease = { view -> release(view, keep) },
    )
}

private fun retro(colors: TickColors): Boolean = TickPalettes.of(colors).id == TickPalettes.Retro.id

/** Waits for the map of the page and sets it once; false when the page says that it failed, or that it did not take it. */
private suspend fun begin(view: WebView, start: PlaceMapRequest, colors: TickColors): Boolean {
    while (!WebHost.holds(view, OpenMapScript.READY)) {
        if (WebHost.holds(view, OpenMapScript.FAILED)) return false
        delay(STEP_MS)
    }
    return WebHost.holds(view, OpenMapScript.start(start, colors.isDark, retro(colors)))
}

/** The map of [OpenMapPage] while it is on the screen. */
private class OpenMapDriver(private val view: WebView) : PlaceMapDriver {
    private fun tell(script: String?) {
        if (script != null) view.evaluateJavascript(script, null)
    }

    override fun show(lat: Double, lng: Double) = tell(OpenMapScript.show(lat, lng))

    override fun radius(metres: Int) = tell(OpenMapScript.radius(metres))

    override fun others(places: List<Spot>) = tell(OpenMapScript.others(places))

    override suspend fun pin(): MapPin? = withTimeoutOrNull(PIN_MS) { OpenMapScript.pin(WebHost.ask(view, OpenMapScript.PIN)) }
}

/**
 * What the app says to the map without a login: calls of `window.tickMap` (public/appmap.js), the object that page made
 * for it. Fixed texts with nothing but numbers and yes or no of the app's own in them, never a name; and one answer that
 * is read strictly ([pin]).
 */
internal object OpenMapScript {
    /** Is the map there and does it listen? */
    const val READY = "!!(window.tickMap&&window.tickMap.ready)"

    /** The page could not make its map. */
    const val FAILED = "!!(window.tickMap&&window.tickMap.failed)"

    /** Everything at once; the answer is `true` when the page took it. A place that is not on the map counts as none. */
    fun start(request: PlaceMapRequest, dark: Boolean, retro: Boolean): String =
        "window.tickMap.start({at:${request.spot?.let(::place)},exit:${request.exit},others:${places(request.others)},dark:$dark,retro:$retro})"

    /** Puts a point under the pin; null for one that is not on the map. */
    fun show(lat: Double, lng: Double): String? = point(lat, lng)?.let { "window.tickMap.show($it)" }

    fun radius(metres: Int): String = "window.tickMap.radius(${metres(metres)})"

    fun others(places: List<Spot>): String = "window.tickMap.others(${places(places)})"

    fun theme(dark: Boolean, retro: Boolean): String = "window.tickMap.theme($dark,$retro)"

    /** Where the pin is: `{moved, lat, lng}`, or null. */
    const val PIN = "window.tickMap.pin()"

    /** The answer to [PIN], as the page host gives it (JSON); null for everything that is not exactly that. */
    fun pin(answer: String?): MapPin? {
        val said = try {
            TickJson.parseToJsonElement(answer ?: return null) as? JsonObject
        } catch (_: SerializationException) {
            null
        }
        if (said == null || said.keys != PIN_KEYS) return null
        val moved = when (bare(said, "moved")) {
            "true" -> true
            "false" -> false
            else -> return null
        }
        val lat = degrees(said, "lat", 90.0) ?: return null
        val lng = degrees(said, "lng", 180.0) ?: return null
        return MapPin(lat, lng, moved)
    }

    /** What stands there without quotes: a number or yes or no, not a text that looks like one. */
    private fun bare(said: JsonObject, key: String): String? = (said[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content

    private fun degrees(said: JsonObject, key: String, max: Double): Double? =
        bare(said, key)?.takeIf { NUMBER.matches(it) }?.toDoubleOrNull()?.takeIf { it in -max..max }

    private fun metres(metres: Int): Int = metres.coerceIn(PlaceRules.RADIUS_MIN, PlaceRules.RADIUS_MAX)

    private fun places(places: List<Spot>): String = places.mapNotNull(::place).take(PlaceRules.MAX_PLACES - 1).joinToString(",", "[", "]")

    private fun place(spot: Spot): String? = point(spot.lat, spot.lng)?.let { "[$it,${metres(spot.radius)}]" }

    /** "<lat>,<lng>" in plain digits (never 1.0E-5), or null for a point that is not on the map. */
    private fun point(lat: Double, lng: Double): String? {
        if (!lat.isFinite() || !lng.isFinite() || lat !in -90.0..90.0 || lng !in -180.0..180.0) return null
        return String.format(Locale.ROOT, "%.6f,%.6f", lat, lng)
    }

    private val PIN_KEYS = setOf("moved", "lat", "lng")

    // A number as JSON writes it, of at most three digits before the point.
    private val NUMBER = Regex("^-?[0-9]{1,3}(?:\\.[0-9]{1,17})?(?:[eE][+-]?[0-9]{1,2})?$")
}
