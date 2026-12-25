package nl.detussenpartij.tick.feature.push

import android.content.Context
import nl.detussenpartij.tick.core.notify.PushSource

/**
 * The build with push (the default): Firebase Cloud Messaging. The counterpart without it is `src/nopush/kotlin`
 * (`-PtickPush=off`).
 */
internal object PushBackend {
    const val IN_BUILD = true

    fun source(context: Context): PushSource? = FirebasePush(context)
}
