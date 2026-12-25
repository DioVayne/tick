package nl.detussenpartij.tick.feature.celebrate

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.BlockButton
import nl.detussenpartij.tick.BlockText
import nl.detussenpartij.tick.GateNote
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.afterSave
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.Segments
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.settings.AccountSettings
import nl.detussenpartij.tick.core.settings.Celebration
import nl.detussenpartij.tick.core.settings.SettingsAccess
import nl.detussenpartij.tick.core.settings.SettingsGate
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.core.web.rememberRelogin
import nl.detussenpartij.tick.gateNote

/*
 * "When you tick off" in Settings → Display (`celebrationRow` in public/settingsview.js): the choice between
 * confetti, critters, the pixel party and nothing, saved on the account, with "Try it".
 */

/**
 * What the block shows.
 *
 * @property kind the choice.
 * @property gate may it be changed now, and if not, why.
 * @property saving a change is on its way.
 */
internal data class CelebrateView(val kind: Celebration, val gate: SettingsGate, val saving: Boolean = false)

/** The block wired to the account's settings: a choice is saved at once and shown, as the web app does. */
@Composable
internal fun CelebrateSettings() {
    val context = LocalContext.current
    val settings = LocalRepository.current.settings
    val scope = LocalEditScope.current
    val stored by settings.prefs.collectAsStateWithLifecycle(null)
    val gate by settings.gate.collectAsStateWithLifecycle(null)
    val access by settings.access.collectAsStateWithLifecycle(null)
    val config by LocalRepository.current.serverConfig.collectAsStateWithLifecycle(ServerConfig.NONE)
    var pending by remember { mutableStateOf<Celebration?>(null) }
    LaunchedEffect(access, config) { if (access == SettingsAccess.OK && config.flag(AccountSettings.SERVER_FLAG)) settings.load() }
    val prefs = stored ?: return
    val now = gate ?: return
    val shown = pending ?: prefs.celebration
    CelebrateContent(
        view = CelebrateView(shown, now, saving = pending != null),
        onChoose = { kind ->
            if (pending == null) {
                pending = kind
                scope.launch {
                    val res = settings.setCelebration(kind)
                    pending = null
                    Toast.makeText(context.applicationContext, context.afterSave(res), Toast.LENGTH_LONG).show()
                    if (res is Online.Ok) Party.tries.tryEmit(kind)
                }
            }
        },
        onTry = { Party.tries.tryEmit(shown) },
        onLogin = rememberRelogin(),
    )
}

/** The block without its wiring: drawn from [view] alone, so a test or a screenshot can show every state. */
@Composable
internal fun CelebrateContent(view: CelebrateView, onChoose: (Celebration) -> Unit, onTry: () -> Unit, onLogin: () -> Unit) {
    val setting = stringResource(R.string.set_celebrate)
    val options = listOf(
        Celebration.CONFETTI to stringResource(R.string.set_celebrate_confetti),
        Celebration.ANIMALS to stringResource(R.string.set_celebrate_animals),
        Celebration.PIXEL to stringResource(R.string.set_celebrate_pixel),
        Celebration.OFF to stringResource(R.string.set_celebrate_off),
    )
    val says = options.associate { (_, name) -> name to stringResource(R.string.nat_choice, setting, name) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.gap)) {
        GateNote(view.gate, onLogin, offline = false)
        // A Tick that keeps its settings for the browser: the line above says so, and there is nothing to choose.
        if (view.gate != SettingsGate.WEB_ONLY) {
            Segments(
                options = options,
                selected = view.kind,
                describe = { says[it] ?: it },
                enabled = view.gate == SettingsGate.OPEN && !view.saving,
            ) { kind -> if (kind != view.kind) onChoose(kind) }
            BlockButton(stringResource(R.string.set_celebrate_try), onTry)
            gateNote(view.gate, stringResource(R.string.set_celebrate_note))?.let { BlockText(it, quiet = true, live = view.gate == SettingsGate.OFFLINE) }
        }
    }
}
