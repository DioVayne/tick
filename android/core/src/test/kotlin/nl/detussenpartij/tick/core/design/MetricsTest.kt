package nl.detussenpartij.tick.core.design

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Test

class MetricsTest {
    @Test fun `text follows the text size setting`() {
        assertEquals(16.sp, TickTypography(TextSize.M).body.fontSize)
        assertEquals(15.sp, TickTypography(TextSize.M).row.fontSize)
        assertEquals(20.sp, TickTypography(TextSize.M).title.fontSize)
        assertEquals(14.sp, TickTypography(TextSize.S).body.fontSize)
        assertEquals(25.sp, TickTypography(TextSize.XL).title.fontSize)
        assertEquals(TickTypography().body.fontSize, TickTypography(TextSize.M).body.fontSize)
    }

    @Test fun `row padding follows the spacing setting`() {
        assertEquals(0.dp, TickSpacing(RowDensity.Compact).rowPad)
        assertEquals(2.dp, TickSpacing(RowDensity.Normal).rowPad)
        assertEquals(8.dp, TickSpacing(RowDensity.Roomy).rowPad)
        assertEquals(TickSpacing().rowPad, TickSpacing(RowDensity.Normal).rowPad)
    }
    @Test fun `the stored theme is read back, and an unknown word follows the phone`() {
        assertEquals(ThemeMode.Dark, PrefsLookStore.parse("dark"))
        assertEquals(ThemeMode.Light, PrefsLookStore.parse("Light"))
        assertEquals(ThemeMode.Auto, PrefsLookStore.parse(null))
        assertEquals(ThemeMode.Auto, PrefsLookStore.parse("sepia"))
        val look = MemoryLookStore()
        assertEquals(ThemeMode.Auto, look.mode.value)
        look.setMode(ThemeMode.Dark)
        assertEquals(ThemeMode.Dark, look.mode.value)
    }
}
