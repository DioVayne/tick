package nl.detussenpartij.tick

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import nl.detussenpartij.tick.core.sync.SyncHooks

/**
 * The window of the app before this one, when it was open during the update (docs/switch-over.md). That app was a page
 * in the browser, in a window that belongs to the app, and Android leaves it open: the icon then keeps bringing back
 * that page, and this app never shows.
 *
 * So it is closed, at the takeover and at every round in the background, but not while somebody looks at it. Only a
 * window with the browser at the bottom: one of this app has this app there, whatever it opened on top.
 */
internal object OldWindow {
    fun watch() {
        SyncHooks.takenOver += { context -> close(context) }
        SyncHooks.afterPeriodic += { context -> close(context) }
    }

    fun close(context: Context, inView: (ActivityManager.RecentTaskInfo) -> Boolean = { inView(context, it) }) {
        for (task in context.getSystemService(ActivityManager::class.java)?.appTasks.orEmpty()) try {
            val info = task.taskInfo
            val below = info.baseActivity ?: continue
            if (below.packageName != context.packageName && !inView(info)) task.finishAndRemoveTask()
        } catch (_: RuntimeException) {
            // It went by itself meanwhile.
        }
    }

    private fun inView(context: Context, info: ActivityManager.RecentTaskInfo): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2) info.isVisible
        else context.getSystemService(PowerManager::class.java)?.isInteractive != false
}
