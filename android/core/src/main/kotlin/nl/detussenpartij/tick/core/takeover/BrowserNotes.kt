package nl.detussenpartij.tick.core.takeover

import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nl.detussenpartij.tick.core.account.AccountStore
import nl.detussenpartij.tick.core.account.Owner
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.account.TickAddress
import nl.detussenpartij.tick.core.notify.ReminderLedger
import nl.detussenpartij.tick.core.notify.Reminders
import nl.detussenpartij.tick.logic.ReminderTask

/**
 * The browser still gets the notifications of the web app after the switch-over: its subscription is its own, and the
 * server does not know that it belonged to the app on this phone. It hands them to the app, as it did before
 * (`TickDelegationService`), and here is decided which of them are shown, and which the app says itself.
 *
 * What the browser hands over does not say whose it is. So only while the login lasts that the app before this one had
 * ([owner]), and only from the Tick of that login: after a logout, or for somebody else, nothing is shown ([handOver]).
 * Of those:
 *
 * - A reminder at a time ([time]): this app rings those itself, also without a connection. Not the ones from before the
 *   takeover: those were the server's.
 * - Anything else (somebody shares a task, an overdue task, a trigger): only when this phone has an address of its own
 *   for pushes ([pushes]), as the server then sends it there too.
 *
 * A trigger of a task that waits for everything is one notification with the time of that task, also by this way
 * ([byTrigger]).
 */
class BrowserNotes internal constructor(
    private val ledger: ReminderLedger,
    private val task: suspend (id: String) -> ReminderTask?,
    private val sync: suspend () -> Boolean,
    /** Rings what is due now. Without "Alarms & reminders" the phone may be minutes late with it; this call is in time. */
    private val ring: suspend () -> Unit,
    private val pushes: suspend () -> Boolean,
    private val since: () -> Long,
    /** Who is logged in now, or null. */
    private val session: suspend () -> SessionMark?,
    /** Whose the browser's subscription is ([AccountStore.browserOwner]), or null: nobody's any more. */
    private val owner: () -> String?,
    /** [Reminders.byTrigger]: tells of a trigger, so that the time of its task does not ring as well when that was shown. */
    private val byTrigger: suspend (taskId: String?, show: suspend () -> Boolean) -> Boolean,
    /** Until the push of the same trigger is there ([ours] by [pushes]): it holds the time of the task itself from then on. */
    private val underWay: suspend () -> Unit = { delay(UNDER_WAY_MS) },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /**
     * Shows the browser's notification [tag] with [show], when it is for who is logged in and the app does not say it
     * itself. That takes a moment (it asks the server), so it is looked at again at the end, in one step with [show]: a
     * login that ends in between waits for it, and then takes it away with the rest. [show] says whether it is shown.
     */
    suspend fun handOver(tag: String?, show: () -> Boolean) {
        val mark = session() ?: return
        if (!fits(tag, mark)) return
        withContext(mark) {
            val trigger = triggerOf(tag)
            byTrigger(trigger) {
                var shown = false
                if (!ours(tag)) mark.ifLive { shown = fits(tag, mark) && show() }
                // The push says it. Until it is there the time does not ring; if it never comes, it rings after this.
                else if (trigger != null) underWay()
                shown
            }
        }
    }

    /** Is [tag] a name the browser gives, of the Tick of this login, and is this the login the browser's notifications are of? */
    private fun fits(tag: String?, mark: SessionMark): Boolean {
        val account = mark.account ?: return false
        val site = tag?.let(SITE::find)?.groupValues?.get(1)?.let(TickAddress::normalize) ?: return false
        return site == TickAddress.normalize(account.base) && owner() == Owner.of(account)
    }

    /** Does the app say itself what the browser's notification [tag] says? Fetches first: the task may just have been moved elsewhere. */
    private suspend fun ours(tag: String?): Boolean {
        withTimeoutOrNull(SYNC_MS) { sync() }
        ring()
        val id = taskOf(tag)
        if (id != null && ledger.enabled) {
            val now = clock()
            val shown = ledger.all().filterKeys { it.substringBeforeLast('|') == id }.values
            val planned = task(id)?.takeIf { !it.done && !it.deleted }?.remindAt?.toEpochMilli()
            val time = (shown + listOfNotNull(planned)).filter { it in now - LATE_MS..now + EARLY_MS }.maxOrNull()
            if (time != null) return time > since()
        }
        return pushes()
    }

    companion object {
        /** The server gives up on a reminder after an hour (`DEFAULT_TTL` in src/push.ts); a little more for a clock that is off. */
        const val LATE_MS = 65 * 60_000L
        const val EARLY_MS = 2 * 60_000L
        private const val SYNC_MS = 8_000L

        /** The server sends to the browser and to the phone at the same moment, by the same way (Google's). */
        const val UNDER_WAY_MS = 8_000L

        /**
         * The task of a reminder, out of the name the browser gives a notification: `p#https://tick.example.com/#1<tag>`,
         * where the tag of a reminder is the id of its task (`public/sw.js`). Null for every other tag, such as
         * `overdue-<id>`.
         */
        fun taskOf(tag: String?): String? = tag?.let(REMINDER::find)?.groupValues?.get(1)

        /** The task of a trigger, out of that name. */
        private fun triggerOf(tag: String?): String? = tag?.let(TRIGGER::find)?.groupValues?.get(1)?.let(Reminders::triggerTask)

        /** The site in that name. Without one, or with anything else in front of the `#`, it is not known whose it is. */
        private val SITE = Regex("""^p#(https?://[^/?#]+)/?#""")

        private val TRIGGER = Regex("""#[01](hatrigger-[^#]+)$""")

        private val REMINDER = Regex("""(?:^|#)[01]?([0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12})$""")
    }
}
