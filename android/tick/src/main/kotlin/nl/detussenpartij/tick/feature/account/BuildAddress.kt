package nl.detussenpartij.tick.feature.account

import nl.detussenpartij.tick.BuildConfig

/**
 * The address this build was made with (`tickBase` in tick/build.gradle). A build of your own is fixed on it; the
 * Google Play app only starts there and can log in on any Tick; the general app has none and asks.
 */
internal object BuildAddress {
    /** Where the login starts when no address was used yet; empty in the general app. */
    const val START: String = BuildConfig.TICK_BASE

    /** The only address this build logs in on, or empty when the user may choose one. */
    val fixed: String = fixed(START, BuildConfig.ANY_HOST)

    fun fixed(start: String, anyHost: Boolean): String = if (anyHost) "" else start
}
