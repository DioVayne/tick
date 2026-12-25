package nl.detussenpartij.tick.screenshots

import androidx.activity.ComponentActivity
import com.github.takahirom.roborazzi.captureRoboImage
import nl.detussenpartij.tick.AgendaPickSample
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.TimeZone

/** The grid with your calendars of Quick add: an appointment of several days, and titles with an emoji where they are cut. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class AgendaPickScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))

    @Test fun `the grid of the calendars`() {
        val zone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Amsterdam"))
        try {
            for (lang in listOf("en", "nl")) for (night in listOf(false, true)) draw(lang, night)
        } finally {
            TimeZone.setDefault(zone)
        }
    }

    private fun draw(lang: String, night: Boolean) {
        RuntimeEnvironment.setQualifiers("+$lang-w411dp-h891dp-${if (night) "night" else "notnight"}-420dpi")
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val activity = controller.get()
            val nl = lang == "nl"
            val titles = if (nl) arrayOf("Verjaardag🎂🎂🎂🎂🎂🎂🎂🎂🎂🎂", "Familie👨‍👩‍👧👨‍👩‍👧👨‍👩‍👧👨‍👩‍👧👨‍👩‍👧👨‍👩‍👧", "Vakantie🇳🇱🇳🇱🇳🇱🇳🇱🇳🇱🇳🇱🇳🇱") else arrayOf("Birthday🎂🎂🎂🎂🎂🎂🎂🎂🎂🎂", "Family👨‍👩‍👧👨‍👩‍👧👨‍👩‍👧👨‍👩‍👧👨‍👩‍👧👨‍👩‍👧", "Holiday🇳🇱🇳🇱🇳🇱🇳🇱🇳🇱🇳🇱🇳🇱")
            activity.setContentView(AgendaPickSample.grid(activity, if (nl) "Workshopweek" else "Workshop week", titles))
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            // Its text has a fixed size, as in the old app: the same with -PlargeText.
            activity.window.decorView.captureRoboImage(File(LargeText.dir(dir), "agendapick-$lang-${if (night) "dark" else "light"}.png"))
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
