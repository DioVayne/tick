package nl.detussenpartij.tick.feature.celebrate

import android.animation.ValueAnimator
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.random.Random
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.tasklist.LocalTaskActions

/**
 * The small party when a task is ticked off (public/celebrate.js): a burst of confetti from where the box was
 * tapped, on every tick of an open task (a row, the task itself, a subtask), never on an Undo.
 *
 * It follows the choice in the web app's settings (`celebration` in `/config.js`): nothing with "Nothing". The
 * critters and the pixel party are pictures of the web app; here they are confetti too. Nothing moves when the phone
 * has animations off ("Remove animations") or the app's own look says so. Its switch in Settings turns it off on this
 * phone alone.
 */
object CelebrateFeature : Feature {
    override val id = "celebrate"

    override val name: (@Composable () -> String) = { stringResource(R.string.nat_celebrate_switch) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_celebrate) }

    override val appLayer: (@Composable (lastTap: () -> Offset?) -> Unit) = { lastTap -> Celebration(lastTap) }
}

/** One burst that is on the screen: its pieces, and where it started. */
private class Burst(val id: Int, val pieces: List<Confetti.Piece>, val at: Offset)

@Composable
private fun Celebration(lastTap: () -> Offset?) {
    if (!LocalMotion.current) return
    val actions = LocalTaskActions.current
    val kind by LocalRepository.current.celebration.collectAsStateWithLifecycle(null)
    var bursts by remember { mutableStateOf(emptyList<Burst>()) }
    LaunchedEffect(actions, kind) {
        if (kind == Confetti.OFF) return@LaunchedEffect
        var n = 0
        actions.ticked.collect {
            // Without the place of the tap (a screen reader ticked it) there is nothing to burst from.
            val at = lastTap() ?: return@collect
            if (!ValueAnimator.areAnimatorsEnabled()) return@collect
            // A few at once at most: ticking fast does not fill the screen.
            bursts = (bursts + Burst(n++, Confetti.pieces(Random.Default), at)).takeLast(Confetti.MAX_BURSTS)
        }
    }
    for (burst in bursts) key(burst.id) {
        BurstView(burst) { bursts = bursts.filter { it.id != burst.id } }
    }
}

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
