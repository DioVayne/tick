package nl.detussenpartij.tick.core.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** Reading a push of the server: the JSON of `Payload` in `src/push.ts`, as `test/fcm.test.ts` checks the server sends it. */
class NoticeTest {
    private val reminder = """{"title":"Call Sam","body":"About the trip","taskId":"t1","url":"/",
        "actions":[{"action":"done","title":"Klaar"},{"action":"snooze","title":"Over 1 uur"}],
        "check":true,"remindAt":"2030-01-07T09:00:00.000Z","to":"u1",
        "failed":{"offline":"geen verbinding","auth":"niet ingelogd","server":"serverfout {status}"}}"""

    @Test fun `a time reminder of the server`() {
        val n = Notice.fromPayload(reminder)!!
        assertEquals("t1", n.tag)
        assertEquals("Call Sam", n.title)
        assertEquals("About the trip", n.body)
        assertEquals(listOf(NoticeAction("done", "Klaar"), NoticeAction("snooze", "Over 1 uur")), n.actions)
        assertEquals(Instant.parse("2030-01-07T09:00:00Z"), n.remindInstant)
        assertTrue(n.isTimeReminder)
        assertEquals("u1", n.to)
        assertEquals("serverfout {status}", n.failed["server"])
        assertEquals("t1", n.openTask)
        assertFalse(n.openWhen)
    }

    @Test fun `the tag is the server's, else the task, the invitation, or tick`() {
        fun tag(json: String) = Notice.fromPayload(json)!!.tag
        assertEquals("overdue-t1", tag("""{"title":"x","taskId":"t1","tag":"overdue-t1"}"""))
        assertEquals("t1", tag("""{"title":"x","taskId":"t1"}"""))
        assertEquals("share-s1", tag("""{"title":"x","shareId":"s1"}"""))
        assertEquals("slist-l1", tag("""{"title":"x","listInviteId":"l1"}"""))
        assertEquals("tick", tag("""{"title":"x","body":"a test"}"""))
    }

    @Test fun `only a reminder at a fixed time counts as one the phone could show itself`() {
        // The daily overdue round and a trigger have their own tag: never mixed up with the alarm's reminder.
        assertFalse(Notice.fromPayload("""{"title":"x","taskId":"t1","tag":"overdue-t1","check":true,"remindAt":"2030-01-07T09:00:00.000Z"}""")!!.isTimeReminder)
        assertFalse(Notice.fromPayload("""{"title":"x","taskId":"t1","tag":"hatrigger-t1","check":true}""")!!.isTimeReminder)
        assertFalse(Notice.fromPayload("""{"title":"x","taskId":"t1"}""")!!.isTimeReminder)
    }

    @Test fun `a button this version does not know is left out, the rest shows`() {
        val n = Notice.fromPayload("""{"title":"x","taskId":"t1","actions":[{"action":"done","title":"Done"},{"action":"teleport","title":"Beam"},{"action":"free"},7]}""")!!
        assertEquals(listOf(NoticeAction("done", "Done")), n.actions)
    }

    @Test fun `a clash with the calendar opens the task with its time picker`() {
        val n = Notice.fromPayload(
            """{"title":"Clash","taskId":"t1","tag":"clash-t1","url":"/?task=t1&when=1","actions":[{"action":"reschedule","title":"Reschedule"},{"action":"free","title":"To free moment"}],
            "moved":{"text":"Moved to {when}","locale":"en","timeZone":"Europe/Amsterdam"}}""",
        )!!
        assertTrue(n.openWhen)
        assertEquals(Moved("Moved to {when}", "en", "Europe/Amsterdam"), n.moved)
        // Without a task of its own the target comes from the url.
        assertEquals("t9", Notice.fromPayload("""{"title":"x","url":"/?task=t9&geo=1"}""")!!.openTask)
        assertNull(Notice.fromPayload("""{"title":"x","url":"/?share=s1"}""")!!.openTask)
    }

    @Test fun `what is not a push of Tick gives nothing`() {
        assertNull(Notice.fromPayload(null))
        assertNull(Notice.fromPayload(""))
        assertNull(Notice.fromPayload("hello"))
        assertNull(Notice.fromPayload("[1,2]"))
        assertNull(Notice.fromPayload("""{"body":"no title"}"""))
        assertNull(Notice.fromPayload("""{"title":"  "}"""))
        assertNull(Notice.fromPayload("""{"title":7}"""))
    }

    @Test fun `a notice survives the trip through a notification`() {
        val n = Notice.fromPayload(reminder)!!.copy(occurrence = "2030-01-07T09:00:00.000Z", moved = Moved("a {when}", "nl", "UTC"), silent = true)
        assertEquals(n, Notice.fromJson(n.toJson()))
        assertNull(Notice.fromJson(null))
        assertNull(Notice.fromJson("{"))
        // A later version may add fields: an older app still reads what it knows.
        assertEquals("t", Notice.fromJson("""{"tag":"t","title":"x","colour":"red"}""")!!.tag)
    }

    @Test fun `the push config is there only when the server gives all of it`() {
        val full = """{"vapidPublicKey":"x","fcm":{"projectId":"tick-1","senderId":"123","apiKey":"AIzaTest","apps":{"nl.example.next":"1:123:android:abc","nl.example":"1:123:android:def"},"enc":1}}"""
        assertEquals(PushConfig("tick-1", "123", "AIzaTest", mapOf("nl.example.next" to "1:123:android:abc", "nl.example" to "1:123:android:def")), PushConfig.parse(full))
        assertNull(PushConfig.parse(null))
        assertNull(PushConfig.parse("not json"))
        assertNull(PushConfig.parse("""{"vapidPublicKey":"x"}"""))
        assertNull(PushConfig.parse("""{"fcm":null}"""))
        assertNull(PushConfig.parse("""{"fcm":{"projectId":"tick-1","senderId":"123","apiKey":"k","apps":{},"enc":1}}"""))
        assertNull(PushConfig.parse("""{"fcm":{"projectId":"","senderId":"123","apiKey":"k","apps":{"a.b":"1:2"},"enc":1}}"""))
        assertNull(PushConfig.parse("""{"fcm":{"projectId":"p","senderId":"123","apps":{"a.b":"1:2"},"enc":1}}"""))
    }

    @Test fun `a server that does not encrypt counts as one without push`() {
        fun config(enc: String) = PushConfig.parse("""{"fcm":{"projectId":"p","senderId":"123","apiKey":"k","apps":{"a.b":"1:2"}$enc}}""")
        assertEquals(PushConfig("p", "123", "k", mapOf("a.b" to "1:2")), config(""","enc":1"""))
        for (enc in listOf("", ""","enc":0""", ""","enc":2""", ""","enc":"1"""", ""","enc":true""", ""","enc":null""", ""","enc":[1]""")) assertNull(enc, config(enc))
    }
}
