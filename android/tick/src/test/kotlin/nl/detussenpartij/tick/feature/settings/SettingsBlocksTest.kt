package nl.detussenpartij.tick.feature.settings

import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.ui.FeatureList
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.BuildFlags
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsFind
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsHeading
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.feature.updates.UpdatesFeature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where everything lands in Settings: the groups, the headings in them, what an id opens, and the order of the switches. */
class SettingsBlocksTest {
    private fun section(id: String, order: Int, group: SettingsGroup = SettingsGroup.Tasks, heading: SettingsHeading? = null, place: SettingsPlace = SettingsPlace.Rows) =
        SettingsSection(id, R.string.set_time_block, group, order, R.string.nat_find_week, heading, place, listOf(SettingsFind(id, R.string.set_time_block, R.string.nat_find_week)))

    /** Every block of [group] as its heading and the ids under it. */
    private fun ids(group: SettingsGroup, sections: List<SettingsSection>) = SettingsBlocks.blocks(group, sections).map { block -> block.title to block.sections.map { it.id } }

    @Test fun `the groups have a fixed order, and one without anything in it is not there`() {
        val sections = listOf(section("z", 1, SettingsGroup.Advanced), section("a", 9, SettingsGroup.Display), section("m", 5, SettingsGroup.Time))
        assertEquals(listOf(SettingsGroup.Display, SettingsGroup.Time, SettingsGroup.Advanced), SettingsBlocks.groups(sections))
        assertEquals(emptyList<SettingsGroup>(), SettingsBlocks.groups(emptyList()))
    }

    @Test fun `what shares a heading stands together at the place of its first, rows without one share a box, and what draws its own boxes stands alone`() {
        val road = SettingsHeading.OnTheRoad
        val sections = listOf(
            section("later", 50, heading = road), section("alone", 20, place = SettingsPlace.Boxes), section("first", 10, heading = road),
            section("row-a", 30, place = SettingsPlace.Page), section("row-b", 35, place = SettingsPlace.Screen("x")), section("end", 40),
            section("row-c", 60, place = SettingsPlace.Page),
        )
        assertEquals(
            listOf(
                R.string.nat_head_road to listOf("first", "later"),
                null to listOf("alone"),
                null to listOf("row-a", "row-b", "end", "row-c"),
            ),
            ids(SettingsGroup.Tasks, sections),
        )
    }

    // ---------- the app itself ----------

    private val everything = ServerConfig(
        testFeatures = setOf("placecheck", "voicetasks"),
        flags = listOf("webLogin", "appSettings", "calendarFeeds", "voiceTasks", "makeSmaller", "aiDuration", "aiManager", "driveMode", "isAdmin").associateWith { true },
    )

    private fun sections(server: ServerConfig, off: Set<String> = emptySet(), build: BuildFlags = FeatureList.buildFlags(BuildConfig.PLAY_STORE), extra: List<Feature> = emptyList()): List<SettingsSection> {
        val registry = FeatureRegistry(FeatureList.all, build, MemoryUserSwitches(off)).also { it.setServerConfig(server) }
        return SettingsBlocks.of(registry.enabled() + extra, server, registry.switchedOff())
    }

    /** The update check is only in the official app from GitHub: a build with that package has it by itself (the release workflow). */
    private val official = sections(everything).any { it.id == "updates" }

    /** With every feature there is: also the update check, which is not in Tick Next itself. */
    private val all = sections(everything, extra = if (official) emptyList() else listOf(UpdatesFeature))

    /** The page of [group]: its large switch, and what stands under it; the switch at its end is [foot]. */
    private fun page(group: SettingsGroup, sections: List<SettingsSection>) = SettingsBlocks.top(group, sections)?.id to ids(group, sections)

    @Test fun `every part of Settings has its place, page by page`() {
        val play = BuildConfig.PLAY_STORE
        val here = SettingsGroup.entries.associateWith { page(it, all) }
        assertEquals(null to listOf(null to listOf("web.account", "devices", "web.data", "sync"), null to listOf("logout")), here[SettingsGroup.Account])
        assertEquals(null to listOf(null to listOf("display"), null to listOf("display.language")), here[SettingsGroup.Display])
        assertEquals("the only ordinary switch at the end of a page", listOf(SettingsGroup.Notify to "reminders"), SettingsGroup.entries.mapNotNull { g -> SettingsBlocks.foot(g, all)?.let { g to it.id } })
        assertEquals(
            null to listOf(R.string.reminders_channel to listOf("overdue", "remindertime"), R.string.nat_head_in_tick to listOf("counter"), R.string.nat_head_check to listOf("reminders.test", "nonotice")),
            here[SettingsGroup.Notify],
        )
        assertEquals("places" to listOf(R.string.nat_head_your_places to listOf("placelist"), R.string.nat_head_road to listOfNotNull("road".takeIf { !play }, "drive"), R.string.nat_head_check to listOf("placecheck", "geolog")), here[SettingsGroup.Places])
        assertEquals(null to listOf(R.string.nat_head_on_phone to listOf("phonecal"), null to listOf("web.calendar")), here[SettingsGroup.Calendars])
        assertEquals(null to listOf(null to listOf("celebrate", "manager", "quickadd")), here[SettingsGroup.Tasks])
        assertEquals(null to listOf(null to listOfNotNull("voice".takeIf { !play }, "makesmaller", "aiduration", "aimanager"), null to listOf("ai.budget")), here[SettingsGroup.Ai])
        assertEquals("widget" to listOf(null to listOf("widget.settings")), here[SettingsGroup.Widget])
        assertEquals(null to listOf(null to listOf("timeprefs")), here[SettingsGroup.Time])
        assertEquals("the list itself, and nothing else", null to listOf(null to listOf("phone")), here[SettingsGroup.Phone])
        assertEquals("the battery is opened from that list", listOf("battery"), SettingsBlocks.behind(SettingsGroup.Phone, all).map { it.id })
        assertEquals(null to listOf(null to listOf("web.hatrigger", "web.advanced", "features", "web.admin")), here[SettingsGroup.Advanced])
        assertEquals(null to listOf(null to listOf("help", "news"), R.string.nat_head_app to listOf("updates", "about")), here[SettingsGroup.Help])
    }

