package nl.detussenpartij.tick.feature.celebrate

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.geometry.Offset
import nl.detussenpartij.tick.core.settings.Celebration

/**
 * How a picture of the party moves and what a tick shows, with the numbers of the web app (public/celebrate.js, the
 * rules `.feest` and `feest-hop` in public/style.css, and the `style` inside a coin). No screen, so it can be tested.
 */
internal object PartyMotion {
    /** How long a tick waits for its picture; after that it is confetti (`WAIT_MS`). */
    const val WAIT_MS = 900L

    /** A picture stays this far inside the screen, in dp (`place`). */
    const val EDGE_DP = 4f

    /** What a tick shows. */
    sealed interface Plan {
        data object Nothing : Plan
        data object Burst : Plan

        /** A picture of [set]; [still]: it appears and goes without moving (the phone has animations off). */
        data class Picture(val set: PartySet, val still: Boolean) : Plan
    }

    /**
     * What a tick shows for the choice [kind] (`celebrate`): nothing for "Nothing"; with animations off ([calm]) no
     * confetti and no pixel animation, and a coin that stands still. [hearts]: whatever else is chosen, a burst.
     */
    fun plan(kind: Celebration, calm: Boolean, hearts: Boolean = false): Plan {
        if (kind == Celebration.OFF) return Plan.Nothing
        if (hearts) return if (calm) Plan.Nothing else Plan.Burst
        val set = PartySet.of(kind) ?: return if (calm) Plan.Nothing else Plan.Burst
        if (calm && set == PartySet.PIXEL) return Plan.Nothing
        return Plan.Picture(set, still = calm)
    }

    /** What is shown when the picture did not come in time, or cannot be read: confetti, unless nothing may move. */
    fun fallback(calm: Boolean): Plan = if (calm) Plan.Nothing else Plan.Burst

    /** A picture during its hop: how much of it is seen, how far it stands under its place (dp, up is negative) and how big it is. */
    class Hop(val alpha: Float, val dy: Float, val scale: Float)

    private class Key(val at: Float, val alpha: Float, val dy: Float, val scale: Float)

    // @keyframes feest-hop: in from below and small, a little bounce, up and away.
    private val HOP = listOf(
        Key(0f, 0f, 24f, 0.4f),
        Key(0.18f, 1f, -10f, 1.05f),
        Key(0.30f, 1f, -4f, 1f),
        Key(0.80f, 1f, -14f, 1f),
        Key(1f, 0f, -34f, 0.96f),
    )
    private val HOP_EASE = CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f)

    // @keyframes feest-still: only seen and gone.
    private val STILL = listOf(Key(0f, 0f, 0f, 1f), Key(0.15f, 1f, 0f, 1f), Key(0.80f, 1f, 0f, 1f), Key(1f, 0f, 0f, 1f))

    private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

    /** The picture at [fraction] (0 to 1) of its time. In CSS the easing counts between every two keyframes. */
    fun hop(fraction: Float, still: Boolean = false): Hop {
        val keys = if (still) STILL else HOP
        val f = fraction.coerceIn(0f, 1f)
        val i = (keys.indexOfLast { it.at <= f }).coerceIn(0, keys.size - 2)
        val from = keys[i]
        val to = keys[i + 1]
        val t = HOP_EASE.transform(((f - from.at) / (to.at - from.at)).coerceIn(0f, 1f))
        return Hop(mix(from.alpha, to.alpha, t), mix(from.dy, to.dy, t), mix(from.scale, to.scale, t))
    }

    /** The coin as it pops in (`#coin{animation:p .65s ease-out}`): its size, how it is turned (degrees) and how much is seen. */
    class Pop(val scale: Float, val degrees: Float, val alpha: Float)

    private const val POP_MS = 650f
    private const val POP_TOP = 0.65f
    private val EASE_OUT = CubicBezierEasing(0f, 0f, 0.58f, 1f)
    private val AT_REST = Pop(1f, 0f, 1f)

    /** The coin [ms] after it appeared; at rest after 0.65 s. */
    fun pop(ms: Float): Pop {
        if (ms >= POP_MS) return AT_REST
        val f = (ms / POP_MS).coerceAtLeast(0f)
        // The keyframe at 65% names no opacity: that one runs from the start to the end in one go.
        val alpha = EASE_OUT.transform(f)
        return if (f < POP_TOP) {
            val t = EASE_OUT.transform(f / POP_TOP)
            Pop(mix(0.2f, 1.08f, t), mix(-22f, 4f, t), alpha)
        } else {
            val t = EASE_OUT.transform((f - POP_TOP) / (1f - POP_TOP))
            Pop(mix(1.08f, 1f, t), mix(4f, 0f, t), alpha)
        }
    }

    /** A sparkle: how much is seen and how big it is. */
    class Twinkle(val alpha: Float, val scale: Float)

    private const val TWINKLE_MS = 2000f
    private const val TWINKLE_TOP = 0.45f
    private val EASE = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)

    /** The sparkle of the rhythm [phase] (`a`, `b` or `c`: each starts at another moment) [ms] after the coin appeared. */
    fun twinkle(ms: Float, phase: Char): Twinkle {
        val ahead = when (phase) {
            'b' -> 700f
            'c' -> 1300f
            else -> 0f
        }
        val f = ((ms.coerceAtLeast(0f) + ahead) % TWINKLE_MS) / TWINKLE_MS
        return if (f < TWINKLE_TOP) {
            val t = EASE.transform(f / TWINKLE_TOP)
            Twinkle(mix(0.12f, 1f, t), mix(0.3f, 1.1f, t))
        } else {
            val t = EASE.transform((f - TWINKLE_TOP) / (1f - TWINKLE_TOP))
            Twinkle(mix(1f, 0.12f, t), mix(1.1f, 0.3f, t))
        }
    }

    /**
     * The top left of a picture of [w] × [h] whose bottom middle stands on the tap [at], kept [edge] inside a screen
     * of [width] × [height] (`place`). All in px.
     */
    fun place(at: Offset, w: Float, h: Float, width: Float, height: Float, edge: Float): Offset = Offset(
        maxOf(edge, minOf(width - w - edge, at.x - w / 2f)),
        maxOf(edge, minOf(height - h - edge, at.y - h)),
    )
}
