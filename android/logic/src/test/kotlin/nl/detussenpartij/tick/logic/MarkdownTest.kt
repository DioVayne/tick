package nl.detussenpartij.tick.logic

import nl.detussenpartij.tick.logic.Markdown.Block
import nl.detussenpartij.tick.logic.Markdown.Inline
import nl.detussenpartij.tick.logic.Markdown.Item
import nl.detussenpartij.tick.logic.Markdown.Task
import nl.detussenpartij.tick.logic.Markdown.TaskCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Kotlin side of [Markdown]: the tree as types. What is read from which text is in MarkdownGoldenTest. */
class MarkdownTest {
    private fun text(s: String) = listOf(Inline.Text(s))

    @Test fun `no text gives no blocks`() {
        assertEquals(emptyList<Block>(), Markdown.parse(null))
        assertEquals(emptyList<Block>(), Markdown.parse(" \n\t\n"))
        assertEquals("", Markdown.plainText(null as String?))
        assertEquals(TaskCount(0, 0), Markdown.countTasks(null as String?))
    }

    @Test fun `the tree of a description`() {
        val src = "# Lijst\nzie [de site](https://a.nl) of `code`\n\n1. een\n   - [x] **klaar**\n2. twee\n\n> - [ ] _later_\n\n```\nx\n```\n---"
        assertEquals(
            listOf(
                Block.Heading(1, text("Lijst")),
                Block.Paragraph(listOf(listOf(Inline.Text("zie "), Inline.Link("https://a.nl", text("de site")), Inline.Text(" of "), Inline.Code("code")))),
                Block.Items(
                    ordered = true,
                    items = listOf(
                        Item(text("een"), null, listOf(Item(listOf(Inline.Bold(text("klaar"))), Task(checked = true, line = 4), emptyList()))),
                        Item(text("twee"), null, emptyList()),
                    ),
                ),
                Block.Quote(listOf(Block.Items(ordered = false, items = listOf(Item(listOf(Inline.Italic(text("later"))), Task(checked = false, line = 7), emptyList()))))),
                Block.CodeBlock("x"),
                Block.Rule,
            ),
            Markdown.parse(src),
        )
    }

    @Test fun `read once, then count and take the plain text from the blocks`() {
        val src = "- [x] a\n- [ ] ~~b~~\n  - [X] c\n> 1. [ ] d\n\n```\n- [x] not one\n```"
        val blocks = Markdown.parse(src)
        assertEquals(TaskCount(done = 2, total = 4), Markdown.countTasks(blocks))
        assertEquals(Markdown.countTasks(src), Markdown.countTasks(blocks))
        assertEquals("a\nb\nc\nd\n- [x] not one", Markdown.plainText(blocks))
        assertEquals(Markdown.plainText(src), Markdown.plainText(blocks))
    }

    /** Every checklist item of [blocks], also under another item and in a quote. */
    private fun tasks(blocks: List<Block>): List<Task> = blocks.flatMap { b ->
        when (b) {
            is Block.Items -> b.items.flatMap { listOfNotNull(it.task) + it.children.mapNotNull(Item::task) }
            is Block.Quote -> tasks(b.blocks)
            else -> emptyList()
        }
    }

    @Test fun `the line of a checklist item is the line to toggle`() {
        val src = "intro\r\n\r\n- [ ] a\r\n  - [x] b\r\n> > 3. [X] c\r\n> tekst\r\n- [ ] d"
        val found = tasks(Markdown.parse(src))
        assertEquals(listOf(2, 3, 4, 6), found.map(Task::line))
        var all = src
        for (task in found) {
            val toggled = Markdown.toggleTask(src, task.line)
            // One character changed, and the item on that line is now the other way round.
            assertEquals(1, src.indices.count { src[it] != toggled[it] })
            assertEquals(!task.checked, tasks(Markdown.parse(toggled)).single { it.line == task.line }.checked)
            all = Markdown.toggleTask(all, task.line)
        }
        assertEquals("intro\r\n\r\n- [x] a\r\n  - [ ] b\r\n> > 3. [ ] c\r\n> tekst\r\n- [x] d", all)
        // A line that is not a checklist item, or that is not there, changes nothing.
        for (line in listOf(-1, 0, 1, 5, 7, Int.MAX_VALUE, Int.MIN_VALUE)) assertEquals(src, Markdown.toggleTask(src, line))
    }

    @Test fun `a long or deep line does not overflow the stack`() {
        // The longest description the server takes is 10 000 characters; these are far beyond it.
        val address = "https://a.nl/" + "x(y)".repeat(100_000) + "z"
        assertEquals(listOf(Block.Paragraph(listOf(listOf(Inline.Link(address, text("a")))))), Markdown.parse("[a]($address)"))
        assertEquals(listOf(Block.Paragraph(listOf(listOf(Inline.Link(address, text(address)))))), Markdown.parse(address))
        assertEquals("x", Markdown.plainText("# " + " ".repeat(200_000) + "x" + " ".repeat(200_000)))
        // Quotes stop at 20 deep; the rest of the line is text.
        var deep = Markdown.parse(">".repeat(50_000) + " - [ ] a")
        var depth = 0
        while (deep.singleOrNull() is Block.Quote) { deep = (deep.single() as Block.Quote).blocks; depth++ }
        assertEquals(20, depth)
        assertEquals(TaskCount(0, 0), Markdown.countTasks(deep))
        assertTrue(Markdown.plainText(deep).endsWith("> - [ ] a"))
        assertEquals("- [ ] a", Markdown.toggleTask(" >".repeat(50_000) + "- [x] a", 0).takeLast(7))
    }
}
