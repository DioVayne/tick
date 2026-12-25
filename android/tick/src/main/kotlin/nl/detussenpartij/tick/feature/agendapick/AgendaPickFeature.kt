package nl.detussenpartij.tick.feature.agendapick

import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext

/**
 * "Pick in your agenda": choosing the reminder of a new task in a grid of days with the appointments of your linked
 * calendars, in Quick add. The work is the code of the old app (`src/main/java`: AgendaPicker, AgendaPickView,
 * AgendaGrid, AgendaLayout); the appointments come from the server through the data layer
 * (`POST /api/calendar/refresh`).
 *
 * It only exists on a Tick that offers calendars (`calendarFeeds` in the server's settings). Without it, or switched
 * off (Settings → Features), "Remind me…" in Quick add opens the plain date and time pickers and the server is not
 * asked for appointments. The window of Quick add runs without the registry of features having started anything, so
 * it reads the two layers itself (QuickAddActivity.loadAgenda: the user's switch and the server's setting); this
 * object gives the feature its switch and keeps the rule in one place for the screens that come later.
 *
 * No block in Settings: the old app had none either (calendars are linked in the web app).
 */
object AgendaPickFeature : Feature {
    override val id = "agendapick"

    /** The server's setting that says calendars can be linked on this Tick. */
    const val SERVER_FLAG = "calendarFeeds"

    override fun available(ctx: FeatureContext): Boolean = ctx.server.flag(SERVER_FLAG)
}
