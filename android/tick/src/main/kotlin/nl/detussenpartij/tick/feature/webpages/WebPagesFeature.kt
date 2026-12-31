package nl.detussenpartij.tick.feature.webpages

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.calendarLine
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.ListPart
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.places.MapAccess
import nl.detussenpartij.tick.core.places.PlaceMap
import nl.detussenpartij.tick.core.places.PlaceMapControl
import nl.detussenpartij.tick.core.web.WebHost
import nl.detussenpartij.tick.core.web.WebMap

/**
 * A page of the Tick itself inside the app, for the screens the app has no own version of.
 *
 * @property id what opens it: the argument of the destination [WebPagesFeature.WEB].
 * @property path the page on the Tick. `/?settings=<block>` is one block of the web app's Settings as a page of its
 *   own (`NATIVE_SECTIONS` in public/native.js).
 * @property title the name in Settings and in the top bar; [note] says what is in it and [words] are other words the
 *   search of Settings finds it by.
 * @property group and [order]: its place in Settings.
 * @property icon in front of its row; null where the other rows of its page have none.
 * @property info what the explanation at the foot of its page says of it.
 * @property shows does this block exist for this person on this Tick? The same condition as the web app's own
 *   Settings (public/settingsview.js), from the same answers of the server.
 * @property relogin what a login that cannot open it reads there, above the button to log in again.
 * @property ready how to see that the page shows what it was opened for (`WebPage`).
 */
internal class WebPageEntry(
    val id: String,
    val path: String,
    @param:StringRes val title: Int,
    @param:StringRes val note: Int,
    @param:StringRes val words: Int,
    val group: SettingsGroup,
    val order: Int,
    val icon: ImageVector? = null,
    @param:StringRes val info: Int? = null,
    @param:StringRes val relogin: Int = R.string.nat_web_relogin,
    val ready: String = WebHost.SETTINGS_READY,
    val shows: (ServerConfig) -> Boolean = { true },
)

/**
 * "A web page in the app": the rarely used screens are shown as the Tick's own page in a page host (`core/web`),
 * already logged in and without the web app's own bars. The destination [WEB] opens one; its argument is the id of a
 * page in [PAGES], the only pages there are. Text from outside the app (an intent, a notification) can therefore pick
 * one of these or nothing: it can never name an address.
 *
 * Only on a Tick that offers it (`webLogin` in `GET /api/config`); nobody logged in means no answer of the server, so
 * no pages. No switch: it is a way to reach settings, not something to turn off.
 *
 * The map of the screens that pick a place is such a page too ([WebMap]): while this feature is on and there is a map
 * for this login ([MapAccess]) it fills [PlaceMap.screen]; otherwise those screens say why they do without.
 *
 * After the switch-over from the app before this one the login cannot open them yet: one card above the tasks asks to
 * log in once more ([LoginOnceCard]).
 *
 * The administrator's pages are not in the app: an administrator gets one row that opens the Tick in the phone's
 * browser ([ADMIN_FLAG]).
 */
