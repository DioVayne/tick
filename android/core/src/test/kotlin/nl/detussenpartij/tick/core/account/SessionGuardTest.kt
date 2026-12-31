package nl.detussenpartij.tick.core.account

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Work or memory that is added without a [SessionMark] does not get past here. The store and the Api only take work
 * that has a mark, so the compiler sees to those; this looks at the ways around them in `:core` and `:tick`.
 *
 * A line that is found here and is right all the same goes on the list of that test, with the reason why it needs no
 * mark. "Session mark" under "Native app" in ARCHITECTURE.md says how to bind something.
 */
class SessionGuardTest {
    private class Line(val file: String, val number: Int, val text: String)

    // Gradle runs the tests of a module in its folder.
    private val android = File("..").canonicalFile

    private fun code(vararg roots: String): List<Line> = roots.flatMap { root ->
        val dir = File(android, root)
        dir.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java") }.flatMap { file ->
            file.readLines().mapIndexedNotNull { i, line ->
                val text = line.trim()
                if (text.startsWith("*") || text.startsWith("//") || text.startsWith("/*") || text.startsWith("import ")) null else Line(file.name, i + 1, text)
            }
        }.toList()
    }.also { check(it.size > 1000) { "no sources under $android" } }

    private val all by lazy { code("core/src/main", "tick/src/main", "tick/src/general", "tick/src/push") }

    private fun List<Line>.outside(vararg files: String): String =
        filter { it.file !in files }.joinToString("\n") { "${it.file}:${it.number}: ${it.text}" }

    @Test fun `only the Api and the login itself use a key, and only Sessions reads the stored login`() {
        assertEquals("", all.filter { "Auth.Key(" in it.text }.outside("Api.kt", "Login.kt"))
        assertEquals("", all.filter { Regex("""\b(accounts|accountStore)\.(load|save|clearLogin)\(|\bPrefsAccountStore\(""").containsMatchIn(it.text) }.outside("Sessions.kt", "Account.kt", "TickCore.kt"))
    }

    @Test fun `a thread of the copied classes is pinned to the login it starts for`() {
        val threads = all.filter { it.file.endsWith(".java") && Regex("""new Thread\((?!LegacyTasks\.pin\()""").containsMatchIn(it.text) }
        // PairActivity: this is the login itself. TaskWidgetProvider: only asks for a round (which takes a mark of its
        // own) and draws the widget again from what the phone has now.
        assertEquals("", threads.outside("PairActivity.java", "TaskWidgetProvider.java"))
    }

    @Test fun `what the preferences keep of an account is written through mine or mineNow`() {
        val writes = all.filter { it.file == "Prefs.java" && ("edit()" in it.text || ".apply()" in it.text || ".commit()" in it.text) }
        val loose = writes.filter { ".apply()" in it.text || ".commit()" in it.text }.map { it.text }
        // Of the phone, not of an account: how widgets look, two switches, how late alerts came, the update check, the
        // number of a pairing that is under way. And the wipe itself.
        val phone = listOf(
            "WidgetLook", "\"widget_\"", "\"quickKeepOpen\"", "\"arrivals\"", "\"roadOn\"", "\"updateCheckedAt\"", "\"updateNotified\"", "\"pairNonce\"",
        )
        assertEquals("", loose.filter { text -> phone.none { it in text } && text != "e.commit();" }.joinToString("\n"))
        assertEquals("e.commit() stands in the wipe and nowhere else", 1, loose.count { it == "e.commit();" })
    }

    @Test fun `what is kept in memory for the whole process is known here, with why it cannot be of the wrong person`() {
        // Static fields and fields of an object that can change.
        val found = LinkedHashSet<String>()
        for (root in listOf("core/src/main", "tick/src/main", "tick/src/general", "tick/src/push")) {
            File(android, root).walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java") }.forEach { file ->
                val owner = file.nameWithoutExtension
                if (file.extension == "java") {
                    val field = Regex("""^\s*(?:(?:private|public|protected|volatile|static)\s+)*static\s+(?:volatile\s+)?(?!final|class|void|synchronized)[\w<>\[\], .]+\s(\w+)\s*(?:=.*)?;""")
                    val held = Regex("""^\s*(?:private |public )?static final (?:Map|Set|List|HashMap|HashSet|ArrayList|LruCache|Atomic\w+|ConcurrentHashMap)<?.*\s(\w+)\s*=\s*new""")
                    file.forEachLine { line -> (field.find(line) ?: held.find(line))?.let { found += "$owner.${it.groupValues[1]}" } }
                } else {
                    var inObject = -1
                    file.forEachLine { line ->
                        val indent = line.length - line.trimStart().length
                        if (inObject >= 0 && line.isNotBlank() && indent <= inObject && line.trim() == "}") inObject = -1
                        if (inObject < 0 && Regex("""^\s*(?:\w+ )*(?:companion )?object\b[^=]*\{\s*$""").containsMatchIn(line) && "= object" !in line && "return object" !in line) inObject = indent
                        else if (inObject >= 0 && indent == inObject + 4) {
                            val changing = Regex("""^\s*(?:@\w+ )*(?:\w+ )*?(?:lateinit )?var (\w+)""").find(line)
                                ?: Regex("""^\s*(?:@\w+ )*(?:\w+ )*?val (\w+).*(?:MutableStateFlow|mutableStateOf|mutableStateMapOf|mutableMapOf|HashMap|HashSet|ArrayList|LruCache|Atomic\w+|CopyOnWrite\w+)\b.*\(""").find(line)
                            changing?.let { found += "$owner.${it.groupValues[1]}" }
                        }
                    }
                }
            }
        }
        val news = found - KNOWN.keys
        assertEquals("new state for the whole process: bind it to the SessionMark, then add it to KNOWN with how", emptySet<String>(), news)
        assertEquals("gone from the code: take it out of KNOWN", emptySet<String>(), KNOWN.keys - found)
    }

    private companion object {
        val KNOWN: Map<String, String> = buildMap {
            fun known(why: String, vararg names: String) = names.forEach { put(it, why) }
            known("kept with the mark it is of, see ComposerDrafts", "ComposerState.kept", "ComposerState.held")
            known("only that something changed, not what", "ComposerState.count", "PhoneCalLinks.ownRounds", "PhoneCalLinks.rounds")
            known("the password being typed, before there is a login; goes when the login ends or is called off", "LoginScreen.secret")
            known("holds the uploads per repository; each batch is pinned to its login", "AttachHub.hubs")
            known("follows the store, which is emptied with the login; what it starts is pinned", "LegacyLocation.watching", "LegacyWidget.watching", "WebPagesFeature.watching")
            known("by the mark they are of, see Errand.Mine and TriggerWishes", "Errand.running", "Errand.shown", "HaTriggerLine.wishes", "PhoneCalSettings.counts", "TidySettings.now")
            known("pinned to its login, and only taken over by a popup that kept its key for the same person", "QuickAddActivity.lastAdding")
            known("only the names of notifications and when they came or went, to know when the summary of the group can go; never shown", "Ringing.fresh", "Ringing.gone")
            known("per window of the app: the list for spoken tasks goes to that window, whose recorder takes the mark at the tap", "VoiceInApp.windows")
            known("the refresh button: a round carries its mark, and only that login's next tap joins it", "WidgetRefresh.running", "WidgetRefresh.forJob")
            known("which tap was undone already (task and moment), so that an old row does it no second time; it brings nothing back", "ActionReceiver.UNDONE")
            known("only that something goes on, to keep the app awake; the work itself is pinned to its login", "Aftermath.going", "Aftermath.asked", "Aftermath.planned", "Aftermath.began", "Aftermath.resumed", "Aftermath.job")
            known("only that job 102 is planned or running; what it sends is of who is there by then", "SyncJobService.flushing", "SyncJobService.planned")
            known("the id of a task or a screen to open: a task the phone does not have opens nothing", "OpenRequests.pending", "OpenRequests.waiting")
            known("only a moment to look again: it fetches the tasks of who is there by then, and keeps nothing", "AiDurationFeature.watch")
            known("where this phone is and whether it is driving, nothing of an account", "DriveState.detector", "DriveState.snoozed", "DriveState.shown", "DriveState.where",
                "DriveState.gotFix", "DriveState.watchedSince", "DriveState.silent", "DriveState.opened")
            known("goes when the login may not return (SyncHooks.accountWiped); what is in it is only given back to the screens of the same person (Shell, whose)", "BigState.waiting")
            known("the last news this phone showed; what goes to the account is bound in AccountNews", "NewsBlock.held")
            known("of this installation of the app, for one Firebase project", "FirebasePush.known", "FirebasePush.waiters")
            known("a message on the screen: of the login it was first shown to, and it goes with that (Tell.Note.isFor)", "Tell.said")
            known("marks for the question windows that are open now, nothing of an account in them; each goes with its window", "Tell.windows")
            known("only that a drawing was asked for: it draws for who is there by then", "WidgetDraw.asked")
            known("only how often an appointment beside the list was tapped, not which", "CalendarFocus.asked")
            known("of this start of the app", "StartTimer.processStart", "StartTimer.firstFrame", "StartTimer.fullyDrawn", "AppLocale.chosen", "AppLocale.told", "WebHost.live")
            known("wiring: the one instance, hooks, threads, and what a test puts in the place of the phone",
                "TickCore.setup", "TickCore.instance", "NoticeBoard.texts", "NewsSeen.account", "PlaceMap.screen",
                "SyncHooks.afterSync", "SyncHooks.afterPeriodic", "SyncHooks.accountWiped", "SyncHooks.takenOver", "SyncHooks.keyReplaced", "SyncHooks.loggedIn", "SyncHooks.appFront",
                "LegacyLocation.worker", "LegacyLocation.application", "LegacyLocation.installed", "LegacyLocation.watchDelayMs", "LegacyLocation.applyPlaces",
                "LegacyTasks.override", "LegacyTasks.own",
                "LegacyWidget.source", "LegacyWidget.debounceMs", "LegacyWidget.redraw", "LegacyWidget.worker", "LegacyWidget.application", "LegacyWidget.installed",
                "LegacyPhone.worker", "LegacyPhone.application", "LegacyPhone.installed",
                "NewsBlock.reader", "AttachUploads.io", "PlaceScreen.locate", "PlaceBar.read", "NeededRights.read", "DriveState.clock", "DriveState.locations",
                "QuickAddActivity.voice", "QuickAddActivity.files", "Geo.testClient", "Road.testClient", "Road.testLocation", "WidgetRefresh.waitMs", "WidgetRefresh.openMs", "WidgetDraw.thread", "WidgetDraw.holdMs", "WidgetAfter.pool", "Aftermath.pool", "Aftermath.resume", "Tell.hosts", "Tell.present", "Tell.word", "Updates.fetcher", "TickPushService.onSealed", "TickPushService.onAddress")
        }
    }
}
