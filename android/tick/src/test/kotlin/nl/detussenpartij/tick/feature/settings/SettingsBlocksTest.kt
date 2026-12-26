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
    private fun section(id: String, order: Int, group: SettingsGroup = SettingsGroup.Tasks, heading: SettingsHeading? = null, place: SettingsPlace = SettingsPlace.Here, finds: List<SettingsFind>? = null) =
        SettingsSection(id, R.string.set_time_block, group, order, R.string.nat_find_week, heading, place, finds ?: listOf(SettingsFind(id, R.string.set_time_block, R.string.nat_find_week)))

    /** Every block of [group] as its heading and the ids under it. */
    private fun ids(group: SettingsGroup, sections: List<SettingsSection>) = SettingsBlocks.blocks(group, sections).map { block -> block.title to block.sections.map { it.id } }

    @Test fun `the groups have a fixed order, and one without anything in it is not there`() {
        val sections = listOf(section("z", 1, SettingsGroup.Advanced), section("a", 9, SettingsGroup.Display), section("m", 5, SettingsGroup.Time))
        assertEquals(listOf(SettingsGroup.Display, SettingsGroup.Time, SettingsGroup.Advanced), SettingsBlocks.groups(sections))
        assertEquals(emptyList<SettingsGroup>(), SettingsBlocks.groups(emptyList()))
    }

    @Test fun `what shares a heading stands together at the place of its first, the rest under its own title, rows in one card`() {
        val road = SettingsHeading.Road
        val sections = listOf(
            section("later", 50, heading = road), section("alone", 20), section("first", 10, heading = road),
            section("row-a", 30, place = SettingsPlace.Page), section("row-b", 35, place = SettingsPlace.Screen("x")), section("end", 40),
            section("row-c", 60, place = SettingsPlace.Page),
        )
        assertEquals(
            listOf(
                R.string.nat_head_road to listOf("first", "later"),
                R.string.set_time_block to listOf("alone"),
                null to listOf("row-a", "row-b"),
                R.string.set_time_block to listOf("end"),
                null to listOf("row-c"),
            ),
            ids(SettingsGroup.Tasks, sections),
        )
    }

    // ---------- the app itself ----------

    private val everything = ServerConfig(
        testFeatures = setOf("placecheck", "voicetasks"),
        flags = listOf("webLogin", "appSettings", "calendarFeeds", "voiceTasks", "driveMode", "isAdmin").associateWith { true },
    )

    private fun sections(server: ServerConfig, off: Set<String> = emptySet(), build: BuildFlags = FeatureList.buildFlags(BuildConfig.PLAY_STORE), extra: List<Feature> = emptyList()): List<SettingsSection> {
        val registry = FeatureRegistry(FeatureList.all, build, MemoryUserSwitches(off)).also { it.setServerConfig(server) }
        return SettingsBlocks.of(registry.enabled() + extra, server)
    }

    /** With every feature there is: also the update check, which is not in Tick Next itself. */
    private val all = sections(everything, extra = listOf(UpdatesFeature))

    @Test fun `every part of Settings has its place, group by group`() {
        val play = BuildConfig.PLAY_STORE
        val here = SettingsGroup.entries.associateWith { ids(it, all) }
        assertEquals(listOf(null to listOf("display")), here[SettingsGroup.Display])
        assertEquals(
            listOf(
                R.string.set_notifications to listOf("reminders", "remindertime", "overdue", "counter"),
                R.string.nat_head_places to listOf("places", "placelist"),
                R.string.nat_head_road to listOfNotNull("road".takeIf { !play }, "drive"),
                null to listOf("nonotice"),
            ),
            here[SettingsGroup.Notify],
        )
        assertEquals(
            listOfNotNull(
                R.string.nat_quick_title to listOf("quickadd"),
                (R.string.voice_button to listOf("voice")).takeIf { !play },
                R.string.set_celebrate to listOf("celebrate"),
                R.string.bb_manager to listOf("manager"),
                R.string.nat_name_widget to listOf("widget"),
                (null to listOf("ai")).takeIf { !play },
            ),
            here[SettingsGroup.Tasks],
        )
        assertEquals(listOf(R.string.nat_head_calendars to listOf("web.calendars", "phonecal", "web.calendar"), R.string.set_time_block to listOf("timeprefs")), here[SettingsGroup.Time])
        assertEquals(listOf(R.string.set_account to listOf("account"), null to listOf("web.account", "devices", "web.data"), R.string.ui_logout to listOf("logout")), here[SettingsGroup.Account])
        assertEquals(listOf(null to listOf("help", "news", "about")), here[SettingsGroup.Help])
        assertEquals(
            listOf(
                R.string.nat_head_phone to listOf("phone", "battery", "placecheck", "geolog", "sync"),
                R.string.nat_head_links to listOf("web.hatrigger", "web.advanced"),
                R.string.nat_head_app to listOf("features", "updates", "web.admin"),
            ),
            here[SettingsGroup.Advanced],
        )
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
            if (section.place != SettingsPlace.Here) assertTrue("${section.id}: the row", section.icon != null && section.subtitle != null)
        }
    }

    @Test fun `what counts for all devices says so`() {
        assertEquals(setOf("remindertime", "overdue", "placelist", "drive", "celebrate", "manager", "timeprefs"), all.filter { it.everyDevice }.map { it.id }.toSet())
    }

    @Test fun `a feature that is off leaves nothing, no heading and no group either`() {
        val off = sections(everything, off = setOf("places", "reminders", "widget", "quickadd", "voice", "celebrate", "manager", "drive", "phonecal"))
        // The page about AI shows what the Tick has, also when this phone does nothing with it.
        assertEquals("nothing else under Tasks and widget", if (BuildConfig.PLAY_STORE) emptyList() else listOf(null to listOf("ai")), ids(SettingsGroup.Tasks, off))
        // The time a reminder gets stays: a task keeps its time, whether this phone rings or not.
        val headings = SettingsBlocks.blocks(SettingsGroup.Notify, off).map { it.title }
        assertFalse(headings.toString(), R.string.nat_head_places in headings)
        assertFalse("the log goes with the places", off.any { it.id == "geolog" })
        assertEquals(listOf(listOf("web.calendars", "web.calendar"), listOf("timeprefs")), SettingsBlocks.blocks(SettingsGroup.Time, off).map { block -> block.sections.map { it.id } })
    }

    @Test fun `a Tick that offers less has less - an older server, nobody the administrator, no calendars`() {
        val old = sections(ServerConfig(flags = mapOf("driveMode" to true))).map { it.id }
        for (id in listOf("web.account", "web.calendars", "web.calendar", "web.admin", "ai", "phonecal", "timeprefs", "remindertime", "overdue", "devices", "placecheck", "voice", "updates")) assertFalse(id, id in old)
        for (id in listOf("display", "reminders", "places", "drive", "celebrate", "manager", "widget", "account", "logout", "phone", "battery", "geolog", "sync", "features", "news", "help", "about")) assertTrue(id, id in old)
        val user = sections(ServerConfig(flags = everything.flags - "isAdmin" - "voiceTasks")).map { it.id }
        assertFalse("web.admin" in user || "ai" in user)
        assertTrue("web.calendar" in user && "web.calendars" in user)
    }

    @Test fun `the Google Play build has no road, no speaking tasks and no update check`() {
        val play = sections(everything, build = FeatureList.buildFlags(playStore = true)).map { it.id }
        for (id in listOf("road", "voice", "ai", "updates")) assertFalse(id, id in play)
        assertTrue("drive" in play && "phone" in play)
    }

    // ---------- where an id leads ----------

    @Test fun `an id opens a group, a section on its group's screen, a page of its own, or one setting`() {
        fun find(arg: String) = SettingsBlocks.find(arg, all)
        assertEquals(SettingsSpot(SettingsGroup.Time), find("group-time"))
        val calendars = find("phonecal")!!
        assertEquals(Triple(SettingsGroup.Time, "phonecal", false), Triple(calendars.group, calendars.section?.id, calendars.page))
        assertEquals("phonecal", calendars.at)
        val battery = find("battery")!!
        assertEquals(Triple("battery", true, null), Triple(battery.section?.id, battery.page, battery.at))
        val font = find(OwnSettings.FONT)!!
        assertEquals(Triple("display", false, OwnSettings.FONT), Triple(font.section?.id, font.page, font.at))
        // A row that leaves the app opens nothing by itself: the screen it is on, at that row.
        val admin = find("web.admin")!!
        assertEquals(Triple(SettingsGroup.Advanced, false, "web.admin"), Triple(admin.group, admin.page, admin.at))
        for (nothing in listOf("", "no-such-thing", "group-", "group-top", "Display", "webpages")) assertNull(nothing, find(nothing))
        // Ids that are used from outside the app, or were before: they go on working.
        for (id in listOf("display", "places", "reminders", "phonecal", "widget", "quickadd", "account", "features", "about", "news", "battery")) assertNotNull(id, find(id))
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
