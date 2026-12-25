package nl.detussenpartij.tick.core.nav

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * How a screen opens another screen without knowing who draws it: by the id of a
 * [nl.detussenpartij.tick.core.feature.Destination]. The shell of the app implements this with its back stack and
 * provides it through [LocalNavigator].
 */
interface Navigator {
    /** Open the destination [id] on top of the current screen; [arg] is passed to its content (a task id, …). */
    fun open(id: String, arg: String? = null)

    /** Go back one screen. False when there was nothing to go back to. */
    fun back(): Boolean

    /**
     * What a screen shows got another name or is gone (a list was renamed, merged or deleted): every screen [id] with
     * [arg] in the stack shows [to] from now on, or closes when [to] is null. Without this a way back would lead to a
     * screen about something that no longer exists.
     */
    fun replace(id: String, arg: String?, to: String?) {}
}

/** The [Navigator] of the shell this composition is shown in. Outside a shell (a screenshot, a preview) it does nothing. */
val LocalNavigator = staticCompositionLocalOf<Navigator> {
    object : Navigator {
        override fun open(id: String, arg: String?) {}
        override fun back(): Boolean = false
    }
}
