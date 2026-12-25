package nl.detussenpartij.tick.feature.celebrate

import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.addPathNodes
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/*
 * Reading a critter coin (public/feest/diertjes/<name>.svg) without a library and without a web view.
 *
 * The 150 files are small drawings that all use the same few parts of SVG; this reader knows exactly those and
 * nothing else. Anything it does not know (another element, another attribute, a value it cannot read) makes the
 * whole file unreadable: the app then shows confetti instead of a drawing that may be wrong. CoinSvgTest reads every
 * file of the folder, so a new coin that needs more fails there and not on a phone.
 *
 * What a file is made of:
 * - `svg` with the fixed frame `viewBox="-150 -150 300 300"`: the middle of the coin is (0, 0);
 * - `style`: the same text in every file ([CoinSvg.STYLE]); what it says is built in here (the name on the banner is
 *   centred and heavy, the sparkle `#s` is pale yellow, the coin pops in and the sparkles twinkle);
 * - `defs` with the gold `linearGradient`, a `radialGradient` and the sparkle;
 * - `g id="coin"` with the drawing: `g`, `path`, `circle`, `ellipse`, `rect`, `text`, and `use` for a mirrored part;
 * - six sparkles: `g transform` with a `use href="#s"` of the class `a`, `b` or `c`.
 */

/** A 2 × 3 matrix as SVG writes it: x' = a·x + c·y + e, y' = b·x + d·y + f. */
internal class Affine(val a: Float, val b: Float, val c: Float, val d: Float, val e: Float, val f: Float) {
    /** First [inner], then this one: a `transform` on an element inside one that has this matrix. */
    fun then(inner: Affine): Affine = Affine(
        a * inner.a + c * inner.b,
        b * inner.a + d * inner.b,
        a * inner.c + c * inner.d,
        b * inner.c + d * inner.d,
        a * inner.e + c * inner.f + e,
        b * inner.e + d * inner.f + f,
    )

    /** Where the point ([x], [y]) lands. */
    fun map(x: Float, y: Float): Pair<Float, Float> = (a * x + c * y + e) to (b * x + d * y + f)

    companion object {
        val ID = Affine(1f, 0f, 0f, 1f, 0f, 0f)
        fun translate(x: Float, y: Float) = Affine(1f, 0f, 0f, 1f, x, y)
        fun scale(x: Float, y: Float) = Affine(x, 0f, 0f, y, 0f, 0f)
        fun rotate(degrees: Float): Affine {
            val r = degrees * PI / 180
            return Affine(cos(r).toFloat(), sin(r).toFloat(), -sin(r).toFloat(), cos(r).toFloat(), 0f, 0f)
        }
    }
}

/** What a shape is filled or lined with. A gradient runs over the box around the shape, as in the files. */
internal sealed interface CoinPaint {
    data object None : CoinPaint

    /** One colour, as `0xAARRGGBB`. */
    data class Solid(val argb: Int) : CoinPaint

    /** From ([x1], [y1]) to ([x2], [y2]) of the box around the shape (0 to 1). */
    data class Linear(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val stops: List<Pair<Float, Int>>) : CoinPaint

    /** Around ([cx], [cy]) of the box around the shape, [r] of its width far. Only on a circle. */
    data class Radial(val cx: Float, val cy: Float, val r: Float, val stops: List<Pair<Float, Int>>) : CoinPaint
}

/** The outline of a shape, in the units of the file. */
internal sealed interface CoinForm {
    class Outline(val nodes: List<PathNode>) : CoinForm
    class Circle(val cx: Float, val cy: Float, val r: Float) : CoinForm
    class Oval(val cx: Float, val cy: Float, val rx: Float, val ry: Float) : CoinForm
    class Box(val x: Float, val y: Float, val width: Float, val height: Float, val corner: Float) : CoinForm

    /** The name on the banner: centred on x = 0, its baseline at [y], heavy. */
    class Label(val text: String, val y: Float, val size: Float, val spacing: Float) : CoinForm
}

