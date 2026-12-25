package nl.detussenpartij.tick.core.tasklist

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The texts of what a row does besides ticking (swipe, drag, its menu) and of the list picker, as string resources of
 * the app, like [TaskTexts]. The shell provides them through [LocalListTexts].
 */
@Immutable
class ListTexts(
    /** "Deleted." (swipe.deleted). */
    @param:StringRes val deleted: Int,
    /** "Moved to {list}." (swipe.moved). */
    @param:StringRes val moved: Int,
    /** "Undo" on the line of a delete or a move (render.undo; the line of a tick has its own word, render.cancel). */
    @param:StringRes val undo: Int,
    /** "Pin to the top" and "Unpin" (detail.pin, detail.unpin). */
    @param:StringRes val pin: Int,
    @param:StringRes val unpin: Int,
    /** "Move to list…" (nat.move_to_list). */
    @param:StringRes val moveTo: Int,
    /** "Delete" (detail.delete). */
    @param:StringRes val delete: Int,
    /** "Move up" and "Move down": what a screen reader offers instead of dragging (nat.move_up, nat.move_down). */
    @param:StringRes val moveUp: Int,
    @param:StringRes val moveDown: Int,
    /** "Drag to move": what holding a row does (render.drag). */
    @param:StringRes val drag: Int,
    /** The question before a shared task goes to the trash (detail.delete_title, detail.confirm_delete_shared {title}). */
    @param:StringRes val deleteTitle: Int,
    @param:StringRes val deleteShared: Int,
    /** "Cancel" (dialog.cancel). */
    @param:StringRes val cancel: Int,
    /** The list picker: "Choose a list", "New list…", "List name", "Name of the new list" and the button that makes it. */
    @param:StringRes val pick: Int,
    @param:StringRes val newList: Int,
    @param:StringRes val listName: Int,
    @param:StringRes val newListName: Int,
    @param:StringRes val add: Int,
)

val LocalListTexts = staticCompositionLocalOf<ListTexts> { error("no ListTexts: the shell provides them") }
