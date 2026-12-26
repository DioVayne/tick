package nl.detussenpartij.tick

import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import kotlin.math.PI
import kotlin.math.cos
import nl.detussenpartij.tick.core.design.Look
import nl.detussenpartij.tick.core.design.TickColors
import nl.detussenpartij.tick.core.design.TickPalette
import nl.detussenpartij.tick.core.design.TickPalettes
import nl.detussenpartij.tick.ui.TickApp

/**
 * How the windows of speaking tasks look (VoiceAdd): as the other windows of the app, in its colour theme, light or
 * dark (`.voice-dialog` in public/voicetasks.css). They stay plain Android dialogs, because Quick add has no Compose
 * and the recording hangs on their buttons; only what they draw with is here.
 *
 * @param context what the views are made with: light or dark as the window is, in the language of the app.
 * @param rem the size of ordinary text in sp (the text size of the app).
 */
internal class VoiceLook(val context: Context, private val palette: TickPalette, private val rem: Float) {
    private val dark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private val colors: TickColors = palette.colors(dark)
    private val metrics = context.resources.displayMetrics
    private val text = colors.text.toArgb()
    private val muted = colors.muted.toArgb()
    private val line = colors.line.toArgb()
    private val accent = colors.accent.toArgb()
    private val danger = colors.danger.toArgb()

    /** The corners of buttons and fields: rounder in Retro. */
    private val corner = palette.shapes.control.topStart.toPx(Size.Unspecified, Density(metrics.density))

    private fun dp(value: Int): Int = Math.round(value * metrics.density)

    // ---------- the window ----------

    /** A dialog called [title]; show it with [show]. */
    fun builder(title: Int): AlertDialog.Builder = AlertDialog.Builder(context, R.style.VoiceDialogTheme).setCustomTitle(
        label(context.getString(title), 1.0625f, text).apply {
            typeface = BOLD
            setPadding(dp(20), dp(20), dp(20), 0)
            isAccessibilityHeading = true
        },
    )

    /**
     * Shows [dialog], called [title] for a screen reader too: a card in the middle of the screen, with small buttons at
     * the right; Android puts them under each other when they do not fit. The one that goes on is filled, the others are
     * boxes with a line.
     */
    fun show(dialog: AlertDialog, title: Int) {
        dialog.setTitle(title)
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(box(colors.card.toArgb(), line, dp(12).toFloat()))
            setDimAmount(colors.scrim.alpha)
            setLayout(minOf(dp(480), metrics.widthPixels - 2 * dp(12)), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.findViewById<TextView>(android.R.id.message)?.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, rem)
            setTextColor(muted)
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.let { button(it, accent, colors.accentText.toArgb()) }
        for (which in listOf(DialogInterface.BUTTON_NEGATIVE, DialogInterface.BUTTON_NEUTRAL)) dialog.getButton(which)?.let { button(it, null, text) }
    }

