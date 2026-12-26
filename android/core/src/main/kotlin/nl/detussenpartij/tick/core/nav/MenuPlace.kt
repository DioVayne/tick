package nl.detussenpartij.tick.core.nav

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect

/**
 * Where the menu of a list ([Dest.LIST_MENU]) opens: at what was tapped or held for it, as in public/listmenu.js. That
 * is the title of the screen, or the row of the list in the drawer. The shell keeps it and the title and the rows say
 * where they are; the menu draws itself there. All in px from the top left of the window.
 *
 * @param list the list whose row in the drawer was held, or null: the title was tapped. Kept over a rotation; the row
 *   then says anew where it is.
 */
class MenuPlace(list: String? = null) {
    var list: String? by mutableStateOf(list)
        private set

    /** The room of the title in the top bar. */
    var title: Rect by mutableStateOf(Rect.Zero)

    /** Where the row of [list] is, once it said so. */
    var row: Rect? by mutableStateOf(null)

    val now: Rect get() = row?.takeIf { list != null } ?: title

    fun atTitle() {
        list = null
        row = null
    }

    fun atRow(of: String, at: Rect) {
        list = of
        row = at
    }

    companion object {
        val Saver = Saver<MenuPlace, String>(save = { it.list.orEmpty() }, restore = { MenuPlace(it.ifEmpty { null }) })
    }
}

/** The [MenuPlace] of the shell around this composition. Outside a shell the top left corner. */
val LocalMenuPlace = staticCompositionLocalOf { MenuPlace() }
