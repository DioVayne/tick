package nl.detussenpartij.tick.core.tasknotes

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
 * The field that is open is not yet a change: only what was typed in it is saved. While nothing is, notes that change
 * elsewhere come into the field; once something is typed, that counts, over what changes elsewhere meanwhile (the
 * server keeps the newest change of a field, it does not join two texts).
 *
 * @param text the notes as they are saved.
 */
@Stable
class NotesState(text: String = "", editing: Boolean = false, draft: String = text, base: String = text, sent: List<String> = emptyList()) {
    /** The notes the read view shows. */
    var text: String by mutableStateOf(text)
        private set

    /** Is the field with the raw text on the screen? */
    var editing: Boolean by mutableStateOf(editing)
        private set

    /** The raw text in the field while [editing]. */
    var draft: String by mutableStateOf(draft)
        private set

    /** The text [draft] was made from: what was there when the field opened, or what was saved from it last. */
    private var base: String by mutableStateOf(base)

    /** Was something typed that was not given out to be saved yet? */
    val typed: Boolean get() = editing && draft != base

    /** Texts of this screen that are on their way to the phone's own copy of the task, the oldest first. */
    private val sent = ArrayList(sent)

    /** How often something was sent: [settle] counts from the last time. */
    internal var saves: Int by mutableIntStateOf(0)
        private set

    /** Was something saved here that has not come back yet? Then the saved text is behind what this shows. */
    val saving: Boolean get() = sent.isNotEmpty()

    private fun send(value: String): String {
        sent += value
        saves++
        return value
    }

    /** A tap on the notes: the field, with the text as it is. */
    fun edit() {
        if (editing) return
        draft = text
        base = text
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

    /** Typing rests, or the panel closes: the text to save now, or null when nothing was typed since the last time. The field stays open. */
    fun submit(): String? {
        if (!typed) return null
        base = draft
        return send(draft)
    }

    /**
     * Writing ends (Done, back, a tap elsewhere): back to the read view. Returns the text to save (`onCommit`), or null
     * when nothing was typed (since it was last saved): the notes may have changed elsewhere while the field was open.
     */
    fun finish(): String? {
        if (!editing) return null
        val last = submit()
        editing = false
        text = draft
        return last
    }

    /**
     * The notes as the server has them now. Never over what is being typed; a field in which nothing was typed yet
     * gets the new text. And of what is saved here quickly one after the other, the first coming back does not take the last away.
     */
    fun setValue(value: String) {
        val at = sent.indexOf(value)
        if (at in 0 until sent.lastIndex) {
            sent.subList(0, at + 1).clear()
            return
        }
        // While writing, what was saved from the field is still on its way: this is from before it.
        if (editing && at < 0 && saving) return
        sent.clear()
        when {
            !editing -> text = value
            !typed || value == draft -> {
                text = value
                draft = value
                base = value
            }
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
        return send(text)
    }

    companion object {
        /** How long after the last tick what is saved counts again, whatever it is (ms). */
        internal const val SETTLE_MS = 5_000L

        /** The longest notes the server takes (`MAX_DESCRIPTION`). */
        const val MAX = 10_000

        /** Keeps the notes, and what was being typed, across a rotation. */
        val Saver: Saver<NotesState, Any> = Saver(
            save = { arrayListOf(it.text, it.editing, it.draft, it.base, ArrayList(it.sent)) },
            restore = { saved ->
                val (text, editing, draft, base, sent) = saved as List<*>
                NotesState(text as String, editing as Boolean, draft as String, base as String, (sent as List<*>).filterIsInstance<String>())
            },
        )
    }
}

/**
 * A [NotesState] that survives a rotation and follows [text] (what is saved): another text is shown as soon as it
 * comes, except over what is being typed. Pass the task's id as [key] so another task starts fresh.
 */
@Composable
fun rememberNotesState(text: String, key: Any? = null): NotesState {
    val state = rememberSaveable(key, saver = NotesState.Saver) { NotesState(text) }
    LaunchedEffect(state, text) { state.setValue(text) }
    LaunchedEffect(state, text, state.saves) {
        if (!state.saving) return@LaunchedEffect
        delay(NotesState.SETTLE_MS)
        state.settle(text)
    }
    return state
}
