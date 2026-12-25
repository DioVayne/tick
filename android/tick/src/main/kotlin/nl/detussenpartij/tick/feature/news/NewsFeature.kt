package nl.detussenpartij.tick.feature.news

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection

/**
 * "What's new": the newest changes of Tick, as the web app shows them in its Settings (public/whatsnew.js). The
 * versions and their sentences come from public/news.js: [NewsList] and the `news.xml` files in `res/values` and `res/values-nl` are made from it by
 * tools/news-android.mjs. A dot at its row, at "Help and news" and at Settings itself says there is a version this phone has not
 * seen; opening the block takes it away. No switch of its own.
 */
object NewsFeature : Feature {
    override val id = "news"
    override val userSwitchable = false
    override val name: (@Composable () -> String) = { stringResource(R.string.news_title) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_news) }

    override fun settings(server: ServerConfig) = listOf(
        SettingsSection(
            id = "news",
            title = R.string.news_title,
            group = SettingsGroup.Help,
            order = 20,
            words = R.string.nat_find_news,
            place = SettingsPlace.Page,
            icon = TickIcons.Sparkle,
            subtitle = { newestDay() },
            line = { stringResource(R.string.nat_now_news) },
            dot = { hasUnseenNews() },
            content = { NewsBlock() },
        ),
    )
}
