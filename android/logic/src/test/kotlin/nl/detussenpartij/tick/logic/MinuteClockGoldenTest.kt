package nl.detussenpartij.tick.logic

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** [MinuteClock] against public/clock.js (golden/clock.json). */
class MinuteClockGoldenTest {
    private val golden = Golden.load("clock")

    /** `msToNextMinute`. */
    @Test fun next() = golden.each("next") { c ->
        c.expect(MinuteClock.msToNextMinute(Instant.ofEpochMilli((c["ms"] as JsonPrimitive).content.toLong())))
    }

    /**
     * `createClock`, with time and timer in our own hand: the steps of `runClock` in tools/golden.mjs, and after every
     * step who was called (with what), how many listeners failed and when the timer is due.
     */
    @Test fun runs() = golden.each("runs") { c ->
        var t = c.instant("start").toEpochMilli()
        var zone = c.zone()
        var pending: Pair<Long, () -> Unit>? = null
        var events = mutableListOf<List<Any>>()
        var errors = 0
        val fns = HashMap<String, (MinuteClock.Tick) -> Unit>()
        val offs = HashMap<String, () -> Unit>()
        val clock = MinuteClock(
            now = { Instant.ofEpochMilli(t) },
            zone = { zone },
            setTimer = { ms, run -> pending = t + ms to run; { pending = null } },
            onError = { errors++ },
        )
        fun text(s: JsonObject, key: String) = (s[key] as JsonPrimitive?)?.content

        fun subscribe(id: String, s: JsonObject?) {
            val fn = fns[id] ?: { tick: MinuteClock.Tick ->
                events.add(listOf(id, Golden.iso(tick.now), tick.newDay))
                s?.let { text(it, "drops") }?.let { offs[it]?.invoke() }
                s?.let { text(it, "adds") }?.let { if (it !in offs) subscribe(it, null) }
                if (Golden.truthy(s?.get("throws"))) throw IllegalStateException("broken")
            }
            fns[id] = fn
            offs[id] = clock.onMinute(fn)
        }

        val got = c["steps"].jsonArray.map { it.jsonObject }.map { s ->
            events = mutableListOf()
            errors = 0
            when (val step = text(s, "do")) {
                "start" -> clock.start()
                "stop" -> clock.stop()
                "check" -> clock.check()
                "advance" -> {
                    val end = t + text(s, "ms")!!.toLong()
                    while (true) {
                        val p = pending?.takeIf { it.first <= end } ?: break
                        pending = null
                        t = maxOf(t, p.first) // a timer that is overdue after a sleep runs now
                        p.second()
                    }
                    t = end
                }
                "sleep" -> t += text(s, "ms")!!.toLong()
                "on" -> subscribe(text(s, "id")!!, s)
                "off" -> offs[text(s, "id")]?.invoke()
                "zone" -> zone = ZoneId.of(text(s, "zone"))
                else -> throw AssertionError("unknown step $step")
            }
            mapOf("events" to events, "errors" to errors, "timerAt" to pending?.let { Golden.iso(Instant.ofEpochMilli(it.first)) })
        }
        c.expect(got)
    }
}
