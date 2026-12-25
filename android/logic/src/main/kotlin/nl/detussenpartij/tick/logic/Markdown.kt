package nl.detussenpartij.tick.logic

/**
 * The small markdown of a task description: a port of the parser in public/markdown.js (`parseMarkdown`,
 * `toggleTask`, `plainText`, `countTasks`, `safeHref`). The JavaScript also builds the page from the tree
 * (`renderMarkdown`); that part is not here: the app draws [Block]s and [Inline]s itself.
 *
 * What it knows: headings (`#` to `###`), paragraphs that keep their line breaks, lists with `-`, `*`, `+` or `1.`
 * and one level of items under an item, checklists (`- [ ]`, `- [x]`), quotes (`>`), code blocks between fences,
 * a line (`---`, `***`), and in a line bold, italic, strike-through, code, `[links](https://…)` and bare links.
 * Anything else, HTML included, stays text.
 *
 * The line number of a checklist item ([Task.line]) is its line in the text as it was given, so that [toggleTask]
 * can tick exactly that line and leave every other byte alone.
 *
 * Copied from the JavaScript on purpose:
 * - A line with a lone carriage return (or U+2028, U+2029) in or after it is never a heading or a list item, because
 *   `.` does not match those in a JavaScript regular expression. The line becomes a paragraph.
 * - `_` only opens italics when no letter or digit stands before it, and "letter" is asked of one half of a
 *   character outside the first 65 536, which is never a letter: `𝐀_x_` is italic, `a_x_` is not.
 * - [toggleTask] is more lenient than the parser: any white space may stand before the item, and `- [x]text` (no
 *   space after the box) toggles although the parser sees no checklist item there.
 */
object Markdown {
    /** A piece of a line. */
    sealed interface Inline {
        /** Plain text (`t: 'text'`). */
        data class Text(val text: String) : Inline

        /** Code between backticks (`t: 'code'`): shown as it is. */
        data class Code(val text: String) : Inline

        /** `**bold**` (`t: 'b'`). */
        data class Bold(val children: List<Inline>) : Inline

        /** `*italic*` or `_italic_` (`t: 'i'`). */
        data class Italic(val children: List<Inline>) : Inline

        /** `~~struck~~` (`t: 's'`). */
        data class Strike(val children: List<Inline>) : Inline

        /** A link (`t: 'a'`); [href] passed [safeHref]. There are no links inside a link. */
        data class Link(val href: String, val children: List<Inline>) : Inline
    }

    /** A block of the description, from top to bottom. */
    sealed interface Block {
        /** `# Title` (`type: 'h'`); [level] is 1 to 3. */
        data class Heading(val level: Int, val inline: List<Inline>) : Block

        /** A paragraph (`type: 'p'`): its [lines], each drawn on a line of its own. */
        data class Paragraph(val lines: List<List<Inline>>) : Block

        /** A list (`type: 'ul'`, or `'ol'` when [ordered]). */
        data class Items(val ordered: Boolean, val items: List<Item>) : Block

        /** A quote (`type: 'quote'`), at most 20 deep; deeper `>` stay text. */
        data class Quote(val blocks: List<Block>) : Block

        /** A code block (`type: 'code'`): shown as it is. */
        data class CodeBlock(val text: String) : Block

        /** A horizontal line (`type: 'hr'`). */
        data object Rule : Block
    }

    /** An item of a list; [task] when it is a checklist item; [children] are the items one level under it (never deeper). */
    data class Item(val inline: List<Inline>, val task: Task?, val children: List<Item>)

    /** A checklist box: ticked or not, and its line in the text (from 0), for [toggleTask]. */
    data class Task(val checked: Boolean, val line: Int)

    /** How many checklist items a description has, and how many are ticked ([countTasks]). */
    data class TaskCount(val done: Int, val total: Int)

    /**
     * [url] when it is an address that cannot run anything (`safeHref`): one the JavaScript `URL` reads, with the
     * scheme http, https or mailto; otherwise null. See [Href] for how close this is to `URL`.
     */
    fun safeHref(url: String): String? = Href.safe(url)

    /** The blocks of a description (`parseMarkdown`); no text gives no blocks. */
    fun parse(src: String?): List<Block> = blocks(src.orEmpty().replace("\r\n", "\n").split('\n'), 0, 0)

