package nl.detussenpartij.tick.feature.webpages

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.places.PlaceMap
import nl.detussenpartij.tick.core.places.PlaceMapRequest
import nl.detussenpartij.tick.core.places.Spot

/**
 * A page of the Tick itself inside the app, for the screens the app has no own version of.
 *
 * @property id what opens it: the argument of the destination [WebPagesFeature.WEB].
 * @property path the page on the Tick. `/?settings=<block>` is one block of the web app's Settings as a page of its
 *   own (`NATIVE_SECTIONS` in public/native.js).
 * @property title the name in Settings and in the top bar; [note] says what is in it.
 * @property shows does this block exist for this person on this Tick? The same condition as the web app's own
 *   Settings (public/settingsview.js), from the same answers of the server.
 */
internal class WebPageEntry(
    val id: String,
    val path: String,
    @param:StringRes val title: Int,
    @param:StringRes val note: Int,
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
 * The map of the place chooser is such a page too ([WebMapScreen]): while this feature is on and the login can open
 * web pages it fills [PlaceMap.screen]; otherwise the chooser does not offer a map.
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
    const val WEB = "web"

    /** The server's yes in `GET /api/config`: this Tick can open its pages for the app (src/weblogin.ts). */
    const val SERVER_FLAG = "webLogin"

    /** The server's yes for linking calendars by their address (`calendarOn` in src/index.ts). */
    internal const val CALENDAR_FLAG = "calendarFeeds"

    /** One of these on means the web app has a block "AI features" for this person (`aiFeatures` in public/aifeatures.js). */
    internal val AI_FLAGS = listOf("voiceTasks", "makeSmaller", "aiDuration", "aiManager")

    /** This person is the administrator of the Tick (`isAdmin` in `/config.js`, fetched with the app's key). */
    internal const val ADMIN_FLAG = "isAdmin"

    internal val PAGES = listOf(
        WebPageEntry("account", "/?settings=account", R.string.nat_web_account, R.string.nat_web_account_note),
        WebPageEntry("data", "/?settings=data", R.string.nat_web_data, R.string.nat_web_data_note),
        WebPageEntry("calendar", "/?settings=calendar", R.string.nat_web_calendar, R.string.nat_web_calendar_note) { it.flag(CALENDAR_FLAG) },
        WebPageEntry("hatrigger", "/?settings=hatrigger", R.string.nat_web_hatrigger, R.string.nat_web_hatrigger_note),
        WebPageEntry("advanced", "/?settings=advanced", R.string.nat_web_advanced, R.string.nat_web_advanced_note),
        WebPageEntry("ai", "/?settings=ai", R.string.nat_web_ai, R.string.nat_web_ai_note) { server -> AI_FLAGS.any(server::flag) },
    )

    internal fun page(id: String?): WebPageEntry? = PAGES.firstOrNull { it.id == id }

    /** The rows of the block in Settings for what the server said: only the blocks that exist for this person. */
    internal fun rows(server: ServerConfig): List<WebPageEntry> = PAGES.filter { it.shows(server) }

    /** Does the block get the row "Administration" (the Tick in the phone's browser)? */
    internal fun adminRow(server: ServerConfig): Boolean = server.flag(ADMIN_FLAG)

    override fun available(ctx: FeatureContext): Boolean = ctx.server.flag(SERVER_FLAG)

    private var watching: Job? = null

    /** The map is offered while this feature is on and the login can open web pages (the app's own key). */
    override fun start(ctx: FeatureContext) {
        val core = TickCore.peek() ?: return
        watching?.cancel()
        watching = core.scope.launch { core.repository.appLogin.collect(::offerMap) }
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

    private val MAP: @Composable (PlaceMapRequest, (Spot?) -> Unit) -> Unit = { request, done -> WebMapScreen(request, done) }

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

    override val settingsSection = SettingsSection(
        id = "webpages",
        title = { stringResource(R.string.nat_web_section) },
        order = 20,
        group = SettingsGroup.Admin,
        icon = TickIcons.Data,
        // The names of the pages this person has: "Account and security, Import and backup, Home Assistant, Advanced".
        subtitle = { webPagesSubtitle() },
        content = { WebPagesSettings() },
    )
}
