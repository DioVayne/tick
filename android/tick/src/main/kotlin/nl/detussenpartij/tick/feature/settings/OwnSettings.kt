package nl.detussenpartij.tick.feature.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.BlockSwitch
import nl.detussenpartij.tick.BlockText
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.UnsentText
import nl.detussenpartij.tick.ValueLine
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.LocalLookStore
import nl.detussenpartij.tick.core.design.TextSize
import nl.detussenpartij.tick.core.design.ThemeMode
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.Unsent
import nl.detussenpartij.tick.core.feature.SettingsFind
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsHeading
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.perf.StartTimer
import nl.detussenpartij.tick.core.sync.SyncState
import nl.detussenpartij.tick.core.taskedit.rememberLoginErrand

/** What Settings brings itself: the look, the account on this phone, the switches of the features and about the app. */
internal object OwnSettings {
    const val DISPLAY = "display"
    const val THEME = "display.theme"
    const val PALETTE = "display.palette"
    const val FONT = "display.font"
    const val DENSITY = "display.density"
    const val LANGUAGE = "display.language"
    const val COUNTER = "counter"
    const val ACCOUNT = "account"
    const val LOGOUT = "logout"
    const val FEATURES = "features"
    const val ABOUT = "about"
    const val NO_NOTICE = "nonotice"

    private val always = listOf(
        SettingsSection(
            id = DISPLAY,
            title = R.string.set_display,
            group = SettingsGroup.Display,
            order = 10,
            words = R.string.nat_find_theme,
            finds = listOf(
                SettingsFind(THEME, R.string.set_theme, R.string.nat_find_theme),
                SettingsFind(PALETTE, R.string.set_palette, R.string.nat_find_palette),
                SettingsFind(FONT, R.string.set_font, R.string.nat_find_font),
                SettingsFind(DENSITY, R.string.set_density, R.string.nat_find_density),
                SettingsFind(LANGUAGE, R.string.set_language, R.string.nat_find_language),
            ),
            line = { lookLine() },
            card = false,
            content = { DisplayBlock() },
        ),
        // With the notifications, as in the web app.
        SettingsSection(
            id = COUNTER,
            title = R.string.set_badge,
            group = SettingsGroup.Notify,
            order = 35,
            words = R.string.nat_find_counter,
            heading = SettingsHeading.Notifications,
            content = { CounterBlock() },
        ),
        SettingsSection(
            id = ACCOUNT,
            title = R.string.set_account,
            group = SettingsGroup.Account,
            order = 10,
            words = R.string.nat_find_account,
            line = { accountLine() },
            content = { AccountBlock() },
        ),
        SettingsSection(
            id = LOGOUT,
            title = R.string.ui_logout,
            group = SettingsGroup.Account,
            order = 90,
            words = R.string.nat_find_logout,
            content = { LogoutBlock() },
        ),
        SettingsSection(
            id = ABOUT,
            title = R.string.nat_about,
            group = SettingsGroup.Help,
            order = 90,
            words = R.string.nat_find_about,
            place = SettingsPlace.Page,
            icon = TickIcons.Info,
            subtitle = { stringResource(R.string.nat_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toString()) },
            line = { stringResource(R.string.nat_now_version) },
            content = { AboutBlock() },
        ),
        SettingsSection(
            id = FEATURES,
            title = R.string.nat_features,
            group = SettingsGroup.Advanced,
            order = 90,
            words = R.string.nat_find_features,
            heading = SettingsHeading.App,
            place = SettingsPlace.Page,
            icon = TickIcons.Sliders,
            subtitle = { stringResource(R.string.nat_features_sub) },
            line = { stringResource(R.string.nat_now_features) },
            card = false,
            content = { FeaturesBlock() },
        ),
    )

    /** "Is a notification not coming?": from the notifications to what the phone allows, the battery and the log. */
    private val noNotice = SettingsSection(
        id = NO_NOTICE,
        title = R.string.nat_no_notice,
        group = SettingsGroup.Notify,
        order = 90,
        words = R.string.nat_find_no_notice,
        place = SettingsPlace.Screen(Dest.SETTINGS, SettingsBlocks.arg(SettingsGroup.Advanced)),
        icon = TickIcons.Info,
        subtitle = { stringResource(R.string.nat_no_notice_note) },
    )

    /** The sections for what the features bring ([theirs]): the way to "This phone" only where there are notifications, and something to look at. */
    fun sections(theirs: List<SettingsSection>): List<SettingsSection> {
        val notices = theirs.any { it.heading == SettingsHeading.Notifications || it.heading == SettingsHeading.Places }
        return if (notices && theirs.any { it.heading == SettingsHeading.Phone }) always + noNotice else always
    }
}

