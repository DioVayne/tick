package nl.detussenpartij.tick.core.notify

import kotlinx.serialization.json.JsonObject
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.testing.PushSeal
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.math.BigInteger

/** Opening a push: what the server closed opens to the letter, and anything else is nothing, never an error. */
class PushCryptoTest {
    /** A message of the contract with the server: [file] and its name in there, the phone's keys, how it goes and what it says. */
    private class Sample(val name: String, val keys: PushKeys, val sealed: String, val text: String)

    /**
     * Every message in every file of `resources/push-contract`: the server and the app test with the same ones. A file
     * that is added there takes part by itself. A message is an object with the phone's keys: the file itself, or one in it.
     */
    private val samples: List<Sample> by lazy {
        val files = File(javaClass.getResource("/push-contract")!!.toURI()).listFiles { f -> f.extension == "json" }!!.sorted()
        files.flatMap { file ->
            val whole = TickJson.parseToJsonElement(file.readText()) as JsonObject
            val found = (mapOf("itself" to whole) + whole).mapNotNull { (name, value) ->
                val o = (value as? JsonObject)?.takeIf { "uaPriv" in it } ?: return@mapNotNull null
                fun key(vararg names: String) = PushSeal.read(names.firstNotNullOf { o.text(it) })
                Sample(
                    "${file.name} $name", PushKeys(key("uaPriv"), key("p256dh", "uaPub"), key("auth")),
                    sealed = o.child("data")?.text("enc") ?: o.text("body")!!, text = o.text("json") ?: o.text("text")!!,
                )
            }
            assertTrue("${file.name} has no message", found.isNotEmpty())
            found
        }
    }

    private val keys = PushCrypto.newKeys()!!
    private val text = """{"title":"Water the plants 🌱","body":"Sanne: \"vóór 18:00\"","to":"u1"}"""

    @Test fun `the messages of the contract open to the letter - the server's and the example of RFC 8291`() {
        assertTrue(samples.map { it.name }.toString(), samples.map { it.name }.containsAll(listOf("fcm-sealed.json rfc8291", "fcm-sealed.json tick", "fcm-sealed-server.json itself")))
        for (s in samples) assertEquals(s.name, s.text, PushCrypto.open(s.sealed, s.keys))
        assertEquals("When I grow up, I want to be a watermelon", samples.first { "rfc8291" in it.name }.text)
        assertEquals("u1", Notice.fromPayload(samples.first { "fcm-sealed.json tick" == it.name }.let { PushCrypto.open(it.sealed, it.keys) })!!.to)
    }

    @Test fun `new keys have the sizes of the contract, are never the same and open what is closed for them`() {
        val made = List(60) { PushCrypto.newKeys()!! }
        for (k in made) {
            assertEquals(listOf(32, 65, 16), listOf(k.secret.size, k.publicKey.size, k.auth.size))
            assertEquals(4, k.publicKey[0].toInt())
            assertEquals(text, PushCrypto.open(PushSeal.seal(text, k), k))
        }
        assertEquals(60, made.map { PushCrypto.encode(it.secret) }.toSet().size)
        assertEquals(60, made.map { PushCrypto.encode(it.auth) }.toSet().size)
    }

    @Test fun `a number that begins with zeros still takes its 32 bytes, and one with a high first bit gets no byte more`() {
        // Both come by themselves: a zero in front once in 256 keys, for each of the three numbers.
        val zero = HashSet<String>()
        val high = HashSet<String>()
        var tried = 0
        while (zero.size < 3 || high.size < 3) {
            assertTrue("no luck in $tried keys", tried++ < 20_000)
            val k = PushCrypto.newKeys()!!
            assertEquals(listOf(32, 65), listOf(k.secret.size, k.publicKey.size))
            val first = mapOf("secret" to k.secret[0], "x" to k.publicKey[1], "y" to k.publicKey[33])
            val news = first.filter { (_, b) -> b.toInt() == 0 }.keys - zero + (first.filter { (_, b) -> b < 0 }.keys - high)
            if (news.isEmpty()) continue
            zero += first.filter { (_, b) -> b.toInt() == 0 }.keys
            high += first.filter { (_, b) -> b < 0 }.keys
            assertEquals("$first", text, PushCrypto.open(PushSeal.seal(text, k), k))
        }
    }