    /**
     * [src] with the checklist box on [line] ticked or unticked (`toggleTask`), also in a quote. Only that one
     * character changes (`\r\n` stays); a line that is not a checklist item, or that does not exist, changes nothing.
     */
    fun toggleTask(src: String, line: Int): String {
        val lines = src.split('\n')
        if (line !in lines.indices) return src
        val s = lines[line]
        val at = boxAt(s)
        if (at < 0) return src
        val toggled = s.substring(0, at) + (if (s[at] == ' ') 'x' else ' ') + s.substring(at + 1)
        return lines.toMutableList().also { it[line] = toggled }.joinToString("\n")
    }

    /** The text without the markdown marks (`plainText`): for the snippet in the task list. */
    fun plainText(src: String?): String = plainText(parse(src))

    /** [plainText] of blocks that are already read. */
    fun plainText(blocks: List<Block>): String = textLines(blocks).joinToString("\n")

    /**
     * The checklist items of a description (`countTasks`), also in quotes and under another item; lines in a code
     * block do not count.
     */
    fun countTasks(src: String?): TaskCount = countTasks(parse(src))

    /** [countTasks] of blocks that are already read. */
    fun countTasks(blocks: List<Block>): TaskCount {
        var done = 0
        var total = 0
        fun count(item: Item) {
            if (item.task != null) { total++; if (item.task.checked) done++ }
            item.children.forEach(::count)
        }
        fun walk(list: List<Block>) {
            for (b in list) {
                if (b is Block.Items) b.items.forEach(::count) else if (b is Block.Quote) walk(b.blocks)
            }
        }
        walk(blocks)
        return TaskCount(done, total)
    }

    // ── A line ──────────────────────────────────────────────────────────────────────────────────────────────────────

