package nl.detussenpartij.tick.feature.push

import android.content.Context
import nl.detussenpartij.tick.core.notify.PushSource

/**
 * The build without push (`-PtickPush=off`): no Firebase library, no service, nothing of Google in the app. The
 * counterpart with Firebase is `src/push/kotlin`.
 */
internal object PushBackend {
    const val IN_BUILD = false

    @Suppress("UNUSED_PARAMETER")
    fun source(context: Context): PushSource? = null
}
