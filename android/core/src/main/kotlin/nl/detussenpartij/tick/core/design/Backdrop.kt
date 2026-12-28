package nl.detussenpartij.tick.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.roundToInt

/*
 * The background photo of the account (`html[data-bg]` in public/style.css): the photo lies still behind the app, and
 * the surfaces on it let a little of it through. Everything that looks different with a photo is in this file; without
 * one each of these is what the app always drew.
 */

/** There is a photo behind the app. [image] is null while the phone is still reading it: everything has its place already. */
@Immutable
class Backdrop(val image: ImageBitmap?)

/** The photo behind the screens; null (the usual thing) for none, and on the screens before somebody is logged in. */
val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/** How much of its colour a surface on the photo keeps (`color-mix(… 93%, transparent)`): grey text on it stays readable on any photo. */
private const val SURFACE = 0.93f

/** The bar at the top keeps more: the list goes under it (`#topbar` on a phone). */
private const val BAR = 0.96f

/** The dark layer over the photo in the dark (`--bg-veil`), so a light photo does not shine through the surfaces. */
private val VEIL = Color.Black.copy(alpha = 0.45f)

/** The photo beside the card with the screen: `max-width: calc(100% - 24px)`. */
val PHOTO_EDGE = 12.dp
private val ROUND = 18.dp

/** [color] as the bar at the top; without a photo [color] itself. */
@Composable @ReadOnlyComposable
fun barOnPhoto(color: Color): Color = if (LocalBackdrop.current == null) color else color.copy(alpha = BAR)

/** What a screen paints behind itself: the page, or nothing where it lies in the card on the photo ([photoCard]) that has the colour already. */
val TickTheme.page: Color
    @Composable @ReadOnlyComposable get() = if (LocalBackdrop.current == null) colors.bg else Color.Transparent

/** The bottom of the app: the page, and the photo over it. It is drawn once, not with every frame of a list that scrolls over it. */
@Composable
fun Modifier.backdrop(): Modifier {
    val photo = LocalBackdrop.current
    val colors = TickTheme.colors
    return if (photo?.image == null) background(colors.bg) else drawBehind { photo(photo.image, colors) }
}

/**
 * The card a screen lies in, with the photo beside it (`#main`). Its foot goes under the bar at the bottom, so only the
 * top is round; where there is no such bar (a wide screen) it is [loose], with the photo under it as well.
 */
@Composable
fun Modifier.photoCard(loose: Boolean = false): Modifier {
    if (LocalBackdrop.current == null) return this
    if (loose) return padding(start = PHOTO_EDGE, end = PHOTO_EDGE, bottom = PHOTO_EDGE).clip(RoundedCornerShape(ROUND)).background(TickTheme.colors.bg.copy(alpha = SURFACE))
    val shape = RoundedCornerShape(topStart = CornerSize(ROUND), topEnd = CornerSize(ROUND), bottomEnd = CornerSize(0), bottomStart = CornerSize(0))
    return padding(horizontal = PHOTO_EDGE).clip(shape).background(TickTheme.colors.bg.copy(alpha = SURFACE))
}

/** What a panel that lies over a list paints behind itself (`#detail`): [color], and the page with a photo. Never see-through: the web app blurs what is under it, here its text would shine through. */
@Composable @ReadOnlyComposable
fun panelOnPhoto(color: Color): Color = if (LocalBackdrop.current == null) color else TickTheme.colors.bg

/** The third column of a wide window (`#detail` from 1024 px): [color], and with a photo the page, a little see-through: nothing lies under it but the photo. */
@Composable @ReadOnlyComposable
fun columnOnPhoto(color: Color): Color = if (LocalBackdrop.current == null) color else TickTheme.colors.bg.copy(alpha = SURFACE)

/** The name of the screen in the top bar (`#title`): on a round surface of its own. */
@Composable @ReadOnlyComposable
fun Modifier.titleOnPhoto(): Modifier =
    if (LocalBackdrop.current == null) this else wrapContentWidth(Alignment.Start).clip(RoundedCornerShape(ROUND)).background(TickTheme.colors.bg.copy(alpha = SURFACE)).padding(horizontal = 14.dp, vertical = 3.dp)

/** The menu that stands beside the screen (`#side` from 1024 px): [color], a little see-through. The drawer lies over a list and is not. */
@Composable @ReadOnlyComposable
fun sideOnPhoto(color: Color): Color = if (LocalBackdrop.current == null) color else color.copy(alpha = SURFACE)

/** A button in the top bar without a square of its own (☰, the way back; `#btn-menu`): a round surface on the photo. */
@Composable @ReadOnlyComposable
fun Modifier.buttonOnPhoto(): Modifier =
    if (LocalBackdrop.current == null) this else clip(RoundedCornerShape(ROUND)).background(TickTheme.colors.bg.copy(alpha = SURFACE))

/** A heading that stands on the page by itself (`.set-group-h`): a round label on the photo. */
@Composable @ReadOnlyComposable
fun Modifier.headingOnPhoto(shape: Shape = RoundedCornerShape(percent = 50)): Modifier =
    if (LocalBackdrop.current == null) this else clip(shape).background(TickTheme.colors.bg.copy(alpha = SURFACE)).padding(horizontal = 10.dp, vertical = 2.dp)

/** The line about the connection at the foot of the top bar (`.net`): a small surface of its own on the photo. */
@Composable @ReadOnlyComposable
fun Modifier.lineOnPhoto(): Modifier =
    if (LocalBackdrop.current == null) this else background(TickTheme.colors.bg.copy(alpha = SURFACE), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp)

/** `background: var(--bg) url(…) center / cover`, with the veil of the dark. */
private fun DrawScope.photo(image: ImageBitmap, colors: TickColors) {
    drawRect(colors.bg)
    val by = max(size.width / image.width, size.height / image.height)
    val wide = IntSize((image.width * by).roundToInt(), (image.height * by).roundToInt())
    drawImage(image, dstOffset = IntOffset(((size.width - wide.width) / 2).roundToInt(), ((size.height - wide.height) / 2).roundToInt()), dstSize = wide)
    if (colors.isDark) drawRect(VEIL)
}
