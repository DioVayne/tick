package nl.detussenpartij.tick.core.tasknotes

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The texts of the notes of a task, as resource ids: `:core` has no strings of its own. The app fills them in once,
 * from the keys of public/i18n.js.
 */
@Immutable
class NotesTexts(
    /** `detail.description`: what a screen reader calls the field. */
    @param:StringRes val label: Int,
    /** `dp.change`: what a tap on the notes does. */
    @param:StringRes val edit: Int,
    /** `dp.done`: the button that ends writing. */
    @param:StringRes val done: Int,
    /** `detail.add_description`: what stands there while there are no notes. */
    @param:StringRes val placeholder: Int,
)

/** The texts of the notes; the app provides them next to the theme. */
val LocalNotesTexts = staticCompositionLocalOf<NotesTexts> { error("No NotesTexts provided") }