    @Test fun `what the server is told is written in the one way it takes`() {
        repeat(200) {
            val k = PushCrypto.newKeys()!!
            for ((bytes, length) in listOf(k.publicKey to 87, k.auth to 22)) {
                val written = PushCrypto.encode(bytes)
                assertEquals(length, written.length)
                assertTrue(written, Regex("[A-Za-z0-9_-]+").matches(written))
                assertEquals(written, PushSeal.write(PushSeal.read(written)))
                assertArrayEquals(bytes, PushCrypto.decode(written))
            }
        }
    }

    @Test fun `long, short and empty texts, with and without zeros behind them`() {
        for (length in listOf(0, 1, 15, 16, 17, 511, 512, 2966)) for (size in listOf(0, 512, 2967)) {
            val t = "é".repeat(length / 2) + "x".repeat(length % 2)
            assertEquals("$length in $size", t, PushCrypto.open(PushSeal.seal(t, keys, size), keys))
        }
    }

    @Test fun `one changed bit anywhere and it does not open`() {
        val body = PushSeal.body(text.toByteArray() + 2, keys, size = 96)
        assertNotNull(PushCrypto.open(PushSeal.write(body), keys))
        // The record size (16 to 19) is not part of what is signed: see the test about it.
        for (at in body.indices - (16..19)) for (bit in listOf(0, 7)) {
            val other = body.copyOf().also { it[at] = (it[at].toInt() xor (1 shl bit)).toByte() }
            assertNull("byte $at bit $bit", PushCrypto.open(PushSeal.write(other), keys))
        }
    }

    @Test fun `cut off anywhere, or with something behind it, it does not open`() {
        val body = PushSeal.body(text.toByteArray() + 2, keys, size = 96)
        for (length in body.indices) assertNull("$length bytes", PushCrypto.open(PushSeal.write(body.copyOf(length)), keys))
        assertNull(PushCrypto.open(PushSeal.write(body + 0), keys))
        assertNull(PushCrypto.open(PushSeal.write(body + body), keys))
    }

    @Test fun `the record size has to fit the one record there is`() {
        val plain = text.toByteArray() + 2
        val record = 96 + 16
        fun open(size: Int) = PushCrypto.open(PushSeal.write(PushSeal.body(plain, keys, 96, recordSize = size)), keys)
        for (size in listOf(0, 1, 17, 18, record - 1)) assertNull("$size", open(size))
        for (size in listOf(record, 4096, Int.MAX_VALUE, -1)) assertEquals("$size", text, open(size))
    }