    @Test fun `the start screen has its boxes in this order, and one without rows is not there`() {
        assertEquals(
            listOf(
                listOf(SettingsGroup.Account),
                listOf(SettingsGroup.Display, SettingsGroup.Notify, SettingsGroup.Places, SettingsGroup.Calendars),
                listOf(SettingsGroup.Tasks, SettingsGroup.Ai, SettingsGroup.Widget, SettingsGroup.Time),
                listOf(SettingsGroup.Phone, SettingsGroup.Advanced),
                listOf(SettingsGroup.Help),
            ),
            SettingsBlocks.boxes(all),
        )
        val few = listOf(section("a", 1, SettingsGroup.Display), section("b", 1, SettingsGroup.Calendars), section("c", 1, SettingsGroup.Help))
        assertEquals(listOf(listOf(SettingsGroup.Display, SettingsGroup.Calendars), listOf(SettingsGroup.Help)), SettingsBlocks.boxes(few))
    }

    /** A test feature that is off, no administrator, no calendars, nothing of the account: the rows are there or they are not, never empty. */
    @Test fun `on a Tick that offers little no row is empty`() {
        val old = sections(ServerConfig(flags = mapOf("driveMode" to true)))
        assertFalse(SettingsGroup.Calendars in SettingsBlocks.groups(old) || SettingsGroup.Time in SettingsBlocks.groups(old))
        for (group in SettingsBlocks.groups(old)) assertTrue("$group", SettingsBlocks.top(group, old) != null || SettingsBlocks.foot(group, old) != null || SettingsBlocks.blocks(group, old).isNotEmpty())
        assertEquals("only the features are left", listOf(null to listOf("features")), ids(SettingsGroup.Advanced, old))
    }

    @Test fun `ids are used once, and what has a row has an icon and a second line`() {
        val finds = all.flatMap { it.finds }.map { it.id }
        assertEquals(finds.distinct(), finds)
        assertEquals(all.map { it.id }.distinct(), all.map { it.id })
        val groups = SettingsGroup.entries.map(SettingsBlocks::arg)
        assertTrue("a group cannot be mistaken for a section", (finds + all.map { it.id }).none { it in groups || '-' in it })
        for (section in all) {
            assertTrue("${section.id} can be found", section.finds.isNotEmpty())
            assertTrue(section.id, section.finds.all { it.id == section.id || it.id.startsWith(section.id + ".") })
            if (section.place is SettingsPlace.Page || section.place is SettingsPlace.Screen) assertTrue("${section.id}: the row says how it stands", section.subtitle != null || section.row != null)
        }
    }

    @Test fun `the settings of the account are known, for what the page says when they cannot be changed`() {
        assertEquals(setOf("remindertime", "overdue", "drive", "celebrate", "manager", "timeprefs"), all.filter { it.everyDevice }.map { it.id }.toSet())
    }

    @Test fun `a feature that is off leaves nothing, no heading and no group either`() {
        val off = sections(everything, off = setOf("quickadd", "voice", "celebrate", "manager", "phonecal", "drive"))
        assertEquals("only Tidy up, to switch it on again", listOf(null to listOf("manager")), ids(SettingsGroup.Tasks, off))
        assertTrue("and what uses AI", BuildConfig.PLAY_STORE || "voice" in ids(SettingsGroup.Ai, off).flatMap { it.second })
        assertEquals(listOf(null to listOf("web.calendar")), ids(SettingsGroup.Calendars, off))
    }

