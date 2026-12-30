package nl.detussenpartij.tick.feature.celebrate

import android.animation.ValueAnimator
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.settings.Celebration
import nl.detussenpartij.tick.core.sharing.TaskShare
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.core.tasklist.LocalTaskActions
import nl.detussenpartij.tick.R

/**
 * The small party when a task is ticked off (public/celebrate.js), on every tick of an open task (a row, the task
 * itself, a subtask), never on an Undo. What it is follows the choice of the account (`celebration` in `/config.js`,
 * changed in Settings, [CelebrateSettings]):
 *
 * - **Confetti**: a burst from where the box was tapped.
 * - **Critters**: one of 150 coins with a little animal hops up from the tap. The coin is a drawing of the Tick's
 *   server ([CoinSvg] reads it, [CoinPicture] draws it).
 * - **Pixel party**: one of 150 small pixel animations, shown twice its size with hard pixels.
 * - **Nothing**.
 *
 * A task the couple of the web app does together gives hearts instead ([Confetti.hearts]), whatever is chosen but Nothing.
 *
 * The pictures are not in the app: [PartyPictures] fetches one from the Tick and keeps it. A tick never waits: a
 * picture that is not there within [PartyMotion.WAIT_MS] becomes confetti, and one is fetched ahead for the next tick.
 * With animations off on the phone nothing moves: no confetti, no pixel animation, and the coin appears and goes
 * standing still. Its switch in Settings turns the party off on this phone alone.
 */
object CelebrateFeature : Feature {
    override val id = "celebrate"

    override val name: (@Composable () -> String) = { stringResource(R.string.nat_celebrate_switch) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_celebrate) }

    init {
        // The pictures were fetched with the key of an account: gone with it.
        SyncHooks.accountWiped += { context -> Party.wipe(context) }
    }

    override val appLayer: (@Composable (lastTap: () -> Offset?) -> Unit) = { lastTap -> PartyLayer(lastTap) }

    /** The choice of the account. */
    override fun settings(server: ServerConfig) = listOf(
        SettingsSection(
            id = "celebrate",
            title = R.string.set_celebrate,
            group = SettingsGroup.Tasks,
            order = 10,
            words = R.string.nat_find_celebrate,
            everyDevice = true,
            line = { celebrateLine() },
            // Also while Tidy up is off on this phone: its row stays, and says the same sentence.
            info = { stringResource(if (LocalFeatures.current?.switchable().orEmpty().any { it.id == "manager" }) R.string.nat_info_celebrate_tidy else R.string.nat_info_celebrate) },
            content = { CelebrateSettings() },
        ),
    )
}

/** What is on the screen for one tick. */
private sealed interface Show {
    val id: Int
}

/** A burst of confetti: its pieces, and where it started. */
private class Burst(override val id: Int, val pieces: List<Confetti.Piece>, val at: Offset) : Show

/** A picture that hops up from [at]. */
private class Hopping(override val id: Int, val set: PartySet, val art: PartyArt, val at: Offset, val still: Boolean) : Show