object WebPagesFeature : Feature {
    override val id = "webpages"
    override val name: (@Composable () -> String) = { stringResource(R.string.nat_web_section) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_webpages) }
    override val userSwitchable = false

    /** The destination; the argument is a [WebPageEntry.id]. */
    const val WEB = Dest.WEB

    /** The server's yes in `GET /api/config`: this Tick can open its pages for the app (src/weblogin.ts). */
    const val SERVER_FLAG = MapAccess.SERVER_FLAG

    /** The server's yes for linking calendars by their address (`calendarOn` in src/index.ts). */
    internal const val CALENDAR_FLAG = "calendarFeeds"

    /** This person is the administrator of the Tick (`isAdmin` in `/config.js`, fetched with the app's key). */
    internal const val ADMIN_FLAG = "isAdmin"

    /** The server keeps files, so it can keep a photo (`backgroundRow` in public/settingsview.js). */
    internal const val FILES_FLAG = "attachments"

    internal val PAGES = listOf(
        // The photo behind the lists, for the whole account. The row stands in a block that is no page by itself: see BACKGROUND_READY.
        WebPageEntry(BACKGROUND, "/?settings=account", R.string.set_background, R.string.nat_web_background_note, R.string.nat_find_background, SettingsGroup.Display, 20, info = R.string.nat_info_background, relogin = R.string.nat_web_background_relogin, ready = WebHost.BACKGROUND_READY) { it.flag(FILES_FLAG) },
        WebPageEntry("account", "/?settings=account", R.string.nat_web_account, R.string.nat_web_account_note, R.string.nat_find_web_account, SettingsGroup.Account, 20, TickIcons.User),
        WebPageEntry("data", "/?settings=data", R.string.nat_web_data, R.string.nat_web_data_note, R.string.nat_find_data, SettingsGroup.Account, 40, TickIcons.Data),
        WebPageEntry("calendar", "/?settings=calendar", R.string.nat_linked_cal, R.string.nat_linked_cal_note, R.string.nat_find_web_calendar, SettingsGroup.Calendars, 20) { it.flag(CALENDAR_FLAG) },
        WebPageEntry("hatrigger", "/?settings=hatrigger", R.string.nat_web_hatrigger, R.string.nat_web_hatrigger_note, R.string.nat_find_hatrigger, SettingsGroup.Advanced, 10, TickIcons.Bolt),
        WebPageEntry("advanced", "/?settings=advanced", R.string.nat_web_advanced, R.string.nat_web_advanced_note, R.string.nat_find_keys, SettingsGroup.Advanced, 20, TickIcons.Data),
    )

    /** The page the background photo is chosen and removed on. */
    internal const val BACKGROUND = "background"

    /** The page [id]; "calendars" was a second row to the same page, and a screen the phone kept may still have it. */
    internal fun page(id: String?): WebPageEntry? = PAGES.firstOrNull { it.id == if (id == "calendars") "calendar" else id }

    /** The pages that exist for this person, for what the server said. */
    internal fun rows(server: ServerConfig): List<WebPageEntry> = PAGES.filter { it.shows(server) }

    /** Does Settings get the row "Manage this Tick" (the Tick in the phone's browser)? */
    internal fun adminRow(server: ServerConfig): Boolean = server.flag(ADMIN_FLAG)

    override fun available(ctx: FeatureContext): Boolean = ctx.server.flag(SERVER_FLAG)

    private var watching: Job? = null

    /** The map is offered while this feature is on and there is one for this login. */
    override fun start(ctx: FeatureContext) {
        val core = TickCore.peek() ?: return
        watching?.cancel()
        watching = core.scope.launch { core.repository.mapAccess.collect { offerMap(it == MapAccess.YES) } }
    }

    override fun stop() {
        watching?.cancel()
        watching = null
        offerMap(false)
    }

    /** Gives the place chooser its map ([PlaceMap]), or takes it away. */
    internal fun offerMap(offer: Boolean) {
        PlaceMap.screen = if (offer) MAP else null
    }

    private val MAP: @Composable (PlaceMapControl, Modifier) -> Unit = { map, modifier -> WebMap(map, WebPageTexts, modifier) }

    override fun listParts(): List<ListPart> {
        val look = LoginOnceLook()
        return listOf(ListPart(id = "webpages.login", above = true, order = UNDER_ADD, typing = false, known = { look.known() }) { LoginOnceCard(look, it) })
    }

    /** Under the bar for a new task, at the place of the line about the reminders on Today, which goes first. */
    private const val UNDER_ADD = 61

    override fun destinations() = listOf(
        Destination(
            id = WEB,
            label = { stringResource(R.string.nat_web_section) },
            title = { arg -> stringResource(page(arg)?.title ?: R.string.nat_web_section) },
            // Over the whole screen, with its own top bar: the page is a place of its own, not a part of Settings.
            overlay = true,
            content = { arg -> WebPageScreen(page(arg)) },
        ),
    )

    /** A row for each page this person has, at the place it belongs; and for an administrator the way to the Tick in the browser. */
    override fun settings(server: ServerConfig): List<SettingsSection> = rows(server).map { page ->
        SettingsSection(
            id = section(page.id),
            title = page.title,
            group = page.group,
            order = page.order,
            words = page.words,
            place = SettingsPlace.Screen(WEB, page.id),
            icon = page.icon,
            subtitle = { pageNote(page) },
            info = page.info?.let { sentence -> { stringResource(sentence) } },
            line = if (page.group == SettingsGroup.Calendars) ({ calendarLine() }) else null,
        )
    } + listOfNotNull(
        if (!adminRow(server)) null else SettingsSection(
            id = section("admin"),
            title = R.string.nat_web_admin,
            group = SettingsGroup.Advanced,
            order = 90,
            words = R.string.nat_find_admin,
            // Not a page in the app: it leaves the app, and the line under it says so.
            place = SettingsPlace.Action { rememberOpenTick() },
            icon = TickIcons.Outside,
            subtitle = { stringResource(R.string.nat_web_admin_note) },
        ),
    )

    /** What the row says under the name; of the photo that is not there with this login, how it comes. */
    @Composable
    private fun pageNote(page: WebPageEntry): String {
        val app by LocalRepository.current.appLogin.collectAsStateWithLifecycle()
        return stringResource(if (page.id == BACKGROUND && !app) R.string.nat_web_background_login else page.note)
    }

    /** The id of a page among the sections of Settings, where "account" is the app's own. */
    internal fun section(page: String): String = "web.$page"
}
