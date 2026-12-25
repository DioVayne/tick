package nl.detussenpartij.tick.core.pickers

import nl.detussenpartij.tick.logic.Repeat
import nl.detussenpartij.tick.logic.RepeatUnit
import nl.detussenpartij.tick.logic.Rhythm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek

/**
 * A repeat rule in words. The texts here are the English ones of public/i18n.js with the variables numbered as
 * `tools/i18n-android.mjs` numbers them; that the app's real texts give the same sentences (in both languages) is
 * checked in `:tick` (EditPartsTest).
 */
class RepeatTextTest {
    private val strings = mutableListOf<String>()

    private fun id(text: String): Int = strings.size.also { strings += text }

    private fun pair(one: String, many: String) = OneOrMany(id(one), id(many))

    private val texts = RepeatTexts(
        minutely = pair("Every minute", "Every %1\$s minutes"),
        hourly = pair("Every hour", "Every %1\$s hours"),
        daily = pair("Every day", "Every %1\$s days"),
        weekly = pair("Every week on %1\$s", "Every %1\$s weeks on %2\$s"),
        monthly = pair("Every month on %1\$s", "Every %1\$s months on %2\$s"),
        yearly = pair("Every year on %1\$s", "Every %1\$s years on %2\$s"),
        theDay = id("the %1\$s"),
        theNthWeekday = id("the %1\$s %2\$s"),
        date = id("%1\$s %2\$s"),
        last = id("last"),
        until = id("%1\$s, until %2\$s %3\$s %4\$s"),
        untilTime = id("%1\$s, until %2\$s %3\$s %4\$s %5\$s"),
        weekdaysShort = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").map(::id),
        weekdaysLong = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday").map(::id),
        monthsShort = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec").map(::id),
        units = mapOf(
            RepeatUnit.MINUTE to pair("minute", "minutes"), RepeatUnit.HOUR to pair("hour", "hours"), RepeatUnit.DAY to pair("day", "days"),
            RepeatUnit.WEEK to pair("week", "weeks"), RepeatUnit.MONTH to pair("month", "months"), RepeatUnit.YEAR to pair("year", "years"),
        ),
        none = id("Does not repeat"), custom = id("Custom…"), count = id("Number"), unit = id("Unit"), weekdays = id("Weekdays"),
        monthlyOn = id("Monthly on"), optDay = id("on the %1\$s"), optNth = id("on the %1\$s %2\$s"), every = id("Every"), done = id("Done"),
        repeat = id("Repeat"), ends = id("Until"), endsTime = id("Until time"), endsHint = id("Empty: keeps repeating"),
    )

    private fun words(language: String = "en") = RepeatText(texts, language) { id, args -> String.format(strings[id], *args) }

    private fun describe(rule: String) = words().describe(rule, NOW, AMSTERDAM)

    @Test fun `a rule in a sentence`() {
        assertEquals("Every minute", describe("FREQ=MINUTELY"))
        assertEquals("Every 15 minutes", describe("FREQ=MINUTELY;INTERVAL=15"))
        assertEquals("Every 2 hours", describe("FREQ=HOURLY;INTERVAL=2"))
        assertEquals("Every day", describe("FREQ=DAILY"))
        assertEquals("Every 3 days", describe("FREQ=DAILY;INTERVAL=3"))
        assertEquals("Every week on Mon, Wed, Fri", describe("FREQ=WEEKLY;BYDAY=MO,WE,FR"))
        assertEquals("Every 2 weeks on Wed", describe("FREQ=WEEKLY;INTERVAL=2"))
        assertEquals("Every month on the 9th", describe("FREQ=MONTHLY"))
        assertEquals("Every month on the 31st", describe("FREQ=MONTHLY;BYMONTHDAY=31"))
        assertEquals("Every 3 months on the 2nd Wed", describe("FREQ=MONTHLY;INTERVAL=3;BYDAY=2WE"))
        assertEquals("Every month on the last Fri", describe("FREQ=MONTHLY;BYDAY=-1FR"))
        assertEquals("Every year on 9 Jan", describe("FREQ=YEARLY"))
        assertEquals("Every 5 years on 9 Jan", describe("FREQ=YEARLY;INTERVAL=5"))
    }

    @Test fun `the end of a rule comes after it`() {
        assertEquals("Every day, until 31 Dec 2030", describe("FREQ=DAILY;UNTIL=20301231"))
        assertEquals("Every 2 hours, until 10 Jan 2030 18:05", describe("FREQ=HOURLY;INTERVAL=2;UNTIL=20300110T180500"))
        assertEquals("Every week on Wed, until 1 Mar 2031", describe("FREQ=WEEKLY;UNTIL=20310301"))
    }

    @Test fun `what is not a rule has no sentence`() {
        assertNull(describe("every now and then"))
        assertNull(describe(""))
    }

    @Test fun `the quick choices write the weekday in full`() {
        val quick = Repeat.quickRules(NOW, AMSTERDAM).map { words().quick(it) }
        assertEquals(
            listOf("Every day", "Every week on Wednesday", "Every 2 weeks on Wednesday", "Every month on the 9th", "Every month on the 2nd Wednesday", "Every year on 9 Jan"),
            quick,
        )
        assertEquals("Every week on Mon, Sun", words().rhythm(Rhythm.Weeks(1, listOf(DayOfWeek.MONDAY, DayOfWeek.SUNDAY))))
    }

    @Test fun `ordinals follow the language`() {
        val en = words("en")
        assertEquals(listOf("1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "22nd", "23rd", "31st"), listOf(1, 2, 3, 4, 11, 12, 13, 21, 22, 23, 31).map(en::ordinal))
        assertEquals("last", en.ordinal(-1))
        val nl = words("nl")
        assertEquals(listOf("1e", "2e", "8e", "31e"), listOf(1, 2, 8, 31).map(nl::ordinal))
        // Any other language reads like English, as the texts do.
        assertEquals("3rd", words("de").ordinal(3))
    }

    @Test fun `the words of the Custom panel`() {
        val words = words()
        assertEquals("week", words.unit(RepeatUnit.WEEK, 1))
        assertEquals("weeks", words.unit(RepeatUnit.WEEK, 2))
        // An empty number field reads as more than one, as the web app does.
        assertEquals("minutes", words.unit(RepeatUnit.MINUTE, 0))
        assertEquals("on the 15th", words.onDay(15))
        assertEquals("on the 3rd Tue", words.onWeekday(3, DayOfWeek.TUESDAY))
        assertEquals("on the last Sun", words.onWeekday(-1, DayOfWeek.SUNDAY))
        assertEquals("Sat", words.shortDay(DayOfWeek.SATURDAY))
        assertEquals("Saturday", words.longDay(DayOfWeek.SATURDAY))
        assertEquals("Dec", words.shortMonth(12))
    }

    @Test fun `times are written with two digits`() {
        assertEquals("07:05", RepeatText.clock(7, 5))
        assertEquals("23:59", RepeatText.clock(23, 59))
        assertEquals("00:00", RepeatText.clock(0, 0))
    }
}
