package nl.detussenpartij.tick.feature.celebrate

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.PathParser

/**
 * A coin that was read ([CoinSvg]) made ready to draw: its outlines as paths, its colours as brushes. Drawn with the
 * drawing of Compose, in the frame of the file (300 × 300, the middle at 0, 0) scaled to the size it gets.
 */
internal class CoinPicture(art: CoinArt) {
    private class Ready(
        val form: CoinForm,
        val matrix: Matrix,
        val path: Path?,
        val fill: Brush?,
        val line: Brush?,
        val stroke: Stroke?,
        val text: Paint?,
    )

    private val coin = art.coin.map(::ready)
    private val stars = art.stars.map { star -> Triple(star.phase, matrix(star.matrix), star.shapes.map(::ready)) }

    /** The round of the coin itself, for the shadow under it: the biggest circle around the middle, in units of the file. */
    private val radius = art.coin.mapNotNull { shape ->
        (shape.form as? CoinForm.Circle)?.takeIf { it.cx == 0f && it.cy == 0f && shape.matrix.b == 0f && shape.matrix.e == 0f && shape.matrix.f == 0f }?.let { it.r * shape.matrix.a }
    }.maxOrNull() ?: 0f

    private val shadow: Brush? = radius.takeIf { it > 0f }?.let { r ->
        val outer = r + SHADOW_BLUR
        Brush.radialGradient(
            0f to Color.Black.copy(alpha = SHADOW_ALPHA),
            ((r - SHADOW_BLUR) / outer).coerceIn(0f, 1f) to Color.Black.copy(alpha = SHADOW_ALPHA),
            1f to Color.Transparent,
            center = Offset(0f, SHADOW_DOWN),
            radius = outer,
        )
    }

    private fun matrix(m: Affine) = Matrix().also {
        it.values[Matrix.ScaleX] = m.a
        it.values[Matrix.SkewY] = m.b
        it.values[Matrix.SkewX] = m.c
        it.values[Matrix.ScaleY] = m.d
        it.values[Matrix.TranslateX] = m.e
        it.values[Matrix.TranslateY] = m.f
    }

