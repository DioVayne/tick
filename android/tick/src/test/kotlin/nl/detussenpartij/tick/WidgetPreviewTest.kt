package nl.detussenpartij.tick

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.xmlpull.v1.XmlPullParser

/** What the phone shows of the widget before it is on the home screen: the widget itself, with invented tasks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetPreviewTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    private fun of(name: String): Int = app.resources.getXml(R.xml.widget_info).use { xml ->
        while (xml.next() != XmlPullParser.START_TAG) Unit
        xml.getAttributeResourceValue("http://schemas.android.com/apk/res/android", name, 0)
    }

    /** As a launcher draws it: from the layout alone, no code of the app. */
    private fun drawn(): View {
        assertNotEquals("the chooser has something to draw", 0, of("previewLayout"))
        val view = RemoteViews(app.packageName, of("previewLayout")).apply(app, FrameLayout(app))
        val dp = app.resources.displayMetrics.density
        view.measure(View.MeasureSpec.makeMeasureSpec((300 * dp).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((230 * dp).toInt(), View.MeasureSpec.EXACTLY))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        return view
    }

    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    @Test fun `the chooser shows the widget with invented tasks, in both languages, in light and dark`() {
        val grounds = HashSet<Int>()
        for (lang in listOf("en", "nl")) for (night in listOf("notnight", "night")) {
            RuntimeEnvironment.setQualifiers("+$lang-w411dp-h891dp-$night-420dpi")
            val view = drawn()
            val texts = all(view).filterIsInstance<TextView>()
            val says = texts.map { it.text.toString() }
            for (task in listOf(R.string.nat_preview_task_short, R.string.nat_preview_task_long, R.string.nat_preview_task_work)) assertTrue("$lang $night: $says", app.getString(task) in says)
            for (text in texts) assertTrue("in view: ${text.text}", text.height > 0 && text.layout.height <= text.height)
            assertTrue("the circles, the plus and refresh", all(view).filterIsInstance<ImageView>().size >= 5)
            val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(picture))
            grounds += picture.getPixel(view.width / 2, 8)
            val ink = texts.first { it.text.toString() == app.getString(R.string.nat_preview_task_short) }.currentTextColor
            assertEquals(app.getColor(R.color.widget_text), ink)
        }
        assertEquals("light and dark each have their own ground", 2, grounds.size)
    }

    @Test fun `and says in a line what it is`() {
        assertNotEquals(0, of("description"))
        assertTrue(app.getString(of("description")).length in 20..90)
    }
}
