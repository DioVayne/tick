package nl.detussenpartij.tick.feature.attachments

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.ConfirmRemove
import nl.detussenpartij.tick.FileButton
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.largeText
import nl.detussenpartij.tick.core.taskedit.EditIcons
import nl.detussenpartij.tick.core.taskedit.LocalEditScope

/** What the phone says of something that was picked, for the list of a new task. */
internal class About(
    val name: String,
    /** In bytes; null when the app it comes from does not say. */
    val size: Long?,
    /** This phone can show it as a photo. */
    val picture: Boolean,
    /** A photo that is saved again before it goes, so it may be smaller by then ([Prepare]). */
    val shrinks: Boolean,
)

/** How much a new task takes, as the server counts it (`MAX_FILES` in src/attachments.ts). */
internal object PickRules {
    const val MAX_FILES = 20

    /** "A task can have at most 20 attachments." */
    val full = Say(R.string.err_too_many_files, listOf(MAX_FILES.toString()))

    /** [picks] with [added] behind them, each once and no more than fit; and those there was no room for. */
    fun add(picks: List<Pick>, added: List<Pick>): Pair<List<Pick>, List<Pick>> {
        val new = added.distinctBy { it.uri }.filter { a -> picks.none { it.uri == a.uri } }
        val room = (MAX_FILES - picks.size).coerceAtLeast(0)
        return picks + new.take(room) to new.drop(room)
    }

    /** Certainly larger than the server takes. Of a photo that is made smaller first, only the upload can tell. */
    fun tooBig(about: About, maxMb: Int): Boolean = !about.shrinks && about.size != null && about.size > maxMb * 1024L * 1024L
}

/**
 * What was picked for a task that does not exist yet, and what can be done with it: add more ([choose]), take one away
 * ([remove]). One for every place where a task is made (the composer, the window of Quick add), so they are the same.
 * The picks themselves are kept by that place, with the rest of what was typed.
 */
@Stable
internal class Picking(val hub: AttachHub, private val context: Context, choosing: MutableState<Boolean>, dropping: MutableState<String?>) {
    var picks: List<Pick> by mutableStateOf(emptyList())
        internal set
    internal var put: (List<Pick>) -> Unit = {}
    internal val about = mutableStateMapOf<String, About>()
    internal var choosing by choosing

    /** The photo that is asked about before it goes: its address. */
    internal var dropping by dropping

    /** Asks where the next one comes from; with [PickRules.MAX_FILES] picked it says that this is all. */
    fun choose() {
        if (picks.size >= PickRules.MAX_FILES) context.say(PickRules.full) else choosing = true
    }

    /** Takes [pick] away. A photo that was taken for this task is nowhere else: that asks first. */
    fun remove(pick: Pick) {
        if (pick.camera) dropping = pick.uri else drop(pick)
    }

    internal fun drop(pick: Pick) {
        put(picks - pick)
        hub.uris.giveBack(pick)
    }

    internal fun nameOf(pick: Pick): String = pick.name ?: about[pick.uri]?.name ?: "…"
}

/**
 * The [Picking] of this place on the screen for [picks]; [put] keeps what they become. Always on the screen while a
 * task is being made, also with nothing picked: the answer of the system's own screens comes back to it. [over] draws
 * the choosers and the question over the whole window.
 */
