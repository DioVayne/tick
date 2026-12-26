package nl.detussenpartij.tick.core.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.account.SessionValue
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.news.News
import nl.detussenpartij.tick.core.news.NewsSeenSync

/**
 * "What's new" seen, kept in step with the account as the web app does (public/whatsnew.js): the account's day comes
 * with `/config.js` ([AccountSettings.newsSeen]), and what was read on this phone goes to the account with
 * `PATCH /api/settings {newsSeen}`. Then the dot is gone on every device once the news was read on one.
 *
 * Telling the account is best effort, as in the web app (the phone itself remembers): only on a Tick that takes
 * settings from the app and with a login that may ([SettingsAccess.OK]); without a connection the day waits in
 * memory and goes with the next round of the sync ([retry]).
 */
class AccountNews(private val settings: AccountSettings, private val sessions: Sessions, private val scope: CoroutineScope) : NewsSeenSync {
    override val seen: Flow<String?> = settings.newsSeen

    /** The newest day this phone saw that the account may not know yet; it is told to the account that saw it only. */
    private val waiting = SessionValue<String?>(sessions, null)

    override fun mark(date: String) {
        val mark = sessions.peek() ?: return
        waiting.update(mark) { News.newest(it, date) }
        scope.launch { withContext(mark) { send(mark) } }
    }

    /** After a round with the server: what could not be told before is told now. Costs nothing when nothing waits. */
    suspend fun retry() = sessions.work { send(it) }

    private suspend fun send(mark: SessionMark) {
        val day = waiting.value ?: return
        // Not on a Tick or with a login that would refuse it: the phone's own memory is what counts there.
        if (settings.access.first() != SettingsAccess.OK) return
        val res = settings.setNewsSeen(day)
        // Refused: asking again would give the same answer. Only "no connection" is worth another try.
        if (res != Online.Offline) waiting.update(mark) { if (it == day) null else it }
    }
}
