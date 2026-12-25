package nl.detussenpartij.tick.feature.webpages

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsSection

/**
 * A page of the Tick itself inside the app, for the screens the app has no own version of.
 *
 * @property id what opens it: the argument of the destination [WebPagesFeature.WEB].
 * @property path the page on the Tick. `/?settings=<block>` is one block of the web app's Settings as a page of its
 *   own (`NATIVE_SECTIONS` in public/native.js).
 * @property title the name in Settings and in the top bar; [note] says what is in it.
 */
internal class WebPageEntry(val id: String, val path: String, @param:StringRes val title: Int, @param:StringRes val note: Int)

/**
 * "A web page in the app": the rarely used screens are shown as the Tick's own page in a page host (`core/web`),
 * already logged in and without the web app's own bars. The destination [WEB] opens one; its argument is the id of a
 * page in [PAGES], the only pages there are. Text from outside the app (an intent, a notification) can therefore pick
 * one of these or nothing: it can never name an address.
 *
 * Only on a Tick that offers it (`webLogin` in `GET /api/config`); nobody logged in means no answer of the server, so
 * no pages. No switch: it is a way to reach settings, not something to turn off.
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

    internal val PAGES = listOf(
        WebPageEntry("account", "/?settings=account", R.string.nat_web_account, R.string.nat_web_account_note),
        WebPageEntry("data", "/?settings=data", R.string.nat_web_data, R.string.nat_web_data_note),
    )

    internal fun page(id: String?): WebPageEntry? = PAGES.firstOrNull { it.id == id }

    override fun available(ctx: FeatureContext): Boolean = ctx.server.flag(SERVER_FLAG)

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
        // The names of the pages: "Account and security, Import and backup".
        subtitle = { PAGES.map { stringResource(it.title) }.joinToString(", ") },
        content = { WebPagesSettings() },
    )
}
