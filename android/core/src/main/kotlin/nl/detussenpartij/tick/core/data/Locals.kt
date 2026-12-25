package nl.detussenpartij.tick.core.data

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import nl.detussenpartij.tick.core.feature.FeatureRegistry

/** The data of the app for the screens in this composition; the shell provides it (`TickCore.get(context).repository`). */
val LocalRepository = staticCompositionLocalOf<TickRepository> { error("no TickRepository: the shell provides it") }

/**
 * The features of the app, for the places where a screen offers what other features contribute (the marks on a task
 * row, the blocks of Settings, the switches). Null outside a shell: nothing is contributed.
 */
val LocalFeatures = staticCompositionLocalOf<FeatureRegistry?> { null }

/**
 * Does an enabled feature draw the screen [destination] (an id of `Dest`)? For a screen that offers a way to another
 * feature's screen: the way is only there when the screen is.
 */
@Composable
fun offered(destination: String): Boolean {
    val features = LocalFeatures.current ?: return false
    val enabled by features.enabledFlow.collectAsState()
    return remember(enabled, destination) { enabled.any { f -> f.destinations().any { it.id == destination } } }
}