    private fun ready(shape: CoinShape): Ready {
        val form = shape.form
        val path = (form as? CoinForm.Outline)?.let { PathParser().addPathNodes(it.nodes).toPath() }
        val box = when (form) {
            is CoinForm.Outline -> path?.getBounds() ?: Rect.Zero
            is CoinForm.Circle -> Rect(form.cx - form.r, form.cy - form.r, form.cx + form.r, form.cy + form.r)
            is CoinForm.Oval -> Rect(form.cx - form.rx, form.cy - form.ry, form.cx + form.rx, form.cy + form.ry)
            is CoinForm.Box -> Rect(form.x, form.y, form.x + form.width, form.y + form.height)
            is CoinForm.Label -> Rect.Zero
        }
        val text = (form as? CoinForm.Label)?.let { label ->
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                // `font: 900 … sans-serif; text-anchor: middle`, with the size and the room between letters of this name.
                typeface = Typeface.create(Typeface.SANS_SERIF, 900, false)
                textAlign = Paint.Align.CENTER
                textSize = label.size
                letterSpacing = label.spacing / label.size
                color = (shape.fill as? CoinPaint.Solid)?.argb ?: 0
            }
        }
        val stroke = if (shape.stroke == CoinPaint.None || shape.strokeWidth <= 0f) null else Stroke(
            width = shape.strokeWidth,
            cap = if (shape.roundCap) StrokeCap.Round else StrokeCap.Butt,
            join = if (shape.roundJoin) StrokeJoin.Round else StrokeJoin.Miter,
            pathEffect = shape.dash?.let { PathEffect.dashPathEffect(it.toFloatArray()) },
        )
        return Ready(form, matrix(shape.matrix), path, brush(shape.fill, box), if (stroke == null) null else brush(shape.stroke, box), stroke, text)
    }

    /** A paint as a brush; a gradient runs over [box], the box around the shape. */
    private fun brush(paint: CoinPaint, box: Rect): Brush? = when (paint) {
        CoinPaint.None -> null
        is CoinPaint.Solid -> SolidColor(Color(paint.argb))
        is CoinPaint.Linear -> Brush.linearGradient(
            *paint.stops.map { (at, argb) -> at to Color(argb) }.toTypedArray(),
            start = Offset(box.left + paint.x1 * box.width, box.top + paint.y1 * box.height),
            end = Offset(box.left + paint.x2 * box.width, box.top + paint.y2 * box.height),
        )
        is CoinPaint.Radial -> Brush.radialGradient(
            *paint.stops.map { (at, argb) -> at to Color(argb) }.toTypedArray(),
            center = Offset(box.left + paint.cx * box.width, box.top + paint.cy * box.height),
            radius = paint.r * box.width,
        )
    }

    /**
     * Draws the coin over the whole of [scope]. [ms]: how long it has been there, for its pop and its sparkles;
     * null: at rest (nothing moves).
     */
    fun draw(scope: DrawScope, ms: Float?) = with(scope) {
        val pop = ms?.let(PartyMotion::pop)
        withTransform({
            translate(size.width / 2f, size.height / 2f)
            scale(size.width / CoinSvg.SIZE, size.height / CoinSvg.SIZE, Offset.Zero)
        }) {
            withTransform({
                if (pop != null) {
                    scale(pop.scale, pop.scale, Offset.Zero)
                    rotate(pop.degrees, Offset.Zero)
                }
            }) {
                val alpha = pop?.alpha ?: 1f
                if (alpha < 1f) {
                    // The coin fades in as one thing: its parts lie over each other.
                    val half = CoinSvg.SIZE
                    drawIntoCanvas { canvas ->
                        canvas.saveLayer(Rect(-half, -half, half, half), androidx.compose.ui.graphics.Paint().also { it.alpha = alpha })
                        coin()
                        canvas.restore()
                    }
                } else {
                    coin()
                }
            }
            for ((phase, matrix, shapes) in stars) {
                val twinkle = ms?.let { PartyMotion.twinkle(it, phase) }
                withTransform({
                    transform(matrix)
                    if (twinkle != null) scale(twinkle.scale, twinkle.scale, Offset.Zero)
                }) {
                    for (shape in shapes) paint(shape, twinkle?.alpha ?: 1f)
                }
            }
        }
    }

    private fun DrawScope.coin() {
        // `filter: drop-shadow(0 6px 10px rgb(0 0 0 / .25))` of the web app, as a soft round under the coin.
        shadow?.let { drawCircle(it, radius + SHADOW_BLUR, Offset(0f, SHADOW_DOWN)) }
        for (shape in coin) paint(shape, 1f)
    }

    private fun DrawScope.paint(ready: Ready, alpha: Float) = withTransform({ transform(ready.matrix) }) {
        when (val form = ready.form) {
            is CoinForm.Outline -> {
                val path = ready.path ?: return@withTransform
                ready.fill?.let { drawPath(path, it, alpha) }
                if (ready.line != null && ready.stroke != null) drawPath(path, ready.line, alpha, ready.stroke)
            }
            is CoinForm.Circle -> {
                val centre = Offset(form.cx, form.cy)
                ready.fill?.let { drawCircle(it, form.r, centre, alpha) }
                if (ready.line != null && ready.stroke != null) drawCircle(ready.line, form.r, centre, alpha, ready.stroke)
            }
            is CoinForm.Oval -> {
                val topLeft = Offset(form.cx - form.rx, form.cy - form.ry)
                val size = Size(form.rx * 2f, form.ry * 2f)
                ready.fill?.let { drawOval(it, topLeft, size, alpha) }
                if (ready.line != null && ready.stroke != null) drawOval(ready.line, topLeft, size, alpha, ready.stroke)
            }
            is CoinForm.Box -> {
                val topLeft = Offset(form.x, form.y)
                val size = Size(form.width, form.height)
                val corner = CornerRadius(minOf(form.corner, form.width / 2f), minOf(form.corner, form.height / 2f))
                ready.fill?.let { drawRoundRect(it, topLeft, size, corner, alpha) }
                if (ready.line != null && ready.stroke != null) drawRoundRect(ready.line, topLeft, size, corner, alpha, ready.stroke)
            }
            is CoinForm.Label -> ready.text?.let { paint -> drawIntoCanvas { it.nativeCanvas.drawText(form.text, 0f, form.y, paint) } }
        }
    }

    private companion object {
        // 1 px of the web app's 104 px coin is 300 / 104 units of the file.
        const val PX = CoinSvg.SIZE / 104f
        const val SHADOW_DOWN = 6f * PX
        const val SHADOW_BLUR = 10f * PX
        const val SHADOW_ALPHA = 0.25f
    }
}
