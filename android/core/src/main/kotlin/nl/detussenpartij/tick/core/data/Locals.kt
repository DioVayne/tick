package nl.detussenpartij.tick.core.data

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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

/** Is the feature [id] there and switched on now? For a sentence that names what else is on the page. */
@Composable
fun featureOn(id: String): Boolean {
    val enabled by (LocalFeatures.current ?: return false).enabledFlow.collectAsState()
    return enabled.any { it.id == id }
}

/** Is there no connection now, as the last round of the sync found it? Draws again only when that changes. */
@Composable
fun isOffline(): Boolean {
    val repo = LocalRepository.current
    val offline by remember(repo) { repo.syncState.map { it.offline }.distinctUntilChanged() }.collectAsStateWithLifecycle(false)
    return offline
}
