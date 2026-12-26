package nl.detussenpartij.tick.core.tasknotes

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import nl.detussenpartij.tick.logic.Markdown
import nl.detussenpartij.tick.logic.TextCut

/**
 * The notes of a task and whether they are being written, as `createEditor` in public/editor.js keeps them: a read
 * view that becomes a field with the raw text on a tap, and goes back to the read view when writing ends.
 *
 * @param text the notes as they are saved.
 */
@Stable
class NotesState(text: String = "", editing: Boolean = false, draft: String = text) {
    /** The notes the read view shows. */
    var text: String by mutableStateOf(text)
        private set

    /** Is the field with the raw text on the screen? */
    var editing: Boolean by mutableStateOf(editing)
        private set

    /** The raw text in the field while [editing]. */
    var draft: String by mutableStateOf(draft)
        private set

    /** Ticks of this screen that are on their way to the phone's own copy of the task, the oldest first. */
    private val sent = ArrayList<String>()

    /** Was something ticked here that has not come back yet? Then the saved text is behind what this shows. */
    val saving: Boolean get() = sent.isNotEmpty()

    /** A tap on the notes: the field, with the text as it is. */
    fun edit() {
        if (editing) return
        draft = text
        editing = true
    }

    /**
     * The field changed. Text over [MAX] characters is cut off, like the field of the web app refuses it. Returns
     * the text to pass on (`onChange`), or null when nothing changed.
     */
    fun change(value: String): String? {
        val next = TextCut.to(value, MAX)
        if (!editing || next == draft) return null
        draft = next
        return next
    }

    /**
     * Writing ends (Done, back, a tap elsewhere): back to the read view. Returns the text to save (`onCommit`), also
     * when it did not change, as the web app does; null when the field was not open.
     */
    fun finish(): String? {
        if (!editing) return null
        editing = false
        text = draft
        if (saving) sent += text
        return text
    }

    /**
     * The notes as the server has them now. Ignored while writing: a refresh never overwrites what is being typed.
     * And of boxes that are ticked quickly one after the other, the first coming back does not take the last away.
     */
    fun setValue(value: String) {
        if (editing) return
        val at = sent.indexOf(value)
        if (at in 0 until sent.lastIndex) {
            sent.subList(0, at + 1).clear()
        } else {
            sent.clear()
            text = value
        }
    }

    /** What was ticked should have come back by now: [value] is what is saved. */
    fun settle(value: String) {
        sent.clear()
        setValue(value)
    }

    /**
     * A box of a checklist line was tapped: ticks or unticks that one line (`Markdown.toggleTask`) and returns the
     * text to save. [line] is the line the box stands on, as the tree of `Markdown.parse` gives it.
     */
    fun toggle(line: Int): String {
        text = Markdown.toggleTask(text, line)
        sent += text
        return text
    }

    companion object {
        /** How long after the last tick what is saved counts again, whatever it is (ms). */
        internal const val SETTLE_MS = 5_000L

        /** The longest notes the server takes (`MAX_DESCRIPTION`). */
        const val MAX = 10_000

        /** Keeps the notes, and what was being typed, across a rotation. */
        val Saver: Saver<NotesState, Any> = Saver(
            save = { arrayListOf(it.text, it.editing, it.draft) },
            restore = { saved ->
                val (text, editing, draft) = saved as List<*>
                NotesState(text as String, editing as Boolean, draft as String)
            },
        )
    }
}

/**
 * A [NotesState] that survives a rotation and follows [text] (what is saved): another text is shown as soon as it
 * comes, except while writing. Pass the task's id as [key] so another task starts fresh.
 */
@Composable
fun rememberNotesState(text: String, key: Any? = null): NotesState {
    val state = rememberSaveable(key, saver = NotesState.Saver) { NotesState(text) }
    LaunchedEffect(state, text) { state.setValue(text) }
    LaunchedEffect(state, text, state.text) {
        if (!state.saving) return@LaunchedEffect
        delay(NotesState.SETTLE_MS)
        state.settle(text)
    }
    return state
}