    /** `parseInline`. The patterns of the JavaScript (`LINK`, `BARE`) are read by hand: see [linkAt]. */
    private fun inline(s: String, inLink: Boolean = false): List<Inline> {
        val out = mutableListOf<Inline>()
        // Text that is not in `out` yet: pieces of text next to each other are one piece (`pushText`).
        val text = StringBuilder()
        fun add(node: Inline) {
            if (text.isNotEmpty()) { out += Inline.Text(text.toString()); text.setLength(0) }
            out += node
        }
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '`') {
                val j = s.indexOf('`', i + 1)
                if (j > i + 1) {
                    add(Inline.Code(s.substring(i + 1, j)))
                    i = j + 1
                    continue
                }
            } else if (ch == '[' && !inLink) {
                val link = linkAt(s, i)
                if (link != null) {
                    val href = safeHref(link.url)
                    // An address that is not safe stays visible as plain text.
                    if (href != null) add(Inline.Link(href, inline(link.label, inLink = true))) else text.append(s, i, link.end)
                    i = link.end
                    continue
                }
            } else if (ch == 'h' && !inLink && !wordAt(s, i - 1)) {
                val end = bareEnd(s, i)
                if (end >= 0) {
                    // Punctuation and marks at the end belong to the sentence, not to the address.
                    val url = s.substring(i, end).trimEnd { it in ".,;:!?'\")*" }
                    if (safeHref(url) != null) {
                        add(Inline.Link(url, listOf(Inline.Text(url))))
                        i += url.length
                        continue
                    }
                }
            } else if (ch == '*' || ch == '_' || ch == '~') {
                val mark = if (ch != '_' && i + 1 < s.length && s[i + 1] == ch) "$ch$ch" else ch.toString()
                val start = i + mark.length
                // One ~ is not a mark; the others only when text follows at once and there is a closing mark.
                val open = mark != "~" && start < s.length && !Js.isSpace(s[start]) && !(ch == '_' && wordAt(s, i - 1))
                val j = if (open) closeOf(s, start + 1, mark) else -1
                if (j > start) {
                    val children = inline(s.substring(start, j), inLink)
                    add(if (mark == "~~") Inline.Strike(children) else if (mark.length == 2) Inline.Bold(children) else Inline.Italic(children))
                    i = j + mark.length
                    continue
                }
                // No closing mark: the marks stay plain text.
                text.append(mark)
                i += mark.length
                continue
            }
            text.append(ch)
            i++
        }
        if (text.isNotEmpty()) out += Inline.Text(text.toString())
        return out
    }

    /**
     * `WORD.test(s[i] ?? '')`: is the `Char` at [i] a letter or a digit? Half of a character outside the first 65 536
     * is not, as in the JavaScript.
     */
    private fun wordAt(s: String, i: Int): Boolean = i in s.indices && Js.isWord(s[i].code)

    /** The closing [mark] from [from] on (`findClose`), or -1; a loose mark that would break the markup does not count. */
    private fun closeOf(s: String, from: Int, mark: String): Int {
        var j = s.indexOf(mark, from)
        while (j != -1) {
            val loose = Js.isSpace(s[j - 1]) ||
                (mark.length == 1 && (s.getOrNull(j + 1) == mark[0] || s[j - 1] == mark[0])) ||
                (mark == "_" && wordAt(s, j + 1))
            if (!loose) return j
            j = s.indexOf(mark, j + 1)
        }
        return -1
    }

    private class LinkAt(val label: String, val url: String, val end: Int)

    /**
     * `[label](url)` at [i] (`LINK`: `/^\[([^\]]+)\]\(((?:[^()\s]|\([^()\s]*\))+)\)/`), or null. The address has no
     * white space and may have one level of brackets, so that `javascript:alert(1)` is seen whole (and refused).
     * Read by hand and not with the pattern: the JVM and Android walk a group that repeats with a call for every
     * turn, and a long address would overflow the stack. The pattern has one way to match, so this is the same.
     */
    private fun linkAt(s: String, i: Int): LinkAt? {
        val close = s.indexOf(']', i + 1)
        if (close < i + 2 || s.getOrNull(close + 1) != '(') return null
        val from = close + 2
        var p = from
        while (p < s.length) {
            val c = s[p]
            if (c == '(') {
                var q = p + 1
                while (q < s.length && s[q] != '(' && s[q] != ')' && !Js.isSpace(s[q])) q++
                if (s.getOrNull(q) != ')') break
                p = q + 1
            } else if (c == ')' || Js.isSpace(c)) {
                break
            } else {
                p++
            }
        }
        if (p == from || s.getOrNull(p) != ')') return null
        return LinkAt(s.substring(i + 1, close), s.substring(from, p), p + 1)
    }

    /** Where a bare address at [i] ends (`BARE`: `/^https?:\/\/[^\s<]+/`), or -1 when there is none. */
    private fun bareEnd(s: String, i: Int): Int {
        val from = if (s.startsWith("http://", i)) i + 7 else if (s.startsWith("https://", i)) i + 8 else return -1
        var p = from
        while (p < s.length && s[p] != '<' && !Js.isSpace(s[p])) p++
        return if (p > from) p else -1
    }

    // ── Blocks ──────────────────────────────────────────────────────────────────────────────────────────────────────

    private const val FENCE = "```"
    private val HEADING = Js.regex("^(#{1,3}) +(.*)$")
    private val HR = Js.regex("^(-{3,}|\\*{3,})\\s*$")
    private val ITEM = Js.regex("^( *)([-*+]|\\d+\\.) (.*)$")
    private val TASK = Js.regex("^\\[([ xX])\\](?: +(.*))?$")

    /** Deeper `>` stay text, so that an odd line cannot overflow the stack. */
    private const val MAX_QUOTE_DEPTH = 20

    private fun isBlank(line: String): Boolean = line.all(Js::isSpace)
    private fun isQuote(line: String): Boolean = line.startsWith(">")
    private fun ordered(marker: String): Boolean = marker[0] in '0'..'9'

    private fun startsBlock(line: String, quotes: Boolean): Boolean =
        line.startsWith(FENCE) || HEADING.containsMatchIn(line) || HR.containsMatchIn(line) || (quotes && isQuote(line)) || ITEM.containsMatchIn(line)

    private fun item(text: String, line: Int): Item {
        val t = TASK.find(text)
        return Item(
            inline = inline(if (t != null) t.groups[2]?.value.orEmpty() else text),
            task = t?.let { Task(checked = it.groupValues[1] != " ", line = line) },
            children = emptyList(),
        )
    }

    /** `parseBlocks`; [base] is the line number of `lines[0]` in the whole text, [depth] how deep in quotes we are. */
    private fun blocks(lines: List<String>, base: Int, depth: Int): List<Block> {
        val out = mutableListOf<Block>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (isBlank(line)) { i++; continue }

            if (line.startsWith(FENCE)) {
                val from = ++i
                while (i < lines.size && !lines[i].startsWith(FENCE)) i++
                out += Block.CodeBlock(lines.subList(from, i).joinToString("\n"))
                i++ // the closing fence; without one the block runs to the end
                continue
            }
            val h = HEADING.find(line)
            if (h != null) {
                out += Block.Heading(h.groupValues[1].length, inline(h.groupValues[2].trimEnd(Js::isSpace)))
                i++
                continue
            }
            if (HR.containsMatchIn(line)) { out += Block.Rule; i++; continue }
            val quotes = depth < MAX_QUOTE_DEPTH
            if (quotes && isQuote(line)) {
                val from = i
                val inner = mutableListOf<String>()
                while (i < lines.size && isQuote(lines[i])) inner += lines[i++].removePrefix(">").removePrefix(" ")
                // Line for line the same, so the line number of a checklist item in a quote is still right.
                out += Block.Quote(blocks(inner, base + from, depth + 1))
                continue
            }
            val first = ITEM.find(line)
            if (first != null) {
                val indent = first.groupValues[1].length
                val isOrdered = ordered(first.groupValues[2])
                // An item and the items under it; the list is built when the next item comes.
                val items = mutableListOf<Item>()
                val children = mutableListOf<Item>()
                fun close() {
                    if (children.isNotEmpty()) { items[items.lastIndex] = items.last().copy(children = children.toList()); children.clear() }
                }
                while (i < lines.size) {
                    val m = ITEM.find(lines[i]) ?: break
                    if (m.groupValues[1].length >= indent + 2 && items.isNotEmpty()) {
                        // Two spaces or more deeper than the first item: under the item before it (one level only).
                        children += item(m.groupValues[3], base + i)
                    } else if (ordered(m.groupValues[2]) == isOrdered) {
                        close()
                        items += item(m.groupValues[3], base + i)
                    } else {
                        break
                    }
                    i++
                }
                close()
                out += Block.Items(isOrdered, items)
                continue
            }
            // A paragraph: every line break is kept.
            val para = mutableListOf<List<Inline>>()
            while (i < lines.size && !isBlank(lines[i]) && (para.isEmpty() || !startsBlock(lines[i], quotes))) {
                para += inline(lines[i].trimEnd(Js::isSpace))
                i++
            }
            out += Block.Paragraph(para)
        }
        return out
    }

    // ── The checklist and the plain text ────────────────────────────────────────────────────────────────────────────

    /**
     * Where the box character of a checklist line is (the space or x between the brackets), or -1: the pattern of
     * `toggleTask`, `/^((?:\s*>)*\s*(?:[-*+]|\d+\.) \[)([ xX])(\])/`. By hand for the reason given at [linkAt].
     */
    private fun boxAt(s: String): Int {
        var p = 0
        while (true) {
            var q = p
            while (q < s.length && Js.isSpace(s[q])) q++
            if (s.getOrNull(q) != '>') break
            p = q + 1
        }
        while (p < s.length && Js.isSpace(s[p])) p++
        if (p < s.length && s[p] in "-*+") {
            p++
        } else {
            val digits = p
            while (p < s.length && s[p] in '0'..'9') p++
            if (p == digits || s.getOrNull(p) != '.') return -1
            p++
        }
        if (!s.startsWith(" [", p)) return -1
        p += 2
        return if (p + 1 < s.length && s[p] in " xX" && s[p + 1] == ']') p else -1
    }

    private fun text(nodes: List<Inline>): String = nodes.joinToString("") { n ->
        when (n) {
            is Inline.Text -> n.text
            is Inline.Code -> n.text
            is Inline.Bold -> text(n.children)
            is Inline.Italic -> text(n.children)
            is Inline.Strike -> text(n.children)
            is Inline.Link -> text(n.children)
        }
    }

    /** `blockLines`. */
    private fun textLines(blocks: List<Block>): List<String> {
        val out = mutableListOf<String>()
        for (b in blocks) {
            when (b) {
                is Block.Heading -> out += text(b.inline)
                is Block.Paragraph -> b.lines.forEach { out += text(it) }
                is Block.Items -> for (entry in b.items) {
                    out += text(entry.inline)
                    entry.children.forEach { out += text(it.inline) }
                }
                is Block.Quote -> out += textLines(b.blocks)
                is Block.CodeBlock -> out += b.text.split('\n')
                Block.Rule -> Unit
            }
        }
        return out
    }
}
