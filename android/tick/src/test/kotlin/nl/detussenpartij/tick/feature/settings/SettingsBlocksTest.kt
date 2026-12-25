package nl.detussenpartij.tick.feature.settings

import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.ui.FeatureList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where a block lands in Settings: its group, its place in it, and the order of the switches under Features. */
class SettingsBlocksTest {
    private fun block(id: String, order: Int = 0, group: SettingsGroup = SettingsGroup.Use) = SettingsSection(id = id, title = { id }, order = order, group = group, content = {})

    private fun ids(rows: List<Pair<SettingsGroup, List<SettingsSection>>>) = rows.map { (group, blocks) -> group to blocks.map { it.id } }

    @Test fun `the groups come in a fixed order, the blocks by their number and then by their name`() {
        val rows = SettingsBlocks.rows(
            listOf(
                block("z", 30, SettingsGroup.Admin), block("b", 20), block("a", 20), block("first", 10), block("you", 5, SettingsGroup.You),
                block("news", 0, SettingsGroup.Top), block("late", 99, SettingsGroup.Admin),
            ),
        )
        assertEquals(
            listOf(
                SettingsGroup.Top to listOf("news"),
                SettingsGroup.Use to listOf("first", "a", "b"),
                SettingsGroup.You to listOf("you"),
                SettingsGroup.Admin to listOf("z", "late"),
            ),
            ids(rows),
        )
        assertEquals("a group without a block is not there", listOf(SettingsGroup.Use), SettingsBlocks.rows(listOf(block("only"))).map { it.first })
    }

    /** What a feature of before the groups wrote: an id, a title, a number and its content. */
    @Test fun `a block that only says what it always said lands under Use, with the plain icon`() {
        val old = SettingsSection(id = "old", title = { "Old" }, order = 15, content = {})
        assertEquals(SettingsGroup.Use, old.group)
        assertNull(old.icon)
        assertNull(old.subtitle)
        assertNull(old.dot)
        assertNull("it opens as a block of Settings", old.opens)
        val bare = SettingsSection(id = "bare", title = { "Bare" }, content = {})
        assertEquals(0, bare.order)
        val rows = SettingsBlocks.rows(SettingsBlocks.own + listOf(old, bare))
        assertEquals("between Display (10) and the rest, by its number", listOf("bare", "display", "old"), rows.first { it.first == SettingsGroup.Use }.second.map { it.id })
    }

    @Test fun `what is saved on the account but about the look is drawn inside Display, not as a row`() {
        val photo = block("photo", 20, SettingsGroup.Display)
        val party = block("party", 10, SettingsGroup.Display)
        val all = SettingsBlocks.own + listOf(photo, party)
        assertEquals(listOf("party", "photo"), SettingsBlocks.inDisplay(all).map { it.id })
        assertTrue(SettingsBlocks.rows(all).none { (_, blocks) -> blocks.any { it.id == "photo" || it.id == "party" } })
        assertEquals(emptyList<SettingsSection>(), SettingsBlocks.inDisplay(SettingsBlocks.own))
    }

    /** The whole app, every feature on: the list a person sees (general build). */
    @Test fun `the blocks of the app stand in the groups of the web app`() {
        val all = SettingsBlocks.own + FeatureList.all.mapNotNull(Feature::settingsSection)
        assertEquals("every block has its own id", all.map { it.id }.distinct(), all.map { it.id })
        assertEquals(
            listOf(
                SettingsGroup.Top to listOf("news"),
                SettingsGroup.Use to listOf("display", "places", "road", "battery", "placecheck", "phonecal", "widget", "quickadd", "voice"),
                SettingsGroup.You to listOf("reminders", "timeprefs", "account", "devices", "phone"),
                SettingsGroup.Admin to listOf("webpages", "features", "updates", "about"),
            ),
            ids(SettingsBlocks.rows(all)),
        )
        // What is about the look but saved on the account stands inside Display, in the order of the web app's
        // `paintDisplay`: the celebration, driving mode, the Tickmanager.
        assertEquals(listOf("celebrate", "drive", "manager"), SettingsBlocks.inDisplay(all).map { it.id })
        for (block in all.filter { it.group != SettingsGroup.Display }) assertTrue("${block.id}: a row has an icon of its own", block.icon != null)
        assertTrue(SettingsBlocks.own.all(SettingsBlocks::isOwn))
        assertTrue(FeatureList.all.mapNotNull(Feature::settingsSection).none(SettingsBlocks::isOwn))
    }

    @Test fun `the switches stand in the order a person looks for them, an unknown one last`() {
        val byId = FeatureList.all.associateBy { it.id }
        val mixed = listOf("updates", "widget", "share", "today", "reminders", "calendar").map(byId::getValue)
        assertEquals(listOf("today", "calendar", "reminders", "share", "widget", "updates"), FeatureOrder.sort(mixed).map { it.id })
        val unknown = object : Feature {
            override val id = "brand-new"
        }
        assertEquals(listOf("today", "updates", "brand-new"), FeatureOrder.sort(listOf(unknown, byId.getValue("updates"), byId.getValue("today"))).map { it.id })
        assertEquals("an id is named once", FeatureOrder.ids.distinct(), FeatureOrder.ids)
    }
}
