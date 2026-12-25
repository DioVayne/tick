package nl.detussenpartij.tick.feature.news

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsSection

/**
 * "What's new": the newest changes of Tick, as the web app shows them on top of Settings (public/whatsnew.js). The
 * versions and their sentences come from public/news.js: [NewsList] and the `news.xml` files in `res/values` and `res/values-nl` are made from it by
 * tools/news-android.mjs. A dot at its row (and at Settings in the menu) says there is a version this phone has not
 * seen; opening the block takes it away. No switch of its own.
 */
object NewsFeature : Feature {
    override val id = "news"
    override val userSwitchable = false
    override val name: (@Composable () -> String) = { stringResource(R.string.news_title) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_news) }

    override val settingsSection = SettingsSection(
        id = "news",
        title = { stringResource(R.string.news_title) },
        group = SettingsGroup.Top,
        icon = TickIcons.Sparkle,
        subtitle = { newestDay() },
        dot = { hasUnseenNews() },
        content = { NewsBlock() },
    )
}