    /** A button of the web app: a box 40 dp high, in room for a finger. [fill] null: only a line. */
    private fun button(button: Button, fill: Int?, ink: Int, border: Int = line, round: Float = corner, side: Int = 14) {
        val face = box(fill ?: Color.TRANSPARENT, if (fill == null) border else null, round)
        val mask = box(Color.WHITE, null, round)
        button.apply {
            background = InsetDrawable(RippleDrawable(ColorStateList.valueOf(ink and 0xFFFFFF or 0x33000000), face, mask), dp(4))
            stateListAnimator = null
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, rem * 0.875f)
            typeface = if (fill == null) MEDIUM else BOLD
            // What cannot be tapped yet is lighter.
            setTextColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()), intArrayOf(ink and 0xFFFFFF or (0x99 shl 24), ink)))
            letterSpacing = 0f
            minHeight = dp(48)
            minimumHeight = dp(48)
            minWidth = dp(48)
            minimumWidth = dp(48)
            setPadding(dp(side + 4), dp(8), dp(side + 4), dp(8))
        }
    }

    /** What throws something away: a plain box with red letters. */
    fun danger(button: Button) = button(button, null, danger)

    /** While recording: Done is a green pill and Cancel a red one with only a line (`.voice-done`, `.voice-cancel`). */
    fun recording(done: Button, cancel: Button) {
        val round = dp(20).toFloat()
        button(done, colors.ok.toArgb(), colors.bg.toArgb(), round = round, side = 20)
        button(cancel, null, danger, border = danger and 0xFFFFFF or (0x73 shl 24), round = round)
    }

    // ---------- what is in it ----------

    /** The middle of a dialog: its parts under each other; it scrolls when large text does not fit. */
    fun column(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipToPadding = false
        setPadding(dp(20), dp(8), dp(20), dp(8))
    }

    fun scrolling(column: LinearLayout): ScrollView = ScrollView(context).apply { addView(column) }

    /** Ordinary quiet text. */
    fun note(words: String): TextView = label(words, 1f, muted)

    /** Smaller quiet text, as wide as a line, [above] dp under what comes before it. */
    fun small(words: CharSequence, above: Int = 0): TextView = label(words, 0.8125f, muted).apply { setPadding(0, dp(above), 0, 0) }

    /** The red dot of a recording that runs ([beat]). */
    fun dot(): View = View(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(danger)
        }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** The time that runs, with [dot] in front of it. */
    fun clock(dot: View, clock: TextView): LinearLayout = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(4), 0, dp(12))
        addView(dot, LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(8) })
        addView(clock)
    }

    fun clockText(words: String): TextView = label(words, 1.25f, text).apply { fontFeatureSettings = "tnum" }

    /** "Heard: “…”" ([words]) with what was [heard] in italics. */
    fun heard(words: String, heard: String): TextView {
        val at = words.indexOf(heard)
        val shown = SpannableString(words)
        if (at >= 0) shown.setSpan(StyleSpan(Typeface.ITALIC), at, at + heard.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return small(shown).apply { setPadding(0, 0, 0, dp(12)) }
    }

    /** The hairline above each task. */
    fun rule(): View = View(context).apply {
        setBackgroundColor(line)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxOf(1, dp(1))).apply {
            topMargin = dp(4)
            bottomMargin = dp(4)
        }
    }

    /** A tick box and a field to type in, side by side; a subtask stands further in. */
    fun row(on: CheckBox, title: EditText, sub: Boolean): LinearLayout {
        on.buttonTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(accent, muted))
        title.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, rem * if (sub) 0.9375f else 1f)
            setTextColor(this@VoiceLook.text)
            if (!sub) typeface = BOLD
            background = field()
            minimumHeight = dp(48)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            highlightColor = accent and 0xFFFFFF or 0x40000000
            textCursorDrawable = GradientDrawable().apply {
                setColor(accent)
                setSize(dp(2), 0)
            }
        }
        return LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            // The square itself stands under the words above it; the room a finger has around it does not count.
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(if (sub) 20 else -8) }
            addView(on, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    /** When and in which list a task comes, under its title. */
    fun about(words: String): TextView = small(words).apply { setPadding(dp(40), 0, 0, dp(4)) }

    /** A field to type in: a box with a line, blue while the cursor is in it, in room for a finger. */
    private fun field(): Drawable {
        val fill = colors.bg.toArgb()
        val states = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), box(fill, accent, corner))
            addState(intArrayOf(), box(fill, line, corner))
        }
        // The padding of the text is its own: an InsetDrawable would put its inset in the place of it.
        return object : InsetDrawable(states, 0, dp(3), 0, dp(3)) {
            override fun getPadding(padding: Rect): Boolean = false
        }
    }

    private fun label(words: CharSequence, size: Float, color: Int): TextView = TextView(context).apply {
        text = words
        setTextSize(TypedValue.COMPLEX_UNIT_SP, rem * size)
        setTextColor(color)
    }

    private fun box(fill: Int, border: Int?, round: Float): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = round
        if (border != null) setStroke(maxOf(1, dp(1)), border)
    }

    companion object {
        private val BOLD: Typeface = Typeface.create(Typeface.DEFAULT, 600, false)
        private val MEDIUM: Typeface = Typeface.create(Typeface.DEFAULT, 500, false)

        /** For a window that does not draw with Compose (Quick add): the look the user chose for the app. */
        @JvmStatic
        fun of(window: Activity): VoiceLook {
            val chosen = (window.applicationContext as? TickApp)?.look?.look?.value ?: Look()
            return VoiceLook(window, TickPalettes.byId(chosen.palette), chosen.textSize.rem)
        }

        /**
         * How the red dot looks [ms] into the recording: once a second it fades and comes back (`voice-pulse`). Drawn
         * by the clock that runs anyway, so nothing keeps moving by itself; with the animations of the phone off it
         * stands still.
         */
        @JvmStatic
        fun beat(dot: View, ms: Long) {
            if (!ValueAnimator.areAnimatorsEnabled()) return
            val part = (1 + cos(2 * PI * (ms % SECOND) / SECOND)).toFloat() / 2
            dot.alpha = 0.3f + 0.7f * part
            dot.scaleX = 0.8f + 0.2f * part
            dot.scaleY = dot.scaleX
        }

        private const val SECOND = 1000L
    }
}
