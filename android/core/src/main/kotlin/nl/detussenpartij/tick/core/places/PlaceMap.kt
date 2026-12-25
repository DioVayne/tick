package nl.detussenpartij.tick.core.places

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * What the map is opened with.
 *
 * @property spot the place in hand (centre the map on it, with its radius), or null: start where the map likes.
 * @property exit the circle is for leaving (the map draws its hint for that).
 * @property others the other places of the task, to draw as quiet circles.
 */
class PlaceMapRequest(val spot: Spot?, val exit: Boolean, val others: List<Spot>)

/**
 * THE hook for "Pick on the map" in the place chooser. The native app draws no map itself; whoever has one (the web
 * app's map page in a web view) sets [screen] once, at the start of the app. While it is null the chooser does not
 * offer the map at all.
 *
 * [screen] is drawn over the whole chooser. It gets the [PlaceMapRequest] and must call `done` exactly once: with
 * the place under the pin (`name`, `lat`, `lng`, `radius` in metres within [PlaceRules.RADIUS_MIN] and
 * [PlaceRules.RADIUS_MAX]; the chooser takes it in hand and the user still chooses arriving or leaving there), or
 * with null when the map was closed without choosing. Back must close the map (call `done(null)`).
 */
object PlaceMap {
    var screen: (@Composable (request: PlaceMapRequest, done: (Spot?) -> Unit) -> Unit)? by mutableStateOf(null)
}