/** One shape, with everything it inherited worked out: where it stands ([matrix]) and how it is painted. */
internal class CoinShape(
    val form: CoinForm,
    val matrix: Affine,
    val fill: CoinPaint,
    val stroke: CoinPaint,
    val strokeWidth: Float,
    val roundCap: Boolean,
    val roundJoin: Boolean,
    val dash: List<Float>?,
)

/** A sparkle next to the coin: it twinkles in the rhythm of its [phase] (`a`, `b` or `c`), around its own middle. */
internal class CoinStar(val phase: Char, val matrix: Affine, val shapes: List<CoinShape>)

/** A coin as it was read: the drawing itself, back to front, and the sparkles around it. */
internal class CoinArt(val coin: List<CoinShape>, val stars: List<CoinStar>)

internal object CoinSvg {
    /** The frame every coin is drawn in: 300 wide and high, the middle at (0, 0). */
    const val SIZE = 300f

    /** A file is a few kB; one much longer is not a coin. */
    const val MAX_CHARS = 64_000

    /** The `style` of every file. What it means is built into the reader and the drawing; another text is not read. */
    const val STYLE = "text{font:900 23px 'Segoe UI',sans-serif;text-anchor:middle}#s{fill:#fffddd}.a,.b,.c{animation:t 2s infinite}" +
        ".b{animation-delay:-.7s}.c{animation-delay:-1.3s}@keyframes t{0%,100%{opacity:.12;transform:scale(.3)}45%{opacity:1;transform:scale(1.1)}}" +
        "#coin{animation:p .65s ease-out}@keyframes p{0%{transform:scale(.2) rotate(-22deg);opacity:0}65%{transform:scale(1.08) rotate(4deg)}}" +
        "@media(prefers-reduced-motion:reduce){*{animation:none!important}}"

    /** The colour `#s{fill:#fffddd}` gives the sparkle. */
    private const val SPARKLE = 0xFFFFFDDD.toInt()

    /** The coin in [text], or null when anything in it is outside what this reader knows. */
    fun read(text: String): CoinArt? = try {
        if (text.length > MAX_CHARS) null else Reader(parse(text.trim())).art()
    } catch (_: Unreadable) {
        null
    } catch (_: RuntimeException) {
        // A number that is none, a path the parser refuses: not a coin.
        null
    }

    private class Unreadable : Exception()

    private fun no(): Nothing = throw Unreadable()

    // ---------- the text as elements ----------

    private class El(val name: String, val attrs: Map<String, String>, val kids: List<El>, val text: String)

    private const val MAX_ELEMENTS = 600
    private const val MAX_DEPTH = 12

    /** The elements that may hold text of their own; everywhere else text between the tags is not allowed. */
    private val WITH_TEXT = setOf("style", "text")

    private val NAME = Regex("[A-Za-z][A-Za-z0-9-]*")

    private fun parse(text: String): El {
        // No entities, no comments, no processing instructions, no doctype: the files have none.
        if ('&' in text || "<!" in text || "<?" in text) no()
        var at = 0
        var count = 0

        fun element(depth: Int): El {
            if (depth > MAX_DEPTH || ++count > MAX_ELEMENTS) no()
            if (text.getOrNull(at) != '<') no()
            at++
            val name = NAME.matchAt(text, at)?.value ?: no()
            at += name.length
            val attrs = LinkedHashMap<String, String>()
            while (true) {
                when (text.getOrNull(at)) {
                    ' ' -> {
                        at++
                        val key = NAME.matchAt(text, at)?.value ?: no()
                        at += key.length
                        if (text.getOrNull(at) != '=' || text.getOrNull(at + 1) != '"') no()
                        val end = text.indexOf('"', at + 2)
                        if (end < 0) no()
                        val value = text.substring(at + 2, end)
                        if ('<' in value || attrs.put(key, value) != null) no()
                        at = end + 1
                    }
                    '/' -> {
                        if (text.getOrNull(at + 1) != '>') no()
                        at += 2
                        return El(name, attrs, emptyList(), "")
                    }
                    '>' -> {
                        at++
                        break
                    }
                    else -> no()
                }
            }
            val kids = ArrayList<El>()
            val own = StringBuilder()
            while (true) {
                val next = text.indexOf('<', at)
                if (next < 0) no()
                own.append(text, at, next)
                at = next
                if (text.startsWith("</", at)) {
                    if (!text.startsWith("</$name>", at)) no()
                    at += name.length + 3
                    break
                }
                kids += element(depth + 1)
            }
            val said = own.toString()
            if (name in WITH_TEXT) {
                if (kids.isNotEmpty()) no()
            } else if (said.isNotBlank()) {
                no()
            }
            return El(name, attrs, kids, said)
        }

        val root = element(0)
        if (at != text.length) no()
        return root
    }

