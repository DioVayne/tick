package nl.detussenpartij.tick.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.notify.Notices
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.sync.SyncResult

/**
 * Where a link of the web app lands ([TickLinks]): never seen itself, it does what the link asks and closes.
 *
 * - `settings`: brings the app to the front on the screen the link names.
 * - `sync`: refreshes now ([refresh]) while the browser stays where it is. The web app opens this link after a place
 *   was set or removed, so the phone watches the new place within a moment instead of at the next round.
 *
 * The pairing link is not answered here: `PairActivity` has no filter while this app lives next to the current one,
 * and a link must not reach it through this door.
 */
class LinkActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // A pinned shortcut "Phone settings" of the app before this one: that name, and no link (src/switch).
        val asked = if (BuildConfig.SWITCHED && intent?.data == null && componentName.className == OLD_PHONE_SETTINGS) "${BuildConfig.LINK_SCHEME}://settings" else intent?.dataString
        when (val link = TickLinks.read(asked, BuildConfig.LINK_SCHEME)) {
            is TickLink.Open -> startActivity(
                Intent(this, NextActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    .putExtra(Notices.EXTRA_SCREEN, link.screen)
                    .putExtra(OpenRequests.EXTRA_ARG, link.arg),
            )
            is TickLink.Sync -> refresh(applicationContext, link)
            TickLink.Pair, null -> Unit
        }
        finish()
    }

    companion object {
        /** The screen "Tick on this phone" of the app before this one. */
        private const val OLD_PHONE_SETTINGS = "nl.detussenpartij.tick.MainActivity"

        /** How long after the first round the second one comes. */
        private const val AGAIN_MS = 10_000L

        /**
         * One round of the sync now. When the link names the task the web app just changed, the server may not have
         * had that change yet: one more round ten seconds later. (The current app looks whether the task it has is
         * still the version of [TickLink.Sync.since] and asks again only then; this app does not keep when a task
         * was changed, so it asks once more either way. A round that finds nothing new is one small request.)
         */
        fun refresh(context: Context, link: TickLink.Sync) {
            val core = TickCore.get(context)
            core.scope.launch {
                val result = core.engine.sync(Parts.TASKS)
                if (link.task == null || result is SyncResult.NoAccount) return@launch
                delay(AGAIN_MS)
                core.engine.sync(Parts.TASKS)
            }
        }
    }
}
