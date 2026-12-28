package nl.detussenpartij.tick.ui

import nl.detussenpartij.tick.core.feature.BuildFlags
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.KeepsUnsent
import nl.detussenpartij.tick.core.taskedit.AfterCreate
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.account.AccountFeature
import nl.detussenpartij.tick.feature.ai.AiFeature
import nl.detussenpartij.tick.feature.aiduration.AiDurationFeature
import nl.detussenpartij.tick.feature.aimanager.AiManagerFeature
import nl.detussenpartij.tick.feature.attachments.AttachmentsFeature
import nl.detussenpartij.tick.feature.background.BackgroundFeature
import nl.detussenpartij.tick.feature.lists.ListsFeature
import nl.detussenpartij.tick.feature.detail.DetailFeature
import nl.detussenpartij.tick.feature.settings.SettingsFeature
import nl.detussenpartij.tick.feature.tasks.TasksFeature
import nl.detussenpartij.tick.feature.push.PushFeature
import nl.detussenpartij.tick.feature.reminders.RemindersFeature
import nl.detussenpartij.tick.feature.battery.BatteryFeature
import nl.detussenpartij.tick.feature.placecheck.PlaceCheckFeature
import nl.detussenpartij.tick.feature.places.PlacesFeature
import nl.detussenpartij.tick.feature.road.RoadFeature
import nl.detussenpartij.tick.feature.today.TodayFeature
import nl.detussenpartij.tick.feature.agendapick.AgendaPickFeature
import nl.detussenpartij.tick.feature.quickadd.QuickAddFeature
import nl.detussenpartij.tick.feature.webpages.WebPagesFeature
import nl.detussenpartij.tick.feature.widget.WidgetFeature
import nl.detussenpartij.tick.feature.calendar.CalendarFeature
import nl.detussenpartij.tick.feature.makesmaller.MakeSmallerFeature
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.feature.phone.PhoneFeature
import nl.detussenpartij.tick.feature.phonecal.PhoneCalFeature
import nl.detussenpartij.tick.feature.updates.UpdatesFeature
import nl.detussenpartij.tick.feature.condall.CondAllFeature
import nl.detussenpartij.tick.feature.drive.DriveFeature
import nl.detussenpartij.tick.feature.hatrigger.HaTriggerFeature
import nl.detussenpartij.tick.feature.voice.VoiceFeature
import nl.detussenpartij.tick.feature.celebrate.CelebrateFeature
import nl.detussenpartij.tick.feature.share.ShareFeature
import nl.detussenpartij.tick.feature.sharedlists.SharedListsFeature
import nl.detussenpartij.tick.feature.timeprefs.TimePrefsFeature
import nl.detussenpartij.tick.feature.devices.DevicesFeature
import nl.detussenpartij.tick.feature.help.HelpFeature
import nl.detussenpartij.tick.feature.news.NewsFeature
import nl.detussenpartij.tick.feature.welcome.WelcomeFeature

/**
 * Every feature of the app, one line each. This list and the feature's own package are the only places that know
 * a feature exists: to add one, make `feature/<id>/` with an object that implements [Feature] and add it here.
 *
 * Every feature has a name and one line that says what it does (`Feature.name`, `Feature.about`): that is what its
 * switch in Settings → Features shows, never its id (FeatureListTest checks it). The order here is the order the
 * features are started in; the order of the switches is `FeatureOrder` in feature/settings.
 */
object FeatureList {
    /** The features that keep something on the phone that the server does not have: asked before anything throws it away. */
    val keeps: List<KeepsUnsent> get() = all.filterIsInstance<KeepsUnsent>()

    /** The features that do something with a new task once the server has it. */
    val afterCreates: List<AfterCreate> get() = all.filterIsInstance<AfterCreate>()

    val all: List<Feature> = listOf(
        AccountFeature,
        TodayFeature,
        TasksFeature,
        ListsFeature,
        DetailFeature,
        SettingsFeature,
        RemindersFeature,
        PushFeature,
        // Place alerts and what belongs to them (milestone 4B)
        PlacesFeature,
        RoadFeature,
        BatteryFeature,
        PlaceCheckFeature,
        // The widget, Quick add and the agenda picker of the old app (milestone 4A)
        WidgetFeature,
        QuickAddFeature,
        AgendaPickFeature,
        // The Calendar and Tidy up (milestone 5)
        CalendarFeature,
        ManagerFeature,
        // Calendars on this phone, voice add, the update check and what the phone must allow (milestone 4C)
        PhoneFeature,
        PhoneCalFeature,
        VoiceFeature,
        UpdatesFeature,
        // The settings that live on the account: time, and the devices of the account (milestone 6A)
        TimePrefsFeature,
        DevicesFeature,
        // The Tick's own pages inside the app, for the rarely used screens (core/web)
        WebPagesFeature,
        // Sharing: lists and tasks with others, and the small party of a tick (milestone 5)
        SharedListsFeature,
        ShareFeature,
        CelebrateFeature,
        // The remaining lines of a task's timeline (milestone 5C); the place line is in PlacesFeature
        HaTriggerFeature,
        CondAllFeature,
        // What Tick does with AI, on a Tick that offers it: how long a task takes
        AiDurationFeature,
        MakeSmallerFeature,
        AiFeature,
        AiManagerFeature,
        // Driving mode (milestone 5C)
        DriveFeature,
        // Photos and files with a task (milestone 5C)
        AttachmentsFeature,
        // The photo of the account behind the lists
        BackgroundFeature,
        // What's new on top of Settings, and Help in the menu (milestone 6)
        NewsFeature,
        HelpFeature,
        // The walk past the permissions after logging in (milestone 6D)
        WelcomeFeature,
    )

    /** The screen the app opens on: all tasks, as the web app does (`/` without a page behind it, public/store.js). */
    val START: Screen.Destination = ShellNav.screen(TaskView.All)

    /**
     * Ids of features the Google Play build does not contain: Play does not allow them, or they would need a new
     * Data safety form (docs/native-plan.md, "Feature switches"). An id nobody registered yet is harmless.
     */
    val PLAY_LEAVES_OUT: Set<String> = setOf("voice", "road", "updates")

    fun buildFlags(playStore: Boolean) = BuildFlags(playStore = playStore, compiledOut = if (playStore) PLAY_LEAVES_OUT else emptySet())
}
