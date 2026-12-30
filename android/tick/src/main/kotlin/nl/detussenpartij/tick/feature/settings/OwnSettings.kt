package nl.detussenpartij.tick.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.UnsentText
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.LocalLookStore
import nl.detussenpartij.tick.core.design.OpenRow
import nl.detussenpartij.tick.core.design.RowGroup
import nl.detussenpartij.tick.core.design.RowIcon
import nl.detussenpartij.tick.core.design.SwitchRow
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.ThemeMode
import nl.detussenpartij.tick.core.design.TickDialog
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.SettingsFind
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsHeading
import nl.detussenpartij.tick.core.feature.SettingsLine
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.feature.Unsent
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
                SettingsFind(FONT, R.string.set_font, R.string.nat_find_font),
                SettingsFind(PALETTE, R.string.set_palette, R.string.nat_find_palette),
                SettingsFind(DENSITY, R.string.set_density, R.string.nat_find_density),
            ),
            line = { themeLine() },
            place = SettingsPlace.Boxes,
            info = { stringResource(R.string.nat_info_phone) },
            content = { DisplayBlock() },
        ),
        // Under the background photo, in a box of its own.
        SettingsSection(
            id = LANGUAGE,
            title = R.string.set_language,
            group = SettingsGroup.Display,
            order = 30,
            words = R.string.nat_find_language,
            place = SettingsPlace.Boxes,
            content = { LanguageBlock() },
        ),
        // With the notifications, as in the web app.
        SettingsSection(
            id = COUNTER,
            title = R.string.nat_counter,
            group = SettingsGroup.Notify,
            order = 30,
            words = R.string.nat_find_counter,
            heading = SettingsHeading.InTick,
            content = { CounterBlock() },
        ),
        SettingsSection(
            id = LOGOUT,
            title = R.string.ui_logout,
            group = SettingsGroup.Account,
            order = 90,
            words = R.string.nat_find_logout,
            place = SettingsPlace.Boxes,
            info = { accountFoot() },
            content = { LogoutBlock() },
        ),
        SettingsSection(
            id = ABOUT,
            title = R.string.nat_about,
            group = SettingsGroup.Help,
            order = 90,
            words = R.string.nat_find_about,
            heading = SettingsHeading.App,
            content = { AboutRow() },
        ),
        SettingsSection(
            id = FEATURES,
            title = R.string.nat_features,
            group = SettingsGroup.Advanced,
            order = 30,
            words = R.string.nat_find_features,
            place = SettingsPlace.Page,
            icon = TickIcons.Sliders,
            subtitle = { stringResource(R.string.nat_features_sub) },
            content = { FeaturesBlock() },
        ),
    )

    /** "Is a notification not coming?": from the notifications to what the phone allows. */
    private val noNotice = SettingsSection(
        id = NO_NOTICE,
        title = R.string.nat_no_notice,
        group = SettingsGroup.Notify,
        order = 50,
        words = R.string.nat_find_no_notice,
        heading = SettingsHeading.Check,
        place = SettingsPlace.Screen(Dest.SETTINGS, SettingsBlocks.arg(SettingsGroup.Phone)),
        subtitle = { stringResource(R.string.nat_no_notice_note) },
    )

    /** The sections for what the features bring ([theirs]): the way to the permissions only where there is something to look at. */
    fun sections(theirs: List<SettingsSection>): List<SettingsSection> = if (theirs.any { it.group == SettingsGroup.Phone }) always + noNotice else always
}

/** Who is logged in (null while the server has not said it yet) and the address of the Tick. */
@Composable
internal fun whoAndWhere(): Pair<String?, String> {
    val repo = LocalRepository.current
    val account by repo.account.collectAsStateWithLifecycle()
    val userName by repo.userName.collectAsStateWithLifecycle(null)
    return userName?.takeIf { it.isNotBlank() } to (account as? AccountState.LoggedIn)?.base.orEmpty().substringAfter("://")
}

