package nl.detussenpartij.tick.core.pickers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

/** The time picker's state: the hour, then the minutes per five, or a typed time read as generously as the web app does. */
class TimePickerStateTest {
    @Test fun `an hour keeps the minutes and goes on to the minutes`() {
        val state = TimePickerState(LocalTime.of(9, 30))
        assertEquals(TimeTab.HOUR, state.tab)
        state.pickHour(14)
        assertEquals(LocalTime.of(14, 30), state.time)
        assertEquals(TimeTab.MINUTE, state.tab)
        state.pickMinute(45)
        assertEquals(LocalTime.of(14, 45), state.time)
        // The minutes stay on the screen: another tap is another choice.
        assertEquals(TimeTab.MINUTE, state.tab)
    }

    @Test fun `the minutes go by five, with the minute there is`() {
        assertEquals((0..55 step 5).toList(), TimePickerState(LocalTime.of(9, 30)).minutes)
        val odd = TimePickerState(LocalTime.of(9, 47)).minutes
        assertEquals(13, odd.size)
        assertEquals(listOf(40, 45, 47, 50), odd.subList(8, 12))
        assertEquals((0..23).toList(), TimePickerState(LocalTime.NOON).hours)
    }

    @Test fun `seconds are dropped`() {
        assertEquals(LocalTime.of(9, 5), TimePickerState(LocalTime.of(9, 5, 59, 123)).time)
    }

    @Test fun `a typed time is read generously`() {
        val cases = mapOf(
            "7" to LocalTime.of(7, 0), "715" to LocalTime.of(7, 15), "7.15" to LocalTime.of(7, 15), "7:15" to LocalTime.of(7, 15),
            "1915" to LocalTime.of(19, 15), "19:15" to LocalTime.of(19, 15), " 0:05 " to LocalTime.of(0, 5), "23 59" to LocalTime.of(23, 59),
        )
        for ((typed, time) in cases) {
            val state = TimePickerState(LocalTime.NOON)
            state.toggleType()
            state.type(typed)
            assertTrue(typed, state.commit())
            assertEquals(typed, time, state.time)
            assertEquals(TimeTab.HOUR, state.tab)
        }
    }

    @Test fun `what is not a time stays in the field with a message`() {
        for (typed in listOf("", "25", "7:75", "half past", "12345", "-1")) {
            val state = TimePickerState(LocalTime.of(8, 0))
            state.toggleType()
            state.type(typed)
            assertFalse(typed, state.commit())
            assertTrue(state.invalid)
            assertEquals(TimeTab.TYPE, state.tab)
            assertEquals(LocalTime.of(8, 0), state.time)
            // Typing on takes the message away.
            state.type("9")
            assertFalse(state.invalid)
        }
    }

    @Test fun `the typing field starts with the time there is`() {
        val state = TimePickerState(LocalTime.of(7, 5))
        state.toggleType()
        assertEquals("07:05", state.typed)
        assertEquals(TimeTab.TYPE, state.tab)
        state.toggleType()
        assertEquals(TimeTab.HOUR, state.tab)
        // Back at the grid nothing is waiting to be taken over.
        assertTrue(state.commit())
        assertEquals(LocalTime.of(7, 5), state.time)
    }

    @Test fun `setting a time shows the hours again`() {
        val state = TimePickerState(LocalTime.of(7, 5))
        state.toggleType()
        state.type("nonsense")
        state.commit()
        state.set(LocalTime.of(19, 0))
        assertEquals(LocalTime.of(19, 0), state.time)
        assertEquals(TimeTab.HOUR, state.tab)
        assertFalse(state.invalid)
    }

    @Test fun `out of range taps are kept on the clock`() {
        val state = TimePickerState(LocalTime.NOON)
        state.pickHour(40)
        state.pickMinute(-3)
        assertEquals(LocalTime.of(23, 0), state.time)
    }

    @Test fun `a time being typed survives a rotation`() {
        val state = TimePickerState(LocalTime.of(21, 40))
        state.toggleType()
        state.type("99")
        state.commit()
        val back = TimePickerState.Saver.roundTrip(state)
        assertEquals(LocalTime.of(21, 40), back.time)
        assertEquals(TimeTab.TYPE, back.tab)
        assertEquals("99", back.typed)
        assertTrue(back.invalid)
    }
}
