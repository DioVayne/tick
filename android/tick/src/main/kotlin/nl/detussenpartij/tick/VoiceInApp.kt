package nl.detussenpartij.tick

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickPalettes
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import java.util.WeakHashMap

/**
 * Speaking tasks in the app itself, from the bar "New task" and the card for a new task. Recording, sending, the list to
 * check and what was kept of an earlier time are those of Quick add (VoiceAdd, behind the hook [QuickAddActivity.voice]):
 * there is one recorder. This file only gives it the window of the app. In the Google Play build there is no hook, so
 * nothing here does anything.
 */
internal object VoiceInApp {
    // What a window wants to know before it starts: the list for tasks that name none.
    private val windows = WeakHashMap<Activity, (String) -> Unit>()

    /** A tap on a microphone in [window]: what is said goes to [list] unless it names another one. */
    fun speak(window: Activity, list: String) {
        val tell = windows[window] ?: return
        tell(list)
        QuickAddActivity.voice?.start(window)
    }

    /**
     * The window of the app for as long as speaking tasks is on: its dialogs, the question for the microphone, and what
     * was still there from an earlier time when the app comes to the front (a recording that a phone call or a turn of
     * the phone broke off, a list that was not added yet).
     */
    @Composable
    fun Window() {
        val activity = LocalActivity.current ?: return
        val voice = QuickAddActivity.voice ?: return
        val repo = LocalRepository.current
        val work = LocalEditScope.current
        val dark = TickTheme.colors.isDark
        val palette = TickPalettes.of(TickTheme.colors)
        val rem = TickTheme.type.rem.value
        // Kept while the question for the microphone is open: the phone may be turned meanwhile.
        var list by rememberSaveable { mutableStateOf(Task.INBOX) }
        val host = remember(activity, repo) {
            object : QuickAddActivity.VoiceHost {
                // Not called as the value outside, which would be the one of the moment this was made.
                var night = false
                var palette = TickPalettes.Standard
                var rem = 16f
                var ask: () -> Unit = {}

                override fun status(text: String, error: Boolean) = Tell.show(activity, text)
                override fun fallbackList(): String = list
                override fun added(text: String) = Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()
                override fun askMicrophone(): Boolean = true.also { ask() }
                override fun look() = VoiceLook(dialogs(activity, night), palette, rem)

                // The server has just said no: its settings are fetched again, and the microphone goes with them.
                override fun off() {
                    work.launch { repo.refresh() }
                }
            }
        }
        // Before the launcher below: the answer to a question of before the phone was turned comes as soon as that is there.
        DisposableEffect(voice, activity, host) {
            voice.attach(activity, null, host)
            windows[activity] = { list = it }
            onDispose {
                windows.remove(activity)
                voice.release(activity)
            }
        }
        val microphone = PhoneChecks.microphonePermission
        val question = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { given ->
            voice.onMicrophone(activity, given[microphone] == true)
        }
        SideEffect {
            host.night = dark
            host.palette = palette
            host.rem = rem
            host.ask = { if (microphone != null) question.launch(arrayOf(microphone)) }
        }
        LifecycleResumeEffect(voice, activity, host) {
            voice.resume(activity)
            onPauseOrDispose { voice.pause(activity) }
        }
    }

    /** [activity] light or dark as the app is now, and in the language of the app. */
    private fun dialogs(activity: Activity, dark: Boolean): Context = ContextThemeWrapper(activity, R.style.VoiceDialogTheme).apply {
        applyOverrideConfiguration(
            Configuration().apply {
                uiMode = if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                setLocales(activity.resources.configuration.locales)
            },
        )
    }
}