/** Who is logged in and where, and what logging out does: under the button for it. */
@Composable
private fun accountFoot(): String {
    val (name, address) = whoAndWhere()
    return if (name != null) stringResource(R.string.nat_account_foot, name, address) else stringResource(R.string.nat_account_foot_address, address)
}

/**
 * "Counter at Today" (`badgeRow`, "Counter on the icon", in public/settingsview.js). In the web app on a phone that is the number at Today in
 * the bottom bar, and so it is here: Android has no number of an app's own on its icon on the home screen.
 */
@Composable
private fun CounterBlock() {
    val store = LocalLookStore.current
    val look by store.look.collectAsState()
    SwitchRow(stringResource(R.string.nat_counter), look.counter, stringResource(R.string.nat_counter_row)) { on -> store.change { it.copy(counter = on) } }
}

/** Logging out, after a question that says what would be lost. */
@Composable
private fun LogoutBlock() {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val repo = LocalRepository.current
    val context = LocalContext.current
    val sync by repo.syncState.collectAsStateWithLifecycle(SyncState())
    val question = rememberSaveable { mutableStateOf(false) }
    var confirm by question
    val errand = rememberLoginErrand("logout") { question }

    RowGroup { OpenRow(stringResource(R.string.ui_logout), danger = true) { confirm = true } }

    if (confirm) {
        val besides by produceState(emptyList<Unsent>(), repo) { value = repo.unsentBesides() }
        val lost = UnsentText.what(context, sync.unsent, besides)
        TickDialog(onDismiss = { confirm = false }, title = stringResource(R.string.nat_logout_confirm), text = stringResource(R.string.nat_logout_note)) {
            if (lost.isNotEmpty()) Text(stringResource(R.string.nat_logout_unsent, lost), style = type.body, color = colors.danger)
            DialogButton(stringResource(R.string.dialog_cancel), kind = ButtonKind.Ghost) { confirm = false }
            DialogButton(stringResource(R.string.ui_logout), kind = ButtonKind.Danger) {
                confirm = false
                val agreed = sync.unsent
                errand.run({ repo.logout(agreed) }) { out, asking, shown ->
                    // More that was not sent than the question said: ask again, with the right number. Who left
                    // Settings hears that nothing happened.
                    if (!out && shown) asking.value = true
                    else if (!out) Tell.show(context.applicationContext, R.string.nat_logout_stopped)
                }
            }
        }
    }
}

/** The version of the app; a tap copies it with which build it is and how fast it started, to send along with a question. */
@Composable
private fun AboutRow() {
    val context = LocalContext.current
    val code = BuildConfig.VERSION_CODE.toString()
    OpenRow(stringResource(R.string.nat_about), stringResource(R.string.nat_about_copy, BuildConfig.VERSION_NAME, code), RowIcon.Plain(TickIcons.Info)) {
        val facts = aboutText(context)
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(context.getString(R.string.nat_about), facts))
        Tell.show(context.applicationContext, R.string.nat_about_copied, true)
    }
}

/** What "About Tick" copies. */
internal fun aboutText(context: Context): String {
    val first = StartTimer.toFirstFrameMs
    val full = StartTimer.toFullyDrawnMs
    return listOfNotNull(
        "Tick",
        context.getString(R.string.nat_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toString()),
        context.getString(if (BuildConfig.PLAY_STORE) R.string.nat_phone_build_play else R.string.nat_phone_build_general),
        if (first != null && full != null) context.getString(R.string.nat_start_times, first.toString(), full.toString()) else null,
    ).joinToString("\n")
}

/** "Automatic light or dark": the theme that is chosen, in the row of Display. */
@Composable
private fun themeLine(): SettingsLine {
    val look by LocalLookStore.current.look.collectAsState()
    return SettingsLine.Says(
        stringResource(
            when (look.mode) {
                ThemeMode.Auto -> R.string.nat_now_theme_auto
                ThemeMode.Light -> R.string.nat_now_theme_light
                ThemeMode.Dark -> R.string.nat_now_theme_dark
            },
        ),
    )
}