    // ---------- what the elements mean ----------

    /** What a shape inherits from the groups it is in. The start is what SVG says: filled black, no line. */
    private data class Look(
        val fill: CoinPaint = CoinPaint.Solid(0xFF000000.toInt()),
        val stroke: CoinPaint = CoinPaint.None,
        val width: Float = 1f,
        val roundCap: Boolean = false,
        val roundJoin: Boolean = false,
    )

    private val NUMBER = Regex("-?(\\d+\\.?\\d*|\\.\\d+)")
    private val HEX = Regex("#([0-9a-fA-F]{3}|[0-9a-fA-F]{6})")
    private val TRANSFORM = Regex("(translate|scale|rotate)\\(([^()]*)\\)")
    private val LABEL_STYLE = Regex("font-size:(\\d+(?:\\.\\d+)?)px;letter-spacing:(\\d+(?:\\.\\d+)?)px")
    private val LABEL = Regex("[A-Za-z0-9 ]{1,16}")

    private val PAINT = setOf("fill", "stroke", "stroke-width", "stroke-linecap", "stroke-linejoin")
    private val ALLOWED = mapOf(
        "svg" to setOf("xmlns", "width", "height", "viewBox"),
        "style" to emptySet(),
        "defs" to emptySet(),
        "linearGradient" to setOf("id", "x2", "y2"),
        "radialGradient" to setOf("id", "cy", "r"),
        "stop" to setOf("stop-color", "offset"),
        "g" to PAINT + setOf("id", "transform"),
        "path" to PAINT + setOf("id", "transform", "d"),
        "circle" to PAINT + setOf("id", "transform", "cx", "cy", "r", "stroke-dasharray"),
        "ellipse" to PAINT + setOf("id", "transform", "cx", "cy", "rx", "ry"),
        "rect" to PAINT + setOf("id", "transform", "x", "y", "width", "height", "rx"),
        "use" to setOf("href", "transform", "class"),
        "text" to setOf("y", "fill", "style"),
    )

    private fun number(text: String?): Float = text?.takeIf { NUMBER.matches(it) }?.toFloat() ?: no()

    private fun numbers(text: String): List<Float> = text.trim().split(Regex("[ ,]+")).map { number(it) }

    private fun colour(text: String): Int {
        val hex = HEX.matchEntire(text)?.groupValues?.get(1) ?: no()
        val six = if (hex.length == 3) hex.map { "$it$it" }.joinToString("") else hex
        return (0xFF000000 or six.toLong(16)).toInt()
    }

    private fun transform(text: String?): Affine {
        if (text == null) return Affine.ID
        var rest = text.trim()
        var all = Affine.ID
        while (rest.isNotEmpty()) {
            val m = TRANSFORM.matchAt(rest, 0) ?: no()
            val n = numbers(m.groupValues[2])
            val one = when (m.groupValues[1]) {
                "translate" -> if (n.size == 2) Affine.translate(n[0], n[1]) else if (n.size == 1) Affine.translate(n[0], 0f) else no()
                "scale" -> if (n.size == 2) Affine.scale(n[0], n[1]) else if (n.size == 1) Affine.scale(n[0], n[0]) else no()
                else -> if (n.size == 1) Affine.rotate(n[0]) else no()
            }
            all = all.then(one)
            rest = rest.substring(m.value.length).trimStart()
        }
        return all
    }

