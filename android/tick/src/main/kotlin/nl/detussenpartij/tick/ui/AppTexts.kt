package nl.detussenpartij.tick.ui

import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.tasklist.ListTexts
import nl.detussenpartij.tick.core.tasklist.TaskTexts

/** The app's texts for the parts `:core` draws (it has no texts of its own): see [TaskTexts] and [ListTexts]. */
object AppTexts {
    val task = TaskTexts(
        check = R.string.render_check_named,
        undoNamed = R.string.render_undo_named,
        reopenNamed = R.string.render_reopen_named,
        undo = R.string.render_cancel,
        moreDone = R.string.render_more_done,
        late = R.string.today_late_short,
        subsProgress = R.string.render_subs_progress,
        pinned = R.string.nat_pinned,
        star = R.string.today_star,
        openList = R.string.render_open_list,
        repeats = R.string.nat_repeats,
        waitFrom = R.string.condall_wait_from,
        waitPlace = R.string.condall_wait_place,
        waitTrigger = R.string.condall_wait_trigger,
        placeMore = R.string.places_and_more,
    )

    val list = ListTexts(
        deleted = R.string.swipe_deleted,
        moved = R.string.swipe_moved,
        undo = R.string.render_undo,
        pin = R.string.detail_pin,
        unpin = R.string.detail_unpin,
        moveTo = R.string.nat_move_to_list,
        delete = R.string.detail_delete,
        moveUp = R.string.nat_move_up,
        moveDown = R.string.nat_move_down,
        drag = R.string.render_drag,
        deleteTitle = R.string.detail_delete_title,
        deleteShared = R.string.detail_confirm_delete_shared,
        cancel = R.string.dialog_cancel,
        pick = R.string.lists_pick,
        newList = R.string.lists_new_list,
        listName = R.string.ui_list_name,
        newListName = R.string.ui_new_list_name,
        add = R.string.ui_add,
    )
}
