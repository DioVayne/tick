package nl.detussenpartij.tick.feature.celebrate

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotateRad
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * The confetti of public/confetti.js, with its numbers: 40 pieces fly up and out from one point, turn, fall and fade
 * in the last moments. Sizes and speeds are those of the web app in dp. No screen, so the flight can be tested.
 */
internal object Confetti {
    const val PIECES = 40
    const val DURATION_MS = 1100f
    const val MAX_BURSTS = 3

    /** `celebration` in `/config.js` when the person chose "Nothing". */
    const val OFF = "off"

    /** dp per ms², down. */
    private const val GRAVITY = 0.0012f
    private const val FADE_MS = 300f

    val COLORS = listOf(Color(0xFF3D6CF2), Color(0xFFF85149), Color(0xFFFBBF24), Color(0xFF2DA44E), Color(0xFFA371F7), Color(0xFFFF7EB6))

    /**
     * One piece: its speed in dp per ms ([vx], [vy]; up is negative), its size in dp, how it lies at the start
     * ([turn], radians) and how fast it turns ([spin], radians per ms).
     */
    class Piece(val vx: Float, val vy: Float, val w: Float, val h: Float, val turn: Float, val spin: Float, val color: Color)

    fun pieces(random: Random): List<Piece> = List(PIECES) { i ->
        // Upwards, fanned out to both sides.
        val angle = -PI / 2 + (random.nextDouble() - 0.5) * 1.2 * PI
        val speed = 0.25 + random.nextDouble() * 0.35
        Piece(
            vx = (cos(angle) * speed).toFloat(),
            vy = (sin(angle) * speed).toFloat(),
            w = 5f + random.nextFloat() * 4f,
            h = 3f + random.nextFloat() * 3f,
            turn = (random.nextDouble() * PI).toFloat(),
            spin = ((random.nextDouble() - 0.5) * 0.02).toFloat(),
            color = COLORS[i % COLORS.size],
        )
    }

    /** Where a piece is [ms] after the burst, in dp from where it started. */
    fun place(piece: Piece, ms: Float): Offset = Offset(piece.vx * ms, piece.vy * ms + GRAVITY * ms * ms / 2f)

    /** How much of a piece is still to be seen: all of it, fading out over the last moments, nothing after. */
    fun alpha(ms: Float): Float = min(1f, (DURATION_MS - ms) / FADE_MS).coerceAtLeast(0f)

    /** Draws the burst that started at [at] (px) as it is after [ms]. */
    fun draw(scope: DrawScope, pieces: List<Piece>, at: Offset, ms: Float) = with(scope) {
        val alpha = alpha(ms)
        if (alpha <= 0f) return@with
        for (p in pieces) {
            val d = place(p, ms)
            val centre = Offset(at.x + d.x * density, at.y + d.y * density)
            val size = Size(p.w * density, p.h * density)
            rotateRad(p.turn + p.spin * ms, centre) {
                drawRect(p.color, topLeft = Offset(centre.x - size.width / 2, centre.y - size.height / 2), size = size, alpha = alpha)
            }
        }
    }
}