    private class Reader(private val root: El) {
        private val byId = HashMap<String, El>()
        private val gradients = HashMap<String, CoinPaint>()

        fun art(): CoinArt {
            check(root)
            if (root.name != "svg" || root.attrs["viewBox"] != "-150 -150 300 300") no()
            index(root)
            var coin: List<CoinShape>? = null
            val stars = ArrayList<CoinStar>()
            var styled = false
            for (el in root.kids) {
                when {
                    el.name == "style" -> if (el.text == STYLE && !styled) styled = true else no()
                    el.name == "defs" -> for (def in el.kids) define(def)
                    el.name == "g" && el.attrs["id"] == "coin" -> {
                        // The coin itself is moved by its animation, never by a transform of its own.
                        if (coin != null || "transform" in el.attrs) no()
                        coin = ArrayList<CoinShape>().also { group(el, Affine.ID, Look(), it, depth = 0) }
                    }
                    el.name == "g" -> stars += star(el)
                    else -> no()
                }
            }
            if (!styled) no()
            return CoinArt(coin?.takeIf { it.isNotEmpty() } ?: no(), stars)
        }

        /** Every element and attribute is one the reader knows. */
        private fun check(el: El) {
            val allowed = ALLOWED[el.name] ?: no()
            if (!allowed.containsAll(el.attrs.keys)) no()
            el.kids.forEach(::check)
        }

        private fun index(el: El) {
            el.attrs["id"]?.let { if (byId.put(it, el) != null) no() }
            el.kids.forEach(::index)
        }

        private fun define(el: El) {
            when (el.name) {
                "linearGradient" -> gradients[el.attrs["id"] ?: no()] =
                    CoinPaint.Linear(0f, 0f, number(el.attrs["x2"] ?: "1"), number(el.attrs["y2"] ?: "0"), stops(el))
                "radialGradient" -> gradients[el.attrs["id"] ?: no()] =
                    CoinPaint.Radial(0.5f, number(el.attrs["cy"] ?: ".5"), number(el.attrs["r"] ?: ".5"), stops(el))
                // A part that is only drawn where a `use` names it.
                "path", "g" -> if (el.attrs["id"] == null) no()
                else -> no()
            }
        }

        private fun stops(el: El): List<Pair<Float, Int>> {
            val stops = el.kids.map { stop ->
                if (stop.name != "stop") no()
                number(stop.attrs["offset"] ?: "0") to colour(stop.attrs["stop-color"] ?: no())
            }
            if (stops.size < 2 || stops.zipWithNext().any { (a, b) -> b.first < a.first } || stops.any { it.first !in 0f..1f }) no()
            return stops
        }

        /** `<g transform="…"><use href="#s" class="a"/></g>`: a sparkle. */
        private fun star(el: El): CoinStar {
            val use = el.kids.singleOrNull()?.takeIf { it.name == "use" } ?: no()
            if ((el.attrs.keys - "transform").isNotEmpty() || "transform" in use.attrs) no()
            val phase = use.attrs["class"]?.singleOrNull()?.takeIf { it in "abc" } ?: no()
            val shapes = ArrayList<CoinShape>()
            shape(target(use), Affine.ID, Look(), shapes, depth = 1)
            return CoinStar(phase, transform(el.attrs["transform"]), shapes)
        }

        private fun target(use: El): El = byId[(use.attrs["href"] ?: no()).removePrefix("#").takeIf { "#$it" == use.attrs["href"] } ?: no()] ?: no()

        private fun look(el: El, from: Look): Look {
            var look = from
            el.attrs["fill"]?.let { look = look.copy(fill = paint(it) ?: look.fill) }
            el.attrs["stroke"]?.let { look = look.copy(stroke = if (it == "none") CoinPaint.None else CoinPaint.Solid(colour(it))) }
            el.attrs["stroke-width"]?.let { look = look.copy(width = number(it)) }
            el.attrs["stroke-linecap"]?.let { look = look.copy(roundCap = cap(it, "butt")) }
            el.attrs["stroke-linejoin"]?.let { look = look.copy(roundJoin = cap(it, "miter")) }
            // The style sheet of the files beats what the element says itself.
            if (el.attrs["id"] == "s") look = look.copy(fill = CoinPaint.Solid(SPARKLE))
            return look
        }

