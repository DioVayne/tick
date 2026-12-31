package nl.detussenpartij.tick.screenshots

import nl.detussenpartij.tick.core.places.MapAccess
import nl.detussenpartij.tick.core.data.TickRepository
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import androidx.compose.runtime.Composable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.sp
import nl.detussenpartij.tick.core.places.MapPin
import nl.detussenpartij.tick.core.places.PlaceMap
import nl.detussenpartij.tick.core.places.PlaceMapControl
import nl.detussenpartij.tick.core.places.PlaceMapDriver
import nl.detussenpartij.tick.core.places.PlaceMapPhase
import nl.detussenpartij.tick.core.places.Spot

/**
 * A map for the tests: a JVM has no page host to draw the real one. It keeps what the app asked of it, and [push] is
 * the user who slides it. Set it with [use]; it takes itself away again.
 */
internal class FakeMap(var phase: PlaceMapPhase = PlaceMapPhase.SHOWN) : PlaceMapDriver {
    var pin = MapPin(52.1, 5.1, moved = false)
    var metres = 0

    /** How large it was drawn last, in dp. */
    var size = DpSize.Zero
    var circles = emptyList<Spot>()
    val controls = ArrayList<PlaceMapControl>()

    fun push(lat: Double, lng: Double) {
        pin = MapPin(lat, lng, moved = true)
    }

    override fun show(lat: Double, lng: Double) {
        pin = MapPin(lat, lng, moved = false)
    }

    override fun radius(metres: Int) {
        this.metres = metres
    }

    override fun others(places: List<Spot>) {
        circles = places
    }

    override suspend fun pin(): MapPin = pin

    /** The map is there while [work] runs; with [repo] only while that has one for its login, as the app does (`WebPagesFeature`). */
    fun use(repo: TickRepository? = null, work: () -> Unit) {
        val before = PlaceMap.screen
        val draw: @Composable (PlaceMapControl, Modifier) -> Unit = { control, modifier ->
            LaunchedEffect(control) {
                controls += control
                control.driver = this@FakeMap.takeIf { phase == PlaceMapPhase.SHOWN }
                control.phase = phase
            }
            val density = LocalDensity.current
            Box(modifier.onSizeChanged { size = with(density) { DpSize(it.width.toDp(), it.height.toDp()) } }.background(Color(0xFFDCE8D4)), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    for (i in 1..5) {
                        drawLine(Color.White, Offset(0f, size.height * i / 6), Offset(size.width, size.height * (i - 0.7f) / 6), 14f)
                        drawLine(Color.White, Offset(size.width * i / 6, 0f), Offset(size.width * (i - 0.5f) / 6, size.height), 14f)
                    }
                    drawCircle(Color(0x332563EB), 60.dp.toPx())
                    drawCircle(Color(0xFF2563EB), 60.dp.toPx(), style = Stroke(2.dp.toPx()))
                }
                Text("\uD83D\uDCCD", fontSize = 30.sp)
            }
        }
        PlaceMap.screen = draw.takeIf { repo == null }
        val follow = CoroutineScope(Dispatchers.Unconfined)
        if (repo != null) follow.launch { repo.mapAccess.collect { PlaceMap.screen = draw.takeIf { _ -> it == MapAccess.YES } } }
        try {
            work()
        } finally {
            follow.cancel()
            PlaceMap.screen = before
        }
    }
}