/** "automatically light or dark, text normal": the look in a few words. */
@Composable
private fun lookLine(): String {
    val look by LocalLookStore.current.look.collectAsState()
    val theme = when (look.mode) {
        ThemeMode.Auto -> R.string.nat_now_theme_auto
        ThemeMode.Light -> R.string.nat_now_theme_light
        ThemeMode.Dark -> R.string.nat_now_theme_dark
    }
    val size = when (look.textSize) {
        TextSize.S -> R.string.set_font_s
        TextSize.M -> R.string.set_font_m
        TextSize.L -> R.string.set_font_l
        TextSize.XL -> R.string.set_font_xl
    }
    return stringResource(R.string.nat_now_look, stringResource(theme), stringResource(size).lowercase())
}

/** Who is logged in (null while the server has not said it yet) and the address of the Tick. */
@Composable
private fun whoAndWhere(): Pair<String?, String> {
    val repo = LocalRepository.current
    val account by repo.account.collectAsStateWithLifecycle()
    val userName by repo.userName.collectAsStateWithLifecycle(null)
    return userName?.takeIf { it.isNotBlank() } to (account as? AccountState.LoggedIn)?.base.orEmpty().substringAfter("://")
}

/** "Sam on tick.example.com". */
@Composable
private fun accountLine(): String? {
    val (name, address) = whoAndWhere()
    return when {
        address.isEmpty() -> name
        name == null -> address
        else -> stringResource(R.string.nat_now_account, name, address)
    }
}

/** The account on this phone: who is logged in, and where. */
@Composable
private fun AccountBlock() {
    val (name, address) = whoAndWhere()
    Column(verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.gap)) {
        name?.let { ValueLine(stringResource(R.string.nat_phone_user), it) }
        ValueLine(stringResource(R.string.set_address), address)
    }
}

/**
 * "Counter on the icon" (`badgeRow` in public/settingsview.js). In the web app on a phone that is the number at Today in
 * the bottom bar, and so it is here: Android has no number of an app's own on its icon on the home screen.
 */
@Composable
private fun CounterBlock() {
    val store = LocalLookStore.current
    val look by store.look.collectAsState()
    BlockSwitch(stringResource(R.string.set_badge), look.counter) { on -> store.change { it.copy(counter = on) } }
    BlockText(stringResource(R.string.nat_counter_note), quiet = true)
}

/** Logging out, after a question that says what would be lost. */
@Composable
private fun LogoutBlock() {
    val sp = TickTheme.spacing
    val colors = TickTheme.colors
    val type = TickTheme.type
    val repo = LocalRepository.current
    val context = LocalContext.current
    val sync by repo.syncState.collectAsStateWithLifecycle(SyncState())
    val question = rememberSaveable { mutableStateOf(false) }
    var confirm by question
    val errand = rememberLoginErrand("logout") { question }

    BlockText(stringResource(R.string.nat_logout_note), quiet = true)
    OutlinedButton(onClick = { confirm = true }, shape = TickTheme.shapes.control, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(R.string.ui_logout), style = type.label, color = colors.danger)
    }

    if (confirm) {
        val besides by produceState(emptyList<Unsent>(), repo) { value = repo.unsentBesides() }
        val lost = UnsentText.what(context, sync.unsent, besides)
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.nat_logout_confirm), style = type.heading) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(sp.pad)) {
                    Text(stringResource(R.string.nat_logout_note), style = type.body)
                    if (lost.isNotEmpty()) Text(stringResource(R.string.nat_logout_unsent, lost), style = type.body, color = colors.danger)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    val agreed = sync.unsent
                    errand.run({ repo.logout(agreed) }) { out, asking, shown ->
                        // More that was not sent than the question said: ask again, with the right number. Who left
                        // Settings hears that nothing happened.
                        if (!out && shown) asking.value = true
                        else if (!out) Toast.makeText(context.applicationContext, R.string.nat_logout_stopped, Toast.LENGTH_LONG).show()
                    }
                }) { Text(stringResource(R.string.ui_logout), color = colors.danger) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.dialog_cancel)) } },
            containerColor = colors.card,
        )
    }
}

/** About the app: the version, which build it is and how fast it started. */
@Composable
private fun AboutBlock() {
    BlockText(stringResource(R.string.nat_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toString()))
    BlockText(stringResource(if (BuildConfig.PLAY_STORE) R.string.nat_phone_build_play else R.string.nat_phone_build_general), quiet = true)
    val first = StartTimer.toFirstFrameMs
    val full = StartTimer.toFullyDrawnMs
    if (first != null && full != null) BlockText(stringResource(R.string.nat_start_times, first.toString(), full.toString()), quiet = true)
}
