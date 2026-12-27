package nl.detussenpartij.tick.feature.celebrate

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotateRad
import androidx.compose.ui.graphics.drawscope.withTransform
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random
import nl.detussenpartij.tick.core.sharing.TaskShare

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

    private val HEARTS = listOf(Color(0xFFF85149), Color(0xFFFF7EB6), Color(0xFFD1242F), Color(0xFFFF9BB3))

    /** A heart around (0, 0) that is 2 wide, as `heart` of the web app draws it. */
    private val HEART by lazy {
        Path().apply {
            moveTo(0f, 0.7f)
            cubicTo(-1.2f, -0.1f, -0.6f, -1.1f, 0f, -0.45f)
            cubicTo(0.6f, -1.1f, 1.2f, -0.1f, 0f, 0.7f)
            close()
        }
    }

    /** The two whose tasks get hearts, by their first names in the order of the alphabet (`COUPLE`). */
    private val COUPLE = listOf("dio", "sanne")

    /** Is a task with this [share] of exactly those two (`isCouple`)? Who did not accept yet does not count. */
    fun hearts(share: TaskShare?): Boolean {
        if (share == null) return false
        val names = listOf(share.owner.name) + share.members.filter { it.accepted }.map { it.name }
        return names.map { it.trim().split(BLANK)[0].lowercase(Locale.ROOT) }.sorted() == COUPLE
    }

    private val BLANK = Regex("\\s+")

    val COLORS = listOf(Color(0xFF3D6CF2), Color(0xFFF85149), Color(0xFFFBBF24), Color(0xFF2DA44E), Color(0xFFA371F7), Color(0xFFFF7EB6))

    /**
     * One piece: its speed in dp per ms ([vx], [vy]; up is negative), its size in dp, how it lies at the start
     * ([turn], radians) and how fast it turns ([spin], radians per ms). [heart]: how wide the heart is that it is, or 0.
     */
    class Piece(val vx: Float, val vy: Float, val w: Float, val h: Float, val turn: Float, val spin: Float, val color: Color, val heart: Float = 0f)

    /** A burst: strips in all colours, or [hearts] that hardly turn. */
    fun pieces(random: Random, hearts: Boolean = false): List<Piece> = List(PIECES) { i ->
        // Upwards, fanned out to both sides.
        val angle = -PI / 2 + (random.nextDouble() - 0.5) * 1.2 * PI
        val speed = 0.25 + random.nextDouble() * 0.35
        Piece(
            vx = (cos(angle) * speed).toFloat(),
            vy = (sin(angle) * speed).toFloat(),
            w = 5f + random.nextFloat() * 4f,
            h = 3f + random.nextFloat() * 3f,
            turn = (if (hearts) (random.nextDouble() - 0.5) * 0.6 else random.nextDouble() * PI).toFloat(),
            spin = ((random.nextDouble() - 0.5) * if (hearts) 0.004 else 0.02).toFloat(),
            color = if (hearts) HEARTS[i % HEARTS.size] else COLORS[i % COLORS.size],
            heart = if (hearts) 9f + random.nextFloat() * 7f else 0f,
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
            if (p.heart > 0f) {
                val half = p.heart / 2 * density
                withTransform({
                    translate(centre.x, centre.y)
                    rotateRad(p.turn + p.spin * ms, Offset.Zero)
                    scale(half, half, Offset.Zero)
                }) { drawPath(HEART, p.color, alpha = alpha) }
                continue
            }
            val size = Size(p.w * density, p.h * density)
            rotateRad(p.turn + p.spin * ms, centre) {
                drawRect(p.color, topLeft = Offset(centre.x - size.width / 2, centre.y - size.height / 2), size = size, alpha = alpha)
            }
        }
    }
}
