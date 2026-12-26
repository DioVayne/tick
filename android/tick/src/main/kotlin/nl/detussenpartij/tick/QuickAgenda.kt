package nl.detussenpartij.tick

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.agenda.AgendaPicker
import nl.detussenpartij.tick.core.agenda.LocalAgendaTexts
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.LookStore
import nl.detussenpartij.tick.core.design.MemoryLookStore
import nl.detussenpartij.tick.core.design.TickPalettes
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.pickers.LocalPickerTexts
import nl.detussenpartij.tick.ui.EditTexts
import nl.detussenpartij.tick.ui.TickApp
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.function.Consumer

/**
 * "Remind me…" in Quick add: the week grid of the app ([AgendaPicker]), over the window of the old app. That window is
 * plain Android, so the grid stands in a dialog of its own; it is the same grid, with the same data, as in the app. The
 * dialog covers the whole screen and draws behind the bars of the phone itself (QuickAgendaTheme).
 *
 * Quick add reads and writes its reminder on the phone's own clock, so the grid is drawn in that zone here too.
 */
internal class QuickAgenda private constructor(activity: Activity, private val look: LookStore) : ComponentDialog(activity, R.style.QuickAgendaTheme) {
    private fun open(mark: SessionMark, current: LocalDateTime?, kept: Bundle?, onPick: Consumer<LocalDateTime?>) {
        val zone = ZoneId.systemDefault()
        val app = context
        val repo = LegacyTasks.of(app).repository()
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
            WindowCompat.setDecorFitsSystemWindows(this, false)
        }
        val content = ComposeView(app).apply {
            // What the grid remembers is kept under this id (see onSaveInstanceState).
            id = R.id.quick_agenda
            setContent {
                val chosen by look.look.collectAsState()
                TickTheme(mode = chosen.mode, palette = TickPalettes.byId(chosen.palette), textSize = chosen.textSize, density = chosen.density) {
                    val dark = TickTheme.colors.isDark
                    SideEffect {
                        window?.let { w ->
                            WindowCompat.getInsetsController(w, w.decorView).run {
                                isAppearanceLightStatusBars = !dark
                                isAppearanceLightNavigationBars = !dark
                            }
                        }
                    }
                    // Somebody else logged in meanwhile: these tasks and appointments are not for who opened the window.
                    val account by repo.account.collectAsStateWithLifecycle()
                    val mine = remember(account) { mark == SessionMark.NOBODY || LegacyTasks.again(app, mark).live }
                    if (!mine) {
                        LaunchedEffect(Unit) { dismiss() }
                        return@TickTheme
                    }
                    CompositionLocalProvider(LocalRepository provides repo, LocalPickerTexts provides EditTexts.pickers, LocalAgendaTexts provides EditTexts.agenda) {
                        AgendaPicker(
                            title = stringResource(R.string.when_title),
                            current = current?.atZone(zone)?.toInstant(),
                            onPick = { at: Instant? ->
                                dismiss()
                                onPick.accept(at?.let { LocalDateTime.ofInstant(it, zone) })
                            },
                            onDismiss = { dismiss() },
                            zone = zone,
                        )
                    }
                }
            }
        }
        setContentView(content)
        if (kept != null) onRestoreInstanceState(kept)
        show()
    }

    companion object {
        /**
         * Opens the grid.
         *
         * @param mark the login the window of Quick add is of.
         * @param kept what [onSaveInstanceState] gave when Android took the window away, or null.
         * @param onPick what was picked, or null for Clear. The grid is closed by then.
         */
        @JvmStatic
        fun show(activity: Activity, mark: SessionMark, current: LocalDateTime?, kept: Bundle?, onPick: Consumer<LocalDateTime?>): QuickAgenda =
            QuickAgenda(activity, (activity.applicationContext as? TickApp)?.look ?: MemoryLookStore()).also { it.open(mark, current, kept, onPick) }
    }
}
