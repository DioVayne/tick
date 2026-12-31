package nl.detussenpartij.tick.core.web

import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.places.MapPin
import nl.detussenpartij.tick.core.places.PlaceMapControl
import nl.detussenpartij.tick.core.places.PlaceMapDriver
import nl.detussenpartij.tick.core.places.PlaceMapPhase
import nl.detussenpartij.tick.core.places.PlaceRules
import nl.detussenpartij.tick.core.places.Spot
import java.util.Locale

/**
 * The map of the screens that pick a place (`PlaceMap.screen`): a page of the Tick in a page host, with only a map and
 * its pin. There are two of those pages, and [TickRepository.openMap] says which one this Tick has:
 *
 * - the page without a login ([OpenMapPage]), made for the app;
 * - on an older Tick the map page of the web app ([LoginMapPage]), that needs a login which may open web pages.
 *
 * It covers the page until the map is really there, and says how it stands in [PlaceMapControl.phase].
 */
@Composable
fun WebMap(map: PlaceMapControl, texts: WebTexts, modifier: Modifier = Modifier) {
    val repo = LocalRepository.current
    val base = remember { (repo.account.value as? AccountState.LoggedIn)?.base.orEmpty() }
    // The map that is open stays: only when its own page turns out to be gone ([OpenMapPage]) the other takes its place.
    var open by remember(map) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(map) { repo.openMap.collect { if (open == null || !it) open = it } }

    val colors = TickTheme.colors
    Box(modifier.clipToBounds().background(colors.fill)) {
        when (open) {
            true -> key(map) { OpenMapPage(map, base) }
            false -> LoginMapPage(map, base, texts)
            null -> Unit
        }
        if (map.phase != PlaceMapPhase.SHOWN) {
            Box(Modifier.fillMaxSize().background(colors.fill), contentAlignment = Alignment.Center) {
                if (map.phase == PlaceMapPhase.LOADING) {
                    Text(
                        stringResource(texts.loading),
                        style = TickTheme.type.label,
                        color = colors.muted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        }
    }
}

/**
 * The map page of the web app (`/?map=1`, public/map.js), opened with the login. What stood around the map in that page
 * (the search, the radius, the buttons) is hidden: the app has its own, in the look of the web app. See [MapScript] for
 * how the two talk.
 */
@Composable
private fun LoginMapPage(map: PlaceMapControl, base: String, texts: WebTexts) {
    val path = remember(map) { WebAddress.mapPath(map.start) }
    val state = remember(map) { WebPageState() }
    val keep = rememberSaveable(saver = KeepSaver) { WebKeep() }

    val phase = state.phase
    // The page closed itself: it could not load its map, or somebody pressed Escape on a keyboard.
    val finished = state.finished != null
    LaunchedEffect(map, phase, finished, state.generation) {
        map.driver = null
        map.phase = when {
            finished || phase == WebPhase.FAILED -> PlaceMapPhase.FAILED
            phase == WebPhase.NEEDS_LOGIN -> PlaceMapPhase.NEEDS_LOGIN
            phase == WebPhase.OFFLINE -> PlaceMapPhase.OFFLINE
            else -> PlaceMapPhase.LOADING
        }
        if (finished || phase != WebPhase.SHOWN) return@LaunchedEffect
        val view = keep.view ?: return@LaunchedEffect
        val there = withTimeoutOrNull(MAP_MS) {
            while (!WebHost.holds(view, MapScript.ATTACH)) delay(STEP_MS)
            true
        }
        if (there == true) map.driver = WebMapDriver(view, base)
        map.phase = if (there == true) PlaceMapPhase.SHOWN else PlaceMapPhase.FAILED
    }

    PageHost(base, path, state, keep, texts)
}

/** How long the page gets to put its map on the screen. Leaflet and the page's own modules come over the network. */
internal const val MAP_MS = 20_000L
internal const val STEP_MS = 80L

/** How long the map may take to say where its pin is. */
internal const val PIN_MS = 1_000L

/** The map of [LoginMapPage] while it is on the screen. */
private class WebMapDriver(private val view: WebView, private val base: String) : PlaceMapDriver {
    private fun tell(script: String?) {
        if (script != null) view.evaluateJavascript(script, null)
    }

    override fun show(lat: Double, lng: Double) = tell(MapScript.show(lat, lng))

    override fun radius(metres: Int) = tell(MapScript.radius(metres))

    override fun others(places: List<Spot>) = tell(MapScript.others(places))

    override suspend fun pin(): MapPin? = withTimeoutOrNull(PIN_MS) { MapScript.pin(base, WebHost.ask(view, MapScript.PIN)) }
}

/**
 * How the app works the map of the web app's own page (public/map.js) without changing that page and without giving it
 * a way into the app: as everywhere in the page host there is no JavaScript interface. The app asks, in fixed texts
 * with nothing but numbers of its own in them; the page answers yes or no, or where its pin is ([PIN]), and that answer
 * is read as strictly as the address a finished map page goes to ([WebAddress.placeResult]).
 *
 * What it leans on in the page is held by `MapScriptTest`: the classes of the map screen, and that Leaflet's map calls
 * its own `invalidateSize` when the window changes size (that is how the app gets hold of the map, which the page keeps
 * to itself).
 */
internal object MapScript {
    /** The parts of the page's map screen that the app has itself. */
    private val HIDDEN = listOf(".mapsearch", ".mapresults", ".mappanel")

    /**
     * Is the map there and does it listen? Asked again and again until it is yes. The first time it finds the map; once
     * it has it, it hides what stood around it and gives the map the whole page.
     */
    val ATTACH: String =
        "(function(){var w=window,s=document.querySelector('.mapscreen');if(!s||!w.L)return false;" +
            "var t=w.tickMap;if(!t){t=w.tickMap={};var p=w.L.Map.prototype,o=p.invalidateSize;" +
            "p.invalidateSize=function(){p.invalidateSize=o;t.map=this;return o.apply(this,arguments)}}" +
            "if(!t.map){w.dispatchEvent(new Event('resize'));return false}" +
            "if(!t.on){t.on=true;var m=t.map;s.style.display='flex';" +
            HIDDEN.joinToString("") { "h('$it');" } +
            // The line with who made the map: the map's own style keeps it white, with the light letters of the dark theme on it.
            "var e=s.querySelector('.leaflet-control-attribution');if(e)e.style.background='var(--card)';" +
            "m.eachLayer(function(l){if(/loc-other/.test((l.options||{}).className||''))l.remove()});" +
            "t.others=w.L.layerGroup().addTo(m);var g=function(){t.moved=true};m.on('dragstart',g);m.on('keydown',g);m.invalidateSize()}" +
            "return true;function h(c){var e=s.querySelector(c);if(e)e.style.display='none'}})()"

    /** Puts a point under the pin, close enough to see the streets, at once: a map that is still sliding is nowhere. */
    fun show(lat: Double, lng: Double): String? {
        val at = point(lat, lng) ?: return null
        return "(function(t){if(t&&t.map){t.map.setView([$at],Math.max(t.map.getZoom(),15),{animate:false});t.moved=false}})(window.tickMap)"
    }

    /** The page's own slider, that its circle listens to. */
    fun radius(metres: Int): String =
        "(function(r){if(r){r.value=${PlaceRules.clampRadius(metres.toDouble())};r.dispatchEvent(new Event('input'))}})(document.querySelector('.mappanel input[type=range]'))"

    /** The quiet circles, as `drawOthers` in public/map.js draws them. */
    fun others(places: List<Spot>): String {
        val list = places.mapNotNull { p -> point(p.lat, p.lng)?.let { "[$it,${PlaceRules.clampRadius(p.radius.toDouble())}]" } }
        return "(function(t){if(t&&t.others){t.others.clearLayers();[${list.joinToString(",")}].forEach(function(o){" +
            "window.L.circle([o[0],o[1]],{radius:o[2],className:'loc-circle loc-other',interactive:false}).addTo(t.others)})}})(window.tickMap)"
    }

    /** Where the pin is: whether the map was moved by hand, and then the address of a finished map page (`placeUrl`). */
    const val PIN: String =
        "(function(t){if(!t||!t.map)return null;var c=t.map.getCenter().wrap();" +
            "return (t.moved?'1':'0')+'${WebAddress.DONE_PATH}?why=place&lat='+c.lat.toFixed(6)+'&lng='+c.lng.toFixed(6)+'&radius=${PlaceRules.RADIUS_MIN}&name='})(window.tickMap)"

    /** The answer to [PIN], as the page host gives it (JSON); null for everything that is not exactly that. */
    fun pin(base: String, answer: String?): MapPin? {
        val text = try {
            (TickJson.parseToJsonElement(answer ?: return null) as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        } catch (_: SerializationException) {
            return null
        }
        val moved = when (text.firstOrNull()) {
            '1' -> true
            '0' -> false
            else -> return null
        }
        return WebAddress.placeResult(base, base + text.drop(1))?.let { MapPin(it.lat, it.lng, moved) }
    }

    private fun point(lat: Double, lng: Double): String? {
        if (!lat.isFinite() || !lng.isFinite() || lat !in -90.0..90.0 || lng !in -180.0..180.0) return null
        return String.format(Locale.ROOT, "%.6f,%.6f", lat, lng)
    }
}
