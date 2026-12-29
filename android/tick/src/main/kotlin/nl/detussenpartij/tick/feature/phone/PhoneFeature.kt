package nl.detussenpartij.tick.feature.phone

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.PhoneChecks
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.settingsPage
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsLine
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection

/**
 * This phone: the screen with what the phone must allow for the features that are on (each with a button to the
 * phone's question or settings screen), the group on top of Settings while something of that is missing ([RightsGroup]), and the
 * page about refreshing. The other things of the old app's screen "Tick on this phone" stand in Settings where they
 * belong: the account and logging out, the version, the battery, the log of place alerts.
 *
 * The screen is reached from Settings (This phone, Permissions), from the app shortcut "Phone settings"
 * (`phone_settings`) and from `tick://settings`. It also tells the server how the phone stands when that changed
 * (`DeviceStatus`, as the old screen did).
 *
 * No switch: it is the way to see what a feature still needs.
 */
object PhoneFeature : Feature {
    override val id = "phone"
    override val name: (@Composable () -> String) = { stringResource(R.string.nat_phone_perms_title) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_phone_perms_note) }

    override val userSwitchable: Boolean get() = false

    init {
        LegacyPhone.install()
    }

    override fun destinations() = listOf(
        Destination(
            id = LegacyPhone.SCREEN,
            label = { stringResource(R.string.nat_phone_perms_title) },
            icon = TickIcons.Info,
            page = { TickTheme.settingsPage },
            content = { PhoneScreen() },
        ),
    )

    override fun settings(server: ServerConfig) = listOf(
        SettingsSection(
            id = "phone",
            title = R.string.nat_phone_perms_title,
            group = SettingsGroup.Phone,
            order = 10,
            words = R.string.nat_find_permissions,
            place = SettingsPlace.Screen(LegacyPhone.SCREEN),
            icon = TickIcons.Check,
            subtitle = { phoneSubtitle() },
            line = { phoneLine() },
            notice = { RightsGroup() },
        ),
        SettingsSection(
            id = "sync",
            title = R.string.nat_phone_sync_title,
            group = SettingsGroup.Phone,
            order = 30,
            words = R.string.nat_find_sync,
            place = SettingsPlace.Page,
            icon = TickIcons.Repeat,
            subtitle = { syncSubtitle() },
            content = { SyncSettings() },
        ),
    )
}

/** "Everything is allowed", or else only what is on the page: what is missing is said once, on top of the start screen of Settings. */
@Composable
private fun phoneLine(): SettingsLine {
    val context = LocalContext.current
    val enabled = LocalFeatures.current?.enabledFlow?.collectAsState()?.value.orEmpty().map { it.id }.toSet()
    var facts by remember { mutableStateOf(PhoneChecks.read(context)) }
    LifecycleResumeEffect(Unit) {
        facts = PhoneChecks.read(context)
        onPauseOrDispose {}
    }
    val fine = PhoneChecks.rows(enabled, BuildConfig.PLAY_STORE, facts).all { it.ok }
    return SettingsLine.Says(stringResource(if (fine) R.string.nat_phone_perms_all else R.string.nat_about_phone))
}
