package nl.detussenpartij.tick.core.data

import androidx.compose.runtime.staticCompositionLocalOf
import nl.detussenpartij.tick.core.feature.FeatureRegistry

/** The data of the app for the screens in this composition; the shell provides it (`TickCore.get(context).repository`). */
val LocalRepository = staticCompositionLocalOf<TickRepository> { error("no TickRepository: the shell provides it") }

/**
 * The features of the app, for the places where a screen offers what other features contribute (the marks on a task
 * row, the blocks of Settings, the switches). Null outside a shell: nothing is contributed.
 */
val LocalFeatures = staticCompositionLocalOf<FeatureRegistry?> { null }
