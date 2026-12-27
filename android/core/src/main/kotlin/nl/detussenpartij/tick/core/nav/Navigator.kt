package nl.detussenpartij.tick.core.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
     * Closes the screen [id] with [arg], wherever it is in the stack, and no other: what lies on top of it stays. False,
     * and nothing happens, when it is not open (any more). A screen closes itself with [rememberClose].
     */
    fun close(id: String, arg: String?): Boolean = back()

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

/** The screen a composition belongs to, as it stands in the back stack: the id of its destination and what it was opened with; [under] is where back leads, for a sheet or panel over a screen. */
class Place(val id: String, val arg: String?, val under: Under? = null)

/** The screen under another one, where going back from it leads, and what that is called ("All", "Groceries"). With [sentence] that says by itself that it goes back ("Back to tidying up"). */
data class Under(val id: String, val arg: String?, val title: String, val sentence: Boolean = false)

/** The [Place] of the screen that is drawn; the shell provides it around every screen. Null outside a shell. */
val LocalPlace = staticCompositionLocalOf<Place?> { null }

/**
 * How a screen closes itself: only itself, also when another screen was opened over it meanwhile, and not at all when it
 * is gone already. For everything that may come late (an answer of the server, a drive that ends) this, and never
 * [Navigator.back], which closes whatever is on top at that moment. It tells whether the screen was still there.
 */
@Composable
fun rememberClose(): () -> Boolean {
    val nav = LocalNavigator.current
    val place = LocalPlace.current
    return remember(nav, place) { { if (place == null) nav.back() else nav.close(place.id, place.arg) } }
}