@Composable
private fun PartyLayer(lastTap: () -> Offset?) {
    if (!LocalMotion.current) return
    val context = LocalContext.current.applicationContext
    val repo = LocalRepository.current
    val actions = LocalTaskActions.current
    val chosen by repo.celebration.collectAsStateWithLifecycle(null)
    val kind = Celebration.of(chosen)
    val scope = rememberCoroutineScope()
    val pictures = remember(context) { PartyPictures { Party.dir(context) } }
    val pick = remember { PartyPick() }
    val fetch: suspend (String, File, Int) -> Boolean = remember(repo) { { path, into, ms -> repo.fetchFile(path, into, ms) } }
    var shows by remember { mutableStateOf(emptyList<Show>()) }
    var area by remember { mutableStateOf(IntSize.Zero) }
    val count = remember { intArrayOf(0) }

    // One picture ahead, so the next tick has it at once (`warmUp`).
    val warm: (PartySet) -> Unit = { set ->
        pick.ahead(set)?.let { name -> scope.launch { if (pictures.file(set, name, fetch) == null) pick.missed(set, name) } }
    }
    // A few at once at most: ticking fast does not fill the screen.
    val show: (Show) -> Unit = { shows = (shows + it).takeLast(Confetti.MAX_BURSTS) }
    val burst: (Offset, Boolean) -> Unit = { at, hearts -> show(Burst(count[0]++, Confetti.pieces(Random.Default, hearts), at)) }

    // A while after the start, when it is quiet, the first picture is made ready.
    LaunchedEffect(kind) {
        delay(WARM_UP_MS)
        PartySet.of(kind)?.let(warm)
    }
    LaunchedEffect(actions, kind) {
        // A tick shows the choice of the account; "Try it" in Settings shows the choice it names.
        merge(actions.ticked.map { it to null }, Party.tries.map { null to it }).collect { (task, tried) ->
            // Without the place of the tap (a screen reader ticked it) there is nothing to start from; trying it out
            // then shows it in the middle.
            val at = lastTap() ?: if (tried != null) Offset(area.width / 2f, area.height / 2f) else return@collect
            val calm = !ValueAnimator.areAnimatorsEnabled()
            // A subtask is shared with whom its task is shared with.
            val hearts = task != null && Confetti.hearts(TaskShare.of(task) ?: task.parentId?.let { repo.task(it) }?.let(TaskShare::of))
            when (val plan = PartyMotion.plan(tried ?: kind, calm, hearts)) {
                PartyMotion.Plan.Nothing -> Unit
                PartyMotion.Plan.Burst -> burst(at, hearts)
                is PartyMotion.Plan.Picture -> scope.launch {
                    val name = pick.take(plan.set)
                    // The fetching goes on when the tick stops waiting: the picture is there for a next time.
                    val loading = scope.async { pictures.load(plan.set, name, fetch) }
                    val art = withTimeoutOrNull(PartyMotion.WAIT_MS) { loading.await() }
                    if (art != null) show(Hopping(count[0]++, plan.set, art, at, plan.still))
                    else if (PartyMotion.fallback(calm) == PartyMotion.Plan.Burst) burst(at, false)
                    warm(plan.set)
                }
            }
        }
    }
    Box(Modifier.fillMaxSize().onSizeChanged { area = it }) {
        for (one in shows) key(one.id) {
            val done = { shows = shows.filter { it.id != one.id } }
            when (one) {
                is Burst -> BurstView(one, done)
                is Hopping -> HoppingView(one, area, done)
            }
        }
    }
}

/** How long after the start the first picture is fetched ahead (`setTimeout(() => warmUp(), 4000)`). */
private const val WARM_UP_MS = 4000L

/** Draws one burst until its time is up. Only the drawing follows the clock: nothing is composed or laid out per frame. */
@Composable
private fun BurstView(burst: Burst, onDone: () -> Unit) {
    var ms by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(burst) {
        val start = withFrameNanos { it }
        while (ms < Confetti.DURATION_MS) ms = (withFrameNanos { it } - start) / 1_000_000f
        onDone()
    }
    Canvas(Modifier.fillMaxSize().clearAndSetSemantics { }) { Confetti.draw(this, burst.pieces, burst.at, ms) }
}

/**
 * Draws one picture for its time: its bottom middle on the tap, kept inside the screen, hopping as `.feest` of the
 * web app does. Only its layer and its drawing follow the clock.
 */
@Composable
private fun HoppingView(show: Hopping, area: IntSize, onDone: () -> Unit) {
    var ms by remember { mutableFloatStateOf(0f) }
    val total = show.set.ms
    LaunchedEffect(show) {
        val film = show.art as? PartyArt.Film
        film?.start()
        try {
            val start = withFrameNanos { it }
            while (ms < total) ms = (withFrameNanos { it } - start) / 1_000_000f
        } finally {
            film?.stop()
        }
        onDone()
    }
    val density = LocalDensity.current.density
    val place = PartyMotion.place(show.at, show.set.widthDp * density, show.set.heightDp * density, area.width.toFloat(), area.height.toFloat(), PartyMotion.EDGE_DP * density)
    Box(
        Modifier
            .offset { IntOffset(place.x.roundToInt(), place.y.roundToInt()) }
            .size(show.set.widthDp.dp, show.set.heightDp.dp)
            .graphicsLayer {
                val hop = PartyMotion.hop(ms / total, show.still)
                alpha = hop.alpha
                translationY = hop.dy * density
                scaleX = hop.scale
                scaleY = hop.scale
            }
            .clearAndSetSemantics { }
            .drawBehind {
                when (val art = show.art) {
                    is PartyArt.Coin -> art.picture.draw(this, if (show.still) null else ms)
                    // Drawn anew with every frame of the clock: the animation is then one step further.
                    is PartyArt.Film -> if (ms >= 0f) drawImage(art.frame(), dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.None)
                }
            },
    )
}
