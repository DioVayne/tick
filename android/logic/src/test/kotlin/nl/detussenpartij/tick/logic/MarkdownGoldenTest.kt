package nl.detussenpartij.tick.logic

import nl.detussenpartij.tick.logic.Markdown.Block
import nl.detussenpartij.tick.logic.Markdown.Inline
import org.junit.Test

/** [Markdown] against public/markdown.js (golden/markdown.json). */
class MarkdownGoldenTest {
    private val golden = Golden.load("markdown")

    /** `parseMarkdown`, `plainText` and `countTasks` of one line: marks, code and links. */
    @Test fun lines() = golden.each("lines", ::read)

    /** The same of whole descriptions: headings, lists, checklists, quotes, code blocks. */
    @Test fun docs() = golden.each("docs", ::read)

    /** `toggleTask`. */
    @Test fun toggles() = golden.each("toggles") { c -> c.expect(Markdown.toggleTask(c.string("src"), c.int("line"))) }

    /** `safeHref`. */
    @Test fun hrefs() = golden.each("hrefs") { c -> c.expect(Markdown.safeHref(c.string("url"))) }

    private fun read(c: Golden.Case) {
        val src = c.stringOrNull("src")
        val tasks = Markdown.countTasks(src)
        c.expect(
            mapOf(
                "blocks" to Markdown.parse(src).map(::block),
                "plain" to Markdown.plainText(src),
                "tasks" to mapOf("done" to tasks.done, "total" to tasks.total),
            ),
        )
    }

    // The tree the way the JavaScript writes it.

    private fun block(b: Block): Map<String, Any?> = when (b) {
        is Block.Heading -> mapOf("type" to "h", "level" to b.level, "inline" to b.inline.map(::inline))
        is Block.Paragraph -> mapOf("type" to "p", "lines" to b.lines.map { it.map(::inline) })
        is Block.Items -> mapOf("type" to if (b.ordered) "ol" else "ul", "items" to b.items.map(::item))
        is Block.Quote -> mapOf("type" to "quote", "blocks" to b.blocks.map(::block))
        is Block.CodeBlock -> mapOf("type" to "code", "text" to b.text)
        Block.Rule -> mapOf("type" to "hr")
    }

    private fun item(i: Markdown.Item): Map<String, Any?> = mapOf(
        "inline" to i.inline.map(::inline),
        "task" to i.task?.let { mapOf("checked" to it.checked, "line" to it.line) },
        "children" to i.children.map(::item),
    )

    private fun inline(n: Inline): Map<String, Any?> = when (n) {
        is Inline.Text -> mapOf("t" to "text", "v" to n.text)
        is Inline.Code -> mapOf("t" to "code", "v" to n.text)
        is Inline.Bold -> mapOf("t" to "b", "c" to n.children.map(::inline))
        is Inline.Italic -> mapOf("t" to "i", "c" to n.children.map(::inline))
        is Inline.Strike -> mapOf("t" to "s", "c" to n.children.map(::inline))
        is Inline.Link -> mapOf("t" to "a", "href" to n.href, "c" to n.children.map(::inline))
    }
}
