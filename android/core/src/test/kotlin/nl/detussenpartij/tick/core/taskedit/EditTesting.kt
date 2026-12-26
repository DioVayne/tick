package nl.detussenpartij.tick.core.taskedit

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Wednesday 9 January 2030, 11:15 in Amsterdam: the "now" of these tests. */
internal val NOW: Instant = Instant.parse("2030-01-09T10:15:00Z")

internal val AMSTERDAM: ZoneId = ZoneId.of("Europe/Amsterdam")

/**
 * The words of the timeline for a test: the English texts of public/i18n.js with the variables numbered as
 * `tools/i18n-android.mjs` numbers them. That the app's real texts give the same sentences in both languages is
 * checked in `:tick` (TaskEditTest).
 */
internal object TestWords {
    private val strings = mutableListOf<String>()

    private fun id(text: String): Int = strings.size.also { strings += text }

    val texts = TaskEditTexts(
        remind = id("Remind me…"),
        remindSet = id("Remind me"),
        remindTitle = id("Remind me"),
        fromText = id("from your text"),
        forToday = id("for today"),
        ignore = id("Ignore"),
        clear = id("Clear"),
        removeReminder = id("Remove reminder"),
        snoozeHour = id("Remind me in 1 hour"),
        addCalendar = id("Add to calendar"),
        repeat = id("Repeat"),
        inList = id("In"),
        list = id("List"),
        pickList = id("Choose a list"),
        followsParent = id("Follows the parent task"),
        description = id("Description"),
        subtasks = id("Subtasks"),
        subtasksOne = id("1 subtask"),
        subtasksMany = id("%1\$s subtasks"),
    )

    val words = TimelineText(texts) { id, args -> String.format(strings[id], *args) }

    private val full = DateTimeFormatter.ofPattern("EEE, d MMM, HH:mm", Locale.ENGLISH).withZone(AMSTERDAM)

    /** Moments as the app writes them; a rhythm as its rule in brackets, and a rule with `X-` is one Tick does not know. */
    val formats = TimelineFormats(time = { full.format(it) }, rhythm = { rule, _ -> if (rule.startsWith("X-")) null else "[$rule]" })
}