@Composable
internal fun rememberPicking(picks: List<Pick>, put: (List<Pick>) -> Unit, over: @Composable (@Composable () -> Unit) -> Unit): Picking {
    val context = LocalContext.current
    val repo = LocalRepository.current
    val hub = remember(repo) { AttachHub.of(context, repo) }
    val edit = LocalEditScope.current
    val choosing = rememberSaveable { mutableStateOf(false) }
    val dropping = rememberSaveable { mutableStateOf<String?>(null) }
    val picking = remember(hub) { Picking(hub, context, choosing, dropping) }
    picking.picks = picks
    // What there is now, also between two frames: the answers of two choosers can come right after each other.
    picking.put = { next ->
        picking.picks = next
        put(next)
    }
    // What is picked is kept with the new task at once, so it goes with this task however soon that is saved.
    val pickers = rememberPickers(task = null) { _, added ->
        val (all, left) = PickRules.add(picking.picks, added)
        picking.put(all)
        if (left.isNotEmpty()) {
            left.forEach { hub.uris.giveBack(it) }
            context.say(PickRules.full)
        }
    }
    // What can no longer be read (the photo was deleted, the system took back what it lent) goes, quietly.
    LaunchedEffect(hub) {
        val gone = picks.filterNot { hub.reader.readable(it) }
        if (gone.isNotEmpty()) picking.put(picking.picks - gone.toSet())
    }
    // Names, sizes and which are photos: asked off the main thread. What is certainly too big is said now, not after
    // the task was saved.
    LaunchedEffect(hub, picks) {
        for (pick in picks) {
            if (pick.uri in picking.about) continue
            val found = hub.uris.about(pick)
            val maxMb = repo.attachments.maxUploadMb()
            picking.about[pick.uri] = found
            if (PickRules.tooBig(found, maxMb)) {
                context.say(AttachText.failed(found.name, AttachText.tooBig(maxMb)))
                picking.about.remove(pick.uri)
                hub.uris.giveBack(pick)
                picking.put(picking.picks - pick)
            }
        }
    }
    if (picking.choosing) over { AttachChooser(pickers) { picking.choosing = false } }
    val dropped = picks.firstOrNull { it.uri == picking.dropping }
    if (dropped != null) {
        over {
            ConfirmRemove(picking.nameOf(dropped), onCancel = { picking.dropping = null }) {
                picking.dropping = null
                edit.launch { hub.kept.forget(dropped) }
                picking.drop(dropped)
            }
        }
    }
    return picking
}

/**
 * What was picked, as the panel of a task shows its attachments: the photos as thumbnails, other files as lines, each with
 * a cross, and "Add photo or file" under them.
 */
@Composable
internal fun PickedFiles(picking: Picking, modifier: Modifier = Modifier) {
    val colors = TickTheme.colors
    val (files, photos) = picking.picks.partition { it.uri in picking.about && !picking.about.getValue(it.uri).picture }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (photos.isNotEmpty()) {
            SquareGrid(photos, { it.uri }) { pick, place -> PickedPhoto(picking, pick, place) }
        }
        if (files.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().clip(TickTheme.shapes.control).border(1.dp, colors.line, TickTheme.shapes.control)) {
                files.forEachIndexed { i, pick ->
                    if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
                    key(pick.uri) { PickedFile(picking, pick) }
                }
            }
        }
        AddRow(offline = false, start = 0.dp) { picking.choose() }
    }
}

@Composable
private fun PickedPhoto(picking: Picking, pick: Pick, modifier: Modifier) {
    val colors = TickTheme.colors
    val shape = RoundedCornerShape(8.dp)
    val side = with(LocalDensity.current) { 132.dp.roundToPx() }
    val name = picking.nameOf(pick)
    val picture by produceState<ImageBitmap?>(null, picking, pick.uri) { value = picking.hub.small(pick, side)?.asImageBitmap() }
    Box(modifier.height(88.dp)) {
        Box(
            Modifier.fillMaxSize().clip(shape).background(colors.line).border(1.dp, colors.line, shape).semantics { contentDescription = name },
            contentAlignment = Alignment.Center,
        ) {
            val shown = picture
            if (shown != null) Image(shown, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Icon(AttachIcons.Image, contentDescription = null, tint = colors.muted, modifier = Modifier.size(22.dp))
        }
        ThumbButton(TickIcons.Close, stringResource(R.string.att_delete_named, name), Modifier.align(Alignment.TopEnd)) { picking.remove(pick) }
    }
}

@Composable
private fun PickedFile(picking: Picking, pick: Pick) {
    val colors = TickTheme.colors
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val name = picking.nameOf(pick)
    val size = picking.about[pick.uri]?.size?.let { context.text(Sizes.of(it, locale)) }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).padding(start = 12.dp).clearAndSetSemantics { contentDescription = listOfNotNull(name, size).joinToString(", ") },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(EditIcons.File, contentDescription = null, tint = colors.muted, modifier = Modifier.size(18.dp))
            Text(
                name,
                style = TickTheme.type.label,
                color = colors.text,
                maxLines = if (largeText()) 4 else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 10.dp, top = 6.dp, bottom = 6.dp),
            )
            if (size != null) Text(size, style = TickTheme.type.meta, color = colors.muted, maxLines = 1, modifier = Modifier.padding(start = 8.dp))
        }
        FileButton(TickIcons.Close, stringResource(R.string.att_delete_named, name), 14.dp) { picking.remove(pick) }
    }
}