        private fun cap(value: String, plain: String): Boolean = when (value) {
            "round" -> true
            plain -> false
            else -> no()
        }

        /** A fill as the files write it; null for `#none`, which is no colour to a browser: the shape keeps what it inherited. */
        private fun paint(value: String): CoinPaint? = when {
            value == "none" -> CoinPaint.None
            value == "#none" -> null
            value == "white" -> CoinPaint.Solid(0xFFFFFFFF.toInt())
            value.startsWith("url(#") && value.endsWith(")") -> gradients[value.substring(5, value.length - 1)] ?: no()
            else -> CoinPaint.Solid(colour(value))
        }

        private fun group(el: El, matrix: Affine, look: Look, out: MutableList<CoinShape>, depth: Int) {
            val inner = matrix.then(transform(el.attrs["transform"]))
            val own = look(el, look)
            for (kid in el.kids) shape(kid, inner, own, out, depth + 1)
        }

        private fun shape(el: El, matrix: Affine, from: Look, out: MutableList<CoinShape>, depth: Int) {
            if (depth > MAX_DEPTH || out.size > MAX_ELEMENTS) no()
            when (el.name) {
                "g" -> return group(el, matrix, from, out, depth)
                // A part once more, moved or mirrored. It looks as it would where the `use` stands.
                "use" -> {
                    if ("class" in el.attrs) no()
                    return shape(target(el), matrix.then(transform(el.attrs["transform"])), from, out, depth + 1)
                }
            }
            val look = look(el, from)
            val a = el.attrs
            val form: CoinForm = when (el.name) {
                "path" -> CoinForm.Outline(outline(a["d"] ?: no()))
                "circle" -> CoinForm.Circle(number(a["cx"] ?: "0"), number(a["cy"] ?: "0"), number(a["r"]).also { if (it <= 0f) no() })
                "ellipse" -> CoinForm.Oval(number(a["cx"] ?: "0"), number(a["cy"] ?: "0"), number(a["rx"]), number(a["ry"]))
                "rect" -> CoinForm.Box(number(a["x"] ?: "0"), number(a["y"] ?: "0"), number(a["width"]), number(a["height"]), number(a["rx"] ?: "0"))
                "text" -> {
                    val style = LABEL_STYLE.matchEntire(a["style"] ?: no()) ?: no()
                    if (!LABEL.matches(el.text)) no()
                    CoinForm.Label(el.text, number(a["y"] ?: "0"), style.groupValues[1].toFloat(), style.groupValues[2].toFloat())
                }
                else -> no()
            }
            // A round gradient is only measured on a circle, where the box around the shape is a square.
            if (look.fill is CoinPaint.Radial && form !is CoinForm.Circle) no()
            if (form is CoinForm.Label && look.fill !is CoinPaint.Solid) no()
            val dash = a["stroke-dasharray"]?.let { numbers(it).also { d -> if (d.size != 2 || d.any { n -> n <= 0f }) no() } }
            out += CoinShape(form, matrix.then(transform(a["transform"])), look.fill, look.stroke, look.width, look.roundCap, look.roundJoin, dash)
        }

        /** The commands of a path: only the ones the files use, starting with a move. */
        private fun outline(d: String): List<PathNode> {
            val nodes = addPathNodes(d)
            if (nodes.firstOrNull() !is PathNode.MoveTo) no()
            for (node in nodes) {
                when (node) {
                    is PathNode.MoveTo, is PathNode.LineTo, is PathNode.QuadTo, is PathNode.CurveTo, is PathNode.ReflectiveCurveTo,
                    is PathNode.HorizontalTo, is PathNode.RelativeHorizontalTo, is PathNode.VerticalTo, is PathNode.RelativeVerticalTo,
                    PathNode.Close,
                    -> Unit
                    else -> no()
                }
            }
            return nodes
        }
    }
}
