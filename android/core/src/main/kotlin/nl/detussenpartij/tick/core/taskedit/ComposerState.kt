package nl.detussenpartij.tick.core.taskedit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.data.DayPrefs
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.tasklist.ListFollow
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.logic.QuickDate
import nl.detussenpartij.tick.logic.TextCut
import nl.detussenpartij.tick.logic.Today
import nl.detussenpartij.tick.logic.WallClock
import java.time.Instant
import java.time.ZoneId

/** Which box of the composer is open under its line. */
enum class Editing { NOTES, SUBTASKS }

/**
 * A task that is being made: what is typed and picked in the composer (`v`, `more`, `editing` and `ignored` in
 * public/composer.js).
 *
 * @property list the list that was picked; null for the list of the screen ([ComposerRules.defaultList]).
 * @property fields what the lines of features put on the new task (`location`, …), by the name of the field the
 *   server takes when a task is made.
 * @property more "Description, subtasks…" was tapped: the lines for the notes and the subtasks are there.
 * @property ignored the words of a suggested time that was dismissed with Ignore ([Guess.match]).
 * @property subtask what stands in the field for a subtask and was not added yet. Save leaves it out, as the web app does.
 */
data class ComposerDraft(
    val title: String = "",
    val remind: Instant? = null,
    val repeat: String? = null,
    val list: String? = null,
    val description: String = "",
    val subtasks: List<String> = emptyList(),
    val fields: Map<String, JsonElement> = emptyMap(),
    val more: Boolean = false,
    val editing: Editing? = null,
    val ignored: String = "",
    val subtask: String = "",
) {
    /** Something besides the title is filled in (`filled`). */
    val filled: Boolean
        get() = remind != null || repeat != null || list != null || description.isNotBlank() || subtasks.isNotEmpty() || fields.isNotEmpty() || subtask.isNotBlank()

    /** The sentences are shown; until then the composer is a title and a row of icons (`isOpen`). */
    val open: Boolean get() = title.isNotEmpty() || filled || more || editing != null

    /** Is there nothing a person would miss? */
    val empty: Boolean get() = title.isBlank() && !filled

    /** As it is kept for another composer: with every box closed, unless something stands in it that is nowhere else to be seen. */
    val asKept: ComposerDraft get() = copy(editing = Editing.SUBTASKS.takeIf { subtask.isNotBlank() })

    fun toJson(): String = buildJsonObject {
        put("title", title)
        remind?.let { put("remind", IsoTime.format(it)) }
        repeat?.let { put("repeat", it) }
        list?.let { put("list", it) }
        put("description", description)
        put("subtasks", JsonArray(subtasks.map(::JsonPrimitive)))
        put("fields", JsonObject(fields))
        put("more", more)
        editing?.let { put("editing", it.name) }
        put("ignored", ignored)
        put("subtask", subtask)
    }.toString()

    companion object {
        fun fromJson(json: String?): ComposerDraft? = try {
            (json?.let { TickJson.parseToJsonElement(it) } as? JsonObject)?.let { o ->
                ComposerDraft(
                    title = o.text("title").orEmpty(),
                    remind = IsoTime.parse(o.text("remind")),
                    repeat = o.text("repeat"),
                    list = o.text("list"),
                    description = o.text("description").orEmpty(),
                    subtasks = (o["subtasks"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty(),
                    fields = o.child("fields").orEmpty(),
                    more = o.flag("more") ?: false,
                    editing = o.text("editing")?.let { name -> Editing.entries.firstOrNull { it.name == name } },
                    ignored = o.text("ignored").orEmpty(),
                    subtask = o.text("subtask").orEmpty(),
                )
            }
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * A suggestion for the reminder of a new task (`guess` in composer.js): a time found in the title, or on Today the
 * next whole hour.
 *
 * @property title the title without the words of the time.
 * @property match what Ignore remembers: the words that were found, or [ComposerRules.TODAY].
 * @property today the time Today gives ("for today"), not one from the text ("from your text").
 */
data class Guess(val at: Instant, val title: String, val match: String, val today: Boolean)

/** What Save makes: a task, and its subtasks under it. */
/**
 * @property later what lines of features kept for after the task is made (draft fields that start with `@`, see
 *   [AfterCreate]); not sent with the task.
 */
data class NewTask(
    val title: String,
    val remind: Instant?,
    val list: String,
    val more: JsonObject,
    val subtasks: List<String>,
    val later: Map<String, JsonElement> = emptyMap(),
)

/**
 * The rules of the composer that depend on the screen it was opened from: a port of `guess`, `defaultList` and
 * `submit` in public/composer.js.
 *
 * @param today opened on Today: a task without a time gets one for today, else it would leave that screen at once.
 * @param defaultList the list on the screen, else Inbox.
 */
class ComposerRules(val today: Boolean, val defaultList: String) {
    constructor(view: TaskView) : this(view == TaskView.Today, view.addList)

    /**
     * The suggestion for [text], or null: when a reminder was picked, when the text has no time (and this is not
     * Today), when the time is all there is in the text, or when this suggestion was dismissed. Dutch and English
     * both work, whatever the language of the app.
     */
    fun guess(draft: ComposerDraft, now: Instant, zone: ZoneId, prefs: DayPrefs, text: String = draft.title): Guess? {
        if (draft.remind != null) return null
        val found = QuickDate.find(text, now, zone, prefs.weekStart, prefs.defaultTime)
        val at = found?.instant(zone)
        if (found != null && at != null && found.match != draft.ignored && found.title.isNotEmpty()) return Guess(at, found.title, found.match, today = false)
        if (today && text.isNotBlank() && draft.ignored != TODAY) {
            return Guess(WallClock.pickedToInstant(Today.defaultTime(now, zone), zone), text.trim(), TODAY, today = true)
        }
        return null
    }

    /** The list a task of [draft] goes to. */
    fun listOf(draft: ComposerDraft): String = draft.list ?: defaultList

    /** [draft] with [name] picked as its list; the list of the screen is "none picked". */
    fun pickList(draft: ComposerDraft, name: String): ComposerDraft = draft.copy(list = name.takeIf { it != defaultList })

    /**
     * What Save makes of [draft] (`submit`), or null when there is no title: the title without the words of a
     * suggested time, that time (or the picked one), the list, and the notes, the rhythm and the fields of features.
     */
    fun newTask(draft: ComposerDraft, now: Instant, zone: ZoneId, prefs: DayPrefs): NewTask? {
        val typed = draft.title.trim()
        if (typed.isEmpty()) return null
        val guess = guess(draft, now, zone, prefs, typed)
        val more = buildJsonObject {
            for ((k, v) in draft.fields) if (v !is JsonNull && !k.startsWith(AfterCreates.PREFIX)) put(k, v)
            put("description", draft.description.trim())
            draft.repeat?.let { put("repeat", it) }
        }
        val later = draft.fields.filter { (k, v) -> k.startsWith(AfterCreates.PREFIX) && v !is JsonNull }
        return NewTask(guess?.title ?: typed, guess?.at ?: draft.remind, listOf(draft), more, draft.subtasks, later)
    }

    companion object {
        /** Not words from a text: what Ignore remembers for the time Today gives (`TODAY` in composer.js). */
        const val TODAY = "vandaag:auto"

        /** The longest title the server takes. */
        const val MAX_TITLE = 500

        /** The server takes no longer description. */
        const val MAX_NOTES = 10_000
    }
}

/**
 * The composer on the screen: the [draft], and the changes a tap or a key makes to it. Survives a rotation and the
 * system stopping the app ([rememberComposerState]).
 */
@Stable
class ComposerState(rules: ComposerRules, draft: ComposerDraft = ComposerDraft()) {
    var draft: ComposerDraft by mutableStateOf(draft)

    /** Of the screen the card is on now: it goes along to another list. */
    var rules: ComposerRules by mutableStateOf(rules)

    /** What was in it is saved or thrown away in another composer, while this one was not on the screen. */
    var emptied: Boolean = false
        internal set

    /** The reminder the composer was opened with (a day of the Calendar): with only that in it nothing was made yet, and nothing is kept. */
    internal var given: Instant? = null

    val untouched: Boolean get() = given != null && draft == ComposerDraft(remind = given)

    /** How a list the composer knows by its name is called now: it can get another name, or go, while a task for it is typed ([ListFollow]). */
    var nowCalled: (String) -> String by mutableStateOf({ it })

    /** The ids of the lists it knows by name: kept with the draft, so a list that got another name meanwhile is found again. */
    var listIds: Map<String, String> by mutableStateOf(emptyMap())

    /** The box that is open came with the draft and was not opened here: the cursor does not jump into it. */
    var quietBox: Boolean = false
        internal set

    /** The list of the screen the composer is on, or Inbox. */
    val defaultList: String get() = nowCalled(rules.defaultList)

    val list: String get() = nowCalled(rules.listOf(draft))

    fun type(title: String) {
        draft = draft.copy(title = TextCut.to(title.replace('\n', ' '), ComposerRules.MAX_TITLE))
    }

    fun remind(at: Instant?) {
        draft = draft.copy(remind = at)
    }

    fun repeat(rule: String?) {
        draft = draft.copy(repeat = rule)
    }

    fun pickList(name: String?) {
        draft = if (name == null) draft.copy(list = null) else draft.copy(list = name.takeIf { it != defaultList })
    }

    /** Ignore on a suggested time. */
    fun ignore(guess: Guess) {
        draft = draft.copy(ignored = guess.match)
    }

    fun showMore() {
        draft = draft.copy(more = true)
    }

    /** A tap on the line of the notes or the subtasks: its box opens, or closes when it was open (`toggle`). */
    fun toggle(which: Editing) {
        quietBox = false
        draft = draft.copy(more = true, editing = which.takeIf { draft.editing != it })
    }

    /** The last text for the notes was longer than the server takes: only the first part is in [draft]. */
    var notesCut by mutableStateOf(false)
        private set

    /** Text from a paste can be a whole document: only what the server takes is kept, and [notesCut] says so. */
    fun describe(text: String) {
        val fits = TextCut.to(text, ComposerRules.MAX_NOTES)
        notesCut = fits.length < text.length
        draft = draft.copy(description = fits)
    }

    fun clearNotes() {
        notesCut = false
        draft = draft.copy(description = "", editing = draft.editing.takeIf { it != Editing.NOTES })
    }

    /** The field for a subtask, before Enter. */
    fun typeSubtask(text: String) {
        draft = draft.copy(subtask = TextCut.to(text.replace('\n', ' '), ComposerRules.MAX_TITLE))
    }

    /** Enter in the field for a subtask: it is one of them now, and the field is empty for the next. */
    fun addSubtask(title: String = draft.subtask): Boolean {
        val name = TextCut.to(title.trim(), ComposerRules.MAX_TITLE)
        if (name.isEmpty()) return false
        draft = draft.copy(subtasks = draft.subtasks + name, subtask = "")
        return true
    }

    fun removeSubtask(index: Int) {
        draft = draft.copy(subtasks = draft.subtasks.filterIndexed { i, _ -> i != index })
    }

    fun clearSubtasks() {
        draft = draft.copy(subtasks = emptyList(), subtask = "", editing = draft.editing.takeIf { it != Editing.SUBTASKS })
    }

    /** A line of a feature sets (or with null takes away) a field of the new task. */
    fun put(field: String, value: JsonElement?) {
        draft = draft.copy(fields = if (value == null || value is JsonNull) draft.fields - field else draft.fields + (field to value))
    }

    /**
     * Save: the task to make, or null when there is no title. The composer is empty after it, and stays open for the
     * next task (`submit` and `reset`).
     */
    fun save(now: Instant, zone: ZoneId, prefs: DayPrefs): NewTask? = rules.newTask(draft, now, zone, prefs)?.copy(list = list)?.also { reset() }

    /** The cross: everything gone. */
    fun reset() {
        draft = ComposerDraft()
    }

    companion object {
        fun saver(rules: ComposerRules): Saver<ComposerState, String> = Saver(
            save = { it.draft.toJson() },
            restore = { ComposerState(rules, ComposerDraft.fromJson(it) ?: ComposerDraft()) },
        )
    }
}

/**
 * The task that is being made, for the whole app: one draft, whichever screen it is typed on, as the web app has one
 * card. What is in a composer is kept here while it is typed, so it is there again wherever the next composer opens
 * (the card in the list, the sheet over driving mode or a day of the Calendar), and the shell knows by it that the card
 * stays open ([rememberDraftWaits]). Only Save, the cross and taking everything out of it make it empty.
 *
 * It is kept with the login it was typed under. A composer that closes because somebody logged out keeps nothing, and
 * nobody else ever gets it; after the server ended a login the same person finds it again.
 *
 * This is only the memory of the process. [DraftKeeper] writes what is here to the phone's own store, so that an update
 * of the app, a forced stop or a restart of the phone does not lose it.
 */
object ComposerDrafts {
    /**
     * [by]: the composer that wrote it; the others take over what it wrote. Without a [draft] there is nothing. [on]: the
     * list of the screen it was typed on, for a draft without a picked list; [ids]: [ComposerState.listIds].
     */
    private class Kept(val mark: SessionMark? = null, val draft: ComposerDraft? = null, val by: Any? = null, val on: String? = null, val ids: Map<String, String> = emptyMap())

    /** The same as [kept], for a thread that is not the one of the screens: what was set here is seen there at once. */
    @Volatile private var held = Kept()

    /** In Compose state: what changes here and the screens of the shell change in the same frame. */
    private var kept by mutableStateOf(held)

    private val count = MutableStateFlow(0)

    /** Counts every change of what is kept: [DraftKeeper] writes after it. */
    internal val changes: StateFlow<Int> = count

    private fun set(next: Kept) {
        held = next
        kept = next
        count.update { it + 1 }
    }

    /** What there is to store for the login [mark]; null when there is nothing. Any thread. */
    internal fun toStore(mark: SessionMark): StoredDraft? = held.let { now ->
        now.draft?.takeIf { now.mark != null && mark.continues(now.mark) }?.let { StoredDraft(mark.owner, it, now.on, now.ids) }
    }

    /** Nothing is being made: what is stored of it can go at once. */
    internal val nothing: Boolean get() = held.draft == null

    /** [stored] was found on the phone, for the login [mark]. What was typed since, in this run of the app, goes before it. */
    @Synchronized
    internal fun found(mark: SessionMark, stored: StoredDraft) {
        if (toStore(mark) == null && !stored.draft.empty) set(Kept(mark, stored.draft.asKept, null, stored.on, stored.ids))
    }

    /**
     * The screens start anew and show no list the draft was typed on: its list is picked from now on, or the task would
     * go to whatever list the app opens with.
     */
    @Synchronized
    internal fun pin(mark: SessionMark?) {
        val draft = of(mark) ?: return
        val on = held.on
        if (draft.list == null && on != null && on != Task.INBOX) set(Kept(held.mark, draft.copy(list = on), null, on, held.ids))
    }

    /** The draft there is for whoever is logged in now ([mark]); nobody gets somebody else's. */
    fun of(mark: SessionMark?): ComposerDraft? = kept.takeIf { it.mark != null && mark != null && mark.continues(it.mark) }?.draft

    /** [mark]: the login the composer was opened under, not who is there now. [by]: the composer it is typed in. */
    @Synchronized
    fun keep(mark: SessionMark?, draft: ComposerDraft, by: Any? = null, on: String? = null, ids: Map<String, String> = emptyMap()) {
        if (mark == null || !mark.keeps) return
        val next = draft.takeUnless { it.empty }?.asKept
        val now = held
        if (now.draft == next && (next == null || (now.mark == mark && now.on == on && now.ids == ids))) return
        set(Kept(mark, next, by, on, ids))
    }

    /** What is in [state] now, of the login [mark]. */
    fun keep(mark: SessionMark?, state: ComposerState) = keep(mark, state.draft, by = state, on = state.rules.defaultList, ids = state.listIds)

    /** Is a draft kept, for whoever is logged in now or may come back? */
    val waits: Boolean get() = held.let { it.draft != null && it.mark?.keeps == true }

    @Synchronized
    fun clear() = set(Kept())

    /** Gives [state] what there is, when it opens or comes back: another composer may have gone on with it. */
    internal fun open(state: ComposerState, mark: SessionMark?) {
        if (mark == null || !mark.keeps) return
        val had = !state.draft.empty
        take(state, mark)
        state.emptied = had && state.draft.empty
    }

    private fun take(state: ComposerState, mark: SessionMark) {
        val now = of(mark)
        if (now != null) state.listIds = kept.ids
        // The box that is open is of the composer itself, and so is "more" without anything filled in.
        if (now == null) {
            if (!state.draft.empty && !state.untouched) state.reset()
        } else if (now != state.draft.asKept) {
            state.draft = now
            state.quietBox = now.editing != null
        }
    }

    /** As long as [state] is on the screen: what another composer over it writes is in it too. */
    internal suspend fun follow(state: ComposerState, mark: SessionMark?) = snapshotFlow { kept }.collect {
        if (mark != null && mark.keeps && it.by !== state) take(state, mark)
    }
}

/**
 * Is a task being made, for the login [mark]? For the shell, which keeps the card open for it. It also takes the draft
 * through the system stopping the app, whatever screen is on top of the card by then; and when the screens start anew
 * with a draft from before, the draft keeps the list it was typed on ([ComposerDrafts.pin]).
 */
@Composable
fun rememberDraftWaits(mark: SessionMark?): Boolean {
    rememberSaveable(
        saver = Saver<Any, String>(
            save = { mark?.let(ComposerDrafts::toStore)?.toJson() },
            restore = { saved ->
                if (!ComposerDrafts.waits) StoredDraft.fromJson(saved)?.let { ComposerDrafts.keep(mark, it.draft, on = it.on, ids = it.ids) }
                Any()
            },
        ),
    ) {
        ComposerDrafts.pin(mark)
        Any()
    }
    val waits by remember(mark) { derivedStateOf { ComposerDrafts.of(mark) != null } }
    return waits
}

/**
 * The [ComposerState] of the composer on [view] under the login [mark], with the draft there is ([ComposerDrafts]). It
 * stays the same when the card goes along to another list; what a new task gets of its screen then follows [view].
 *
 * @param given the reminder that was filled in by the screen and not by hand.
 */
@Composable
fun rememberComposerState(view: TaskView, mark: SessionMark?, given: Instant? = null): ComposerState {
    val rules = remember(view.arg) { ComposerRules(view) }
    val state = rememberSaveable(saver = ComposerState.saver(rules)) { ComposerState(rules) }
    state.given = given
    remember(state) { ComposerDrafts.open(state, mark) }
    if (state.rules !== rules) state.rules = rules
    val draft = if (state.untouched) ComposerDraft() else state.draft
    val on = state.rules.defaultList
    val ids = state.listIds
    SideEffect { ComposerDrafts.keep(mark, draft, by = state, on = on, ids = ids) }
    LaunchedEffect(state, mark) { ComposerDrafts.follow(state, mark) }
    return state
}
