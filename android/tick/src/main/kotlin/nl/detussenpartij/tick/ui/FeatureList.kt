package nl.detussenpartij.tick.ui

import nl.detussenpartij.tick.core.feature.BuildFlags
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.feature.push.PushFeature
import nl.detussenpartij.tick.feature.reminders.RemindersFeature
import nl.detussenpartij.tick.feature.today.TodayFeature

/**
 * Every feature of the app, one line each. This list and the feature's own package are the only places that know
 * a feature exists: to add one, make `feature/<id>/` with an object that implements [Feature] and add it here.
 */
object FeatureList {
    val all: List<Feature> = listOf(
        TodayFeature,
        RemindersFeature,
        PushFeature,
    )

    /** The screen the app opens on. */
    const val START = TodayFeature.SCREEN

    /**
     * Ids of features the Google Play build does not contain: Play does not allow them, or they would need a new
     * Data safety form (docs/native-plan.md, "Feature switches"). An id nobody registered yet is harmless.
     */
    val PLAY_LEAVES_OUT: Set<String> = setOf("voice", "road")

    fun buildFlags(playStore: Boolean) = BuildFlags(playStore = playStore, compiledOut = if (playStore) PLAY_LEAVES_OUT else emptySet())
}