    @Test fun `the server's key has to be a point of the curve, written out in full`() {
        val body = PushSeal.body(text.toByteArray() + 2, keys)
        fun with(key: ByteArray, length: Int = 65) = PushCrypto.open(PushSeal.write(body.copyOf(20) + length.toByte() + key + body.copyOfRange(86, body.size)), keys)
        val real = body.copyOfRange(21, 86)
        assertEquals(text, with(real))
        assertNull("all zeros", with(byteArrayOf(4) + ByteArray(64)))
        assertNull("x = y = 1", with(byteArrayOf(4) + ByteArray(31) + 1 + ByteArray(31) + 1))
        assertNull("numbers that are too large", with(byteArrayOf(4) + ByteArray(64) { -1 }))
        // The same point with p added to a coordinate would be on the curve when nobody looked at its size.
        val p = BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16)
        val b = BigInteger("5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b", 16)
        val root = b.modPow((p + BigInteger.ONE) / BigInteger.valueOf(4), p) // x = 0
        assertNull("x = p", with(byteArrayOf(4) + bytes(p) + bytes(root)))
        assertNull("a short key", with(byteArrayOf(2) + real.copyOfRange(1, 33), length = 33))
        for (first in listOf(0, 2, 3, 5, 6, 7)) assertNull("begins with $first", with(byteArrayOf(first.toByte()) + real.copyOfRange(1, 65)))
        for (length in listOf(0, 64, 66, 255)) assertNull("length $length", with(real, length))
    }

    private fun bytes(n: BigInteger) = n.toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else ByteArray(32 - it.size) + it }

    @Test fun `the text ends with the mark of the last record and only zeros after it`() {
        fun open(plain: ByteArray) = PushCrypto.open(PushSeal.write(PushSeal.body(plain, keys, 64)), keys)
        assertEquals("a", open("a".toByteArray() + 2))
        assertNull("there would be another record", open("a".toByteArray() + 1))
        assertNull("another mark", open("a".toByteArray() + 3))
        assertNull("no mark", open("a".toByteArray()))
        assertNull("only zeros", open(ByteArray(0)))
        assertNull("something in the zeros", open("a".toByteArray() + 2 + 0 + 9))
        assertEquals("only the last mark counts", "a\u0002\u0000", open("a".toByteArray() + 2 + 0 + 2))
    }

    @Test fun `a text that is no UTF-8 is nothing, not a question mark`() {
        for (bad in listOf(byteArrayOf(-1), byteArrayOf(-61), byteArrayOf(-64, -128), byteArrayOf(-19, -96, -128), byteArrayOf(-16, -97, -116)))
            assertNull(PushCrypto.open(PushSeal.write(PushSeal.body("a".toByteArray() + bad + 2, keys)), keys))
    }

    @Test fun `only base64url without padding, written in the one way there is`() {
        val sealed = PushSeal.seal(text, keys, size = 97) // a number of bytes that needs padding
        assertTrue(sealed.length % 4 != 0)
        assertEquals(text, PushCrypto.open(sealed, keys))
        val padded = sealed + "=".repeat(4 - sealed.length % 4)
        for (other in listOf(padded, "$sealed ", " $sealed", "$sealed\n", sealed.replaceFirst(sealed[9], '+'), sealed.replaceFirst(sealed[9], '/'), sealed.replaceFirst(sealed[9], 'é')))
            assertNull(PushCrypto.open(other, keys))
        for (other in listOf("", "=", "a", "null", "{}", text, "A".repeat(200), "A".repeat(5_000), "🌱")) assertNull(PushCrypto.open(other, keys))
        // Bits that are left over at the end have to be zero: otherwise one message has several ways of writing.
        assertArrayEquals(byteArrayOf(0), PushCrypto.decode("AA"))
        assertNull(PushCrypto.decode("AB"))
    }

    @Test fun `for other keys, another secret or broken keys it does not open`() {
        val sealed = PushSeal.seal(text, keys)
        val other = PushCrypto.newKeys()!!
        for (k in listOf(
            other, PushKeys(other.secret, keys.publicKey, keys.auth), PushKeys(keys.secret, other.publicKey, keys.auth), PushKeys(keys.secret, keys.publicKey, other.auth),
            PushKeys(ByteArray(0), ByteArray(0), ByteArray(0)), PushKeys(ByteArray(32), keys.publicKey, keys.auth), PushKeys(ByteArray(32) { -1 }, keys.publicKey, keys.auth),
        )) assertNull(PushCrypto.open(sealed, k))
        assertEquals(text, PushCrypto.open(sealed, keys))
    }

    @Test fun `the keys do not end up in a log by themselves`() {
        assertEquals("PushKeys(***)", keys.toString())
        // Nor does this code write one: no log, no printing, no stack trace.
        for (name in listOf("PushCrypto.kt", "PushKeyring.kt", "Push.kt")) {
            val code = File("src/main/kotlin/nl/detussenpartij/tick/core/notify/$name").readText()
            assertFalse(name, Regex("""\bLog\.|println|printStackTrace|android\.util\.Log""").containsMatchIn(code))
        }
    }
}
