package nl.detussenpartij.tick.feature.help

import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.feature.NavPlace
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.ui.FeatureList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Help: the groups and cards of public/help.js, and which of them the app shows. */
class HelpCardsTest {
    private val everything = FeatureList.all.map { it.id }.toSet()
    private val screens = FeatureRegistry.destinations(FeatureList.all).map { it.id }.toSet()

    private fun titles(groups: List<HelpGroup>) = groups.flatMap { g -> g.cards.map { it.title } }

    /** The name of a text of the app: `help_bar_h`. */
    private fun name(id: Int): String = R.string::class.java.fields.first { it.getInt(null) == id }.name

    /** `GROUPS` of public/help.js: per group its cards. */
    private fun webGroups(): List<Pair<String, List<String>>> {
        val js = File("../../public/help.js").readText()
        val body = js.substringAfter("const GROUPS = [").substringBefore("\n];")
        return Regex("""\['(\w+)', \[(.*)]]""").findAll(body).map { m ->
            m.groupValues[1] to Regex("""\['(\w+)', '\w+']""").findAll(m.groupValues[2]).map { it.groupValues[1] }.toList()
        }.toList()
    }

    @Test fun `the groups and cards are those of the web app, in its order, without the keyboard`() {
        val web = webGroups()
        assertEquals(listOf("basic", "order", "time", "together", "back"), web.map { it.first })
        val app = HelpCards.visible(everything, screens)
        // What only the app has: the window of Quick add, speaking tasks and, as a group of its own, the budget of the AI.
        val own = setOf(R.string.nat_quick_title, R.string.voice_button, R.string.nat_help_budget_h)
        assertEquals(web.map { "help_group_${it.first}" } + "nat_web_ai", app.map { name(it.title) })
        assertEquals(own, titles(app).filter { it in own }.toSet())
        assertEquals(
            web.map { (_, cards) -> cards.map { "help_${it}_h" } },
            app.dropLast(1).map { group -> group.cards.filter { it.title !in own }.map { name(it.title) } },
        )
        // The web app's own sentence, or the app's own where that one names something the app does not have.
        for (card in HelpCards.groups.flatMap { it.cards }.filter { it.title !in own }) {
            val topic = name(card.title).removePrefix("help_").removeSuffix("_h")
            assertTrue("${name(card.title)} has the text ${name(card.text)}", name(card.text) in setOf("help_$topic", "nat_help_$topic"))
        }
        val js = File("../../public/help.js").readText()
        assertTrue("the link to the user guide is the web app's", js.contains("'${HelpCards.GUIDE_URL}'"))
        assertTrue("no card about a key", HelpCards.groups.flatMap { it.cards }.none { name(it.title).startsWith("help_key") })
    }

    @Test fun `with everything on, every card is there`() {
        val all = HelpCards.visible(everything, screens)
        assertEquals(HelpCards.groups.sumOf { it.cards.size }, all.sumOf { it.cards.size })
        assertEquals(23, all.sumOf { it.cards.size })
        assertEquals("a title is used once", titles(all).distinct(), titles(all))
    }

    /** The button light/dark stands in the top bar of the app as in the web app: its card is there, after Search and the gear. */
    @Test fun `the cards about the gear and light or dark are there`() {
        val basic = HelpCards.visible(emptySet(), emptySet()).first { it.title == R.string.help_group_basic }
        val card = basic.cards.single { it.title == R.string.help_theme_h }
        assertEquals("the moon stands next to the gear", R.string.help_theme, card.text)
        assertEquals("a sentence of its own: on a phone there is no gear in Settings", R.string.nat_help_gear, basic.cards.single { it.title == R.string.help_gear_h }.text)
        assertEquals("the moon of the button", "moon", card.icon.name)
        val all = HelpCards.groups.first().cards.map { name(it.title) }
        val at = all.indexOf("help_search_h")
        assertEquals("after Search, as in the web app", listOf("help_gear_h", "help_theme_h"), all.subList(at + 1, at + 3))
    }

    @Test fun `a card about a feature that is off is not shown`() {
        val without = HelpCards.visible(everything - setOf("manager", "places", "today"), screens)
        assertFalse(R.string.help_manager_h in titles(without))
        assertFalse(R.string.help_place_h in titles(without))
        assertFalse(R.string.help_today_h in titles(without))
        assertTrue(R.string.help_remind_h in titles(without))
        // Without shared lists the whole group "Together" is gone.
        val alone = HelpCards.visible(everything - "sharedlists", screens)
        assertFalse(R.string.help_group_together in alone.map { it.title })
        assertFalse(R.string.help_sharelist_h in titles(alone))
        assertFalse(R.string.help_take_h in titles(alone))
    }

    @Test fun `a card about a screen that does not exist is not shown`() {
        val without = HelpCards.visible(everything, screens - setOf(Dest.TRASH, Dest.SEARCH))
        assertFalse(R.string.help_trash_h in titles(without))
        assertFalse(R.string.help_search_h in titles(without))
        assertTrue(R.string.help_undo_h in titles(without))
    }

    @Test fun `every feature and screen a card names exists in the app`() {
        for (card in HelpCards.groups.flatMap { it.cards }) {
            card.feature?.let { assertTrue("no feature \"$it\"", it in everything) }
            card.screen?.let { assertTrue("no screen \"$it\"", it in screens) }
        }
    }

    @Test fun `Help is in the menu, under Settings, and cannot be switched off`() {
        val r = FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore = false), MemoryUserSwitches())
        val help = r.destination(HelpFeature.HELP)!!
        assertEquals(NavPlace.Sidebar, help.place)
        assertTrue(help.order > r.destination(Dest.SETTINGS)!!.order)
        assertFalse(HelpFeature.userSwitchable)
        assertFalse(HelpFeature.id in r.switchable().map { it.id })
    }
}