    @Test fun `the switch on a page stays when it is off, with what counts without it`() {
        val off = sections(everything, off = setOf("reminders", "places", "widget"))
        // The times stay: they count on every device, whether this phone rings or not.
        assertEquals(
            null to listOf(R.string.reminders_channel to listOf("overdue", "remindertime"), R.string.nat_head_in_tick to listOf("counter"), R.string.nat_head_check to listOf("reminders.test", "nonotice")),
            page(SettingsGroup.Notify, off),
        )
        assertEquals("reminders", SettingsBlocks.foot(SettingsGroup.Notify, off)?.id)
        assertEquals("your places are there without notifications", "places" to listOf(R.string.nat_head_your_places to listOf("placelist"), R.string.nat_head_road to listOf("drive"), R.string.nat_head_check to listOf("placecheck")), page(SettingsGroup.Places, off))
        assertEquals("widget" to emptyList<Any>(), page(SettingsGroup.Widget, off))
        assertFalse("the log goes with the places", off.any { it.id == "geolog" })
        assertEquals("every subject keeps its row", SettingsBlocks.groups(all), SettingsBlocks.groups(off))
    }

    @Test fun `a Tick that offers less has less - an older server, nobody the administrator, no calendars`() {
        val old = sections(ServerConfig(flags = mapOf("driveMode" to true))).map { it.id }
        for (id in listOf("web.account", "web.calendar", "web.admin", "ai.budget", "phonecal", "timeprefs", "remindertime", "overdue", "devices", "placecheck", "voice")) assertFalse(id, id in old)
        assertEquals("the update check does not depend on the Tick", official, "updates" in old)
        for (id in listOf("display", "reminders", "places", "drive", "celebrate", "manager", "widget", "logout", "phone", "battery", "geolog", "sync", "features", "news", "help", "about")) assertTrue(id, id in old)
        val user = sections(ServerConfig(flags = everything.flags - "isAdmin" - listOf("voiceTasks", "makeSmaller", "aiDuration", "aiManager").toSet()))
        assertFalse(user.any { it.id == "web.admin" || it.group == SettingsGroup.Ai })
        assertTrue(user.any { it.id == "web.calendar" })
    }

    @Test fun `the Google Play build has no road, no speaking tasks and no update check`() {
        val play = sections(everything, build = FeatureList.buildFlags(playStore = true)).map { it.id }
        for (id in listOf("road", "voice", "updates")) assertFalse(id, id in play)
        assertTrue("the rest of what uses AI is there", "makesmaller" in play && "ai.budget" in play)
        val onlyVoice = sections(ServerConfig(flags = mapOf("voiceTasks" to true)), build = FeatureList.buildFlags(playStore = true))
        assertFalse("speaking alone makes no page of it", SettingsGroup.Ai in SettingsBlocks.groups(onlyVoice))
        assertTrue("drive" in play && "phone" in play)
    }

    // ---------- where an id leads ----------

    @Test fun `an id opens a group, a section on its group's screen, a page of its own, or one setting`() {
        fun find(arg: String) = SettingsBlocks.find(arg, all)
        assertEquals(SettingsSpot(SettingsGroup.Time), find("group-time"))
        val calendars = find("phonecal")!!
        assertEquals(Triple(SettingsGroup.Calendars, "phonecal", false), Triple(calendars.group, calendars.section?.id, calendars.page))
        assertEquals("phonecal", calendars.at)
        val places = find("places")!!
        assertEquals("a large switch: its page", Triple(SettingsGroup.Places, "places", false), Triple(places.group, places.section?.id, places.page))
        assertEquals("what went into another opens that", "web.calendar", find("web.calendars")?.at)
        val battery = find("battery")!!
        assertEquals(Triple("battery", true, null), Triple(battery.section?.id, battery.page, battery.at))
        // A page of its own that became the page of its group, a row that became one switch.
        for ((was, group) in listOf("ai" to SettingsGroup.Ai, "account" to SettingsGroup.Account, "phone" to SettingsGroup.Phone)) assertEquals(was, SettingsSpot(group), find(was))
        assertEquals("quickadd", find("quickadd.keepopen")?.at)
        for ((moved, group) in listOf("sync" to SettingsGroup.Account, "placecheck" to SettingsGroup.Places, "updates" to SettingsGroup.Help, "about" to SettingsGroup.Help)) assertEquals(moved, Triple(group, false, moved), find(moved)?.let { Triple(it.group, it.page, it.at) })
        assertEquals(Triple(SettingsGroup.Places, true, "geolog"), find("geolog")?.let { Triple(it.group, it.page, it.section?.id) })
        val font = find(OwnSettings.FONT)!!
        assertEquals(Triple("display", false, OwnSettings.FONT), Triple(font.section?.id, font.page, font.at))
        // A row that leaves the app opens nothing by itself: the screen it is on, at that row.
        val admin = find("web.admin")!!
        assertEquals(Triple(SettingsGroup.Advanced, false, "web.admin"), Triple(admin.group, admin.page, admin.at))
        for (nothing in listOf("", "no-such-thing", "group-", "group-top", "Display", "webpages")) assertNull(nothing, find(nothing))
        // Ids that are used from outside the app, or were before: they go on working.
        for (id in listOf("display", "places", "reminders", "phonecal", "widget", "quickadd", "account", "features", "about", "news", "battery", "manager", "phone", "ai", "sync", "updates", "placecheck", "geolog")) assertNotNull(id, find(id))
        if (!BuildConfig.PLAY_STORE) assertEquals(SettingsGroup.Ai, find("voice")?.group)
        assertNull("its feature is off", SettingsBlocks.find("phonecal", sections(everything, off = setOf("phonecal"))))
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
