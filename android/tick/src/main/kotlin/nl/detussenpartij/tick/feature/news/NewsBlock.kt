package nl.detussenpartij.tick.feature.news

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.news.News
import nl.detussenpartij.tick.core.news.NewsSeenStore
import nl.detussenpartij.tick.core.news.NewsSeenSync
import nl.detussenpartij.tick.core.news.NewsVersion

/** What this phone has seen of the news; one store for the life of the app, read and written on a background thread. */
internal object NewsState {
    /** Where the store reads and writes; a test does it on its own thread. */
    @Volatile var reader: CoroutineDispatcher = Dispatchers.IO

    @Volatile private var held: Pair<Context, NewsSeenStore>? = null

    fun store(context: Context): NewsSeenStore {
        val app = context.applicationContext ?: context
        held?.let { (of, store) -> if (of === app) return store }
        return synchronized(this) {
            held?.takeIf { it.first === app }?.second ?: NewsSeenStore(app, CoroutineScope(SupervisorJob() + reader)).also { held = app to it }
        }
    }

    /** For a test: the next [store] is a new one, that reads what is on the phone then. */
    fun forget() {
        held = null
    }
}

/** The versions this Tick shows: those of [NewsList] with the sentences that count on this server. */
@Composable
private fun visibleNews(): List<NewsVersion> {
    val server by LocalRepository.current.serverConfig.collectAsStateWithLifecycle(ServerConfig())
    return remember(server) { News.visible(NewsList.versions, NewsList.SHOWN) { server.flag(it) } }
}

/** The day this phone, or the account when something keeps that ([NewsSeenSync]), has seen the news up to; and whether that is known yet. */
@Composable
private fun seenNews(store: NewsSeenStore): Pair<String?, Boolean> {
    val here by store.seen.collectAsState()
    val loaded by store.loaded.collectAsState()
    val account = NewsSeenSync.account?.seen?.collectAsStateWithLifecycle(null)?.value
    return News.newest(here, account) to loaded
}

/** Is there a version this phone has not seen? The dot at "What's new" and at Settings in the menu. */
@Composable
internal fun hasUnseenNews(): Boolean {
    val (seen, loaded) = seenNews(NewsState.store(LocalContext.current))
    return loaded && News.hasUnseen(seen, visibleNews())
}

/** The day of the newest version, under "What's new" in the list of Settings. */
@Composable
internal fun newestDay(): String? {
    val language = LocalConfiguration.current.locales[0].language
    return visibleNews().firstOrNull()?.let { News.day(it.date, language) }
}

/** The block: per version its day and its sentences. Opening it is seeing the news: the dot goes away. */
@Composable
internal fun NewsBlock() {
    val store = NewsState.store(LocalContext.current)
    val versions = visibleNews()
    val loaded by store.loaded.collectAsState()
    val top = versions.firstOrNull()?.date
    LaunchedEffect(top, loaded) { if (top != null && loaded) store.mark(top) }
    NewsVersions(versions)
}

/** The versions as they are drawn, apart from where they come from. */
@Composable
internal fun NewsVersions(versions: List<NewsVersion>) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val language = LocalConfiguration.current.locales[0].language
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(sp.page)) {
        for (version in versions) {
            Column(verticalArrangement = Arrangement.spacedBy(sp.gap)) {
                Text(News.day(version.date, language), style = type.label, fontWeight = FontWeight.SemiBold, color = colors.muted, modifier = Modifier.semantics { heading() })
                for (item in version.items) {
                    Row(horizontalArrangement = Arrangement.spacedBy(sp.pad)) {
                        Text("•", style = type.body, color = colors.muted, modifier = Modifier.clearAndSetSemantics { })
                        Text(stringResource(item.text), style = type.body, color = colors.text, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
