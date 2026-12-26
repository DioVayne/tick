package nl.detussenpartij.tick.feature.attachments

import android.content.Context
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import nl.detussenpartij.tick.LegacyTasks
import nl.detussenpartij.tick.QuickAddActivity
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.taskedit.AfterCreates

/**
 * Photos and files in the window of Quick add ([QuickAddActivity.Files]): the same list, choosers and limits as in the
 * composer ([rememberPicking], [PickedFiles]), drawn in a corner of that window, which is made of the old app's views.
 * The window keeps the picks in its draft and in what it saves when it is made again.
 */
internal object QuickAttach : QuickAddActivity.Files {
    // An upload goes on after the window closed, as the ones of the composer do.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun open(popup: QuickAddActivity, slot: ViewGroup, before: String?, changed: Runnable): QuickAddActivity.Picked {
        val held = Held(Pick.list(parse(before)), changed)
        val repo = LegacyTasks.of(popup).repo
        slot.addView(
            ComposeView(popup).apply {
                setContent {
                    // The colours of the window: those of the phone, light or dark.
                    TickTheme {
                        CompositionLocalProvider(LocalRepository provides repo) {
                            val picking = rememberPicking(held.picks, put = held::put, over = { OverWindow(it) })
                            SideEffect { held.picking = picking }
                            if (held.picks.isNotEmpty()) PickedFiles(picking)
                        }
                    }
                }
            },
        )
        return held
    }

    private class Held(before: List<Pick>, private val changed: Runnable) : QuickAddActivity.Picked {
        var picks by mutableStateOf(before)
        var picking: Picking? = null

        fun put(next: List<Pick>) {
            picks = next
            changed.run()
        }

        override fun get(): String? = Pick.json(picks)?.toString()
        override fun set(json: String?) = put(Pick.list(parse(json)))
        override fun count(): Int = picks.size
        override fun choose() {
            picking?.choose()
        }
    }

    /**
     * The task [taskId] was made in the window: what was picked goes to it, exactly as after the composer
     * ([AttachmentsFeature]). For the login [who] of that window: nothing more happens once that has ended.
     */
    override fun send(context: Context, who: SessionMark, taskId: String, picked: String) {
        val value = parse(picked) ?: return
        val app = context.applicationContext
        scope.launch(who) {
            AfterCreates.run(app, LegacyTasks.of(app).repo, taskId, mapOf(Pick.FIELD to value), listOf(AttachmentsFeature)) {
                Toast.makeText(app, R.string.add_later_offline, Toast.LENGTH_LONG).show()
            }
        }
    }

    /** The draft was thrown away, and with it the photos that were taken for it. */
    override fun drop(context: Context, picked: String) {
        val hub = AttachHub.of(context, LegacyTasks.of(context).repo)
        scope.launch {
            for (pick in Pick.list(parse(picked))) {
                hub.kept.forget(pick)
                hub.uris.giveBack(pick)
            }
        }
    }

    private fun parse(json: String?): JsonElement? = try {
        json?.let(Json::parseToJsonElement)
    } catch (_: IllegalArgumentException) {
        null
    }

    /** A chooser over the window. It brings its own veil. */
    @Composable
    private fun OverWindow(content: @Composable () -> Unit) {
        Dialog(onDismissRequest = {}, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window
            SideEffect { window?.setDimAmount(0f) }
            content()
        }
    }
}
