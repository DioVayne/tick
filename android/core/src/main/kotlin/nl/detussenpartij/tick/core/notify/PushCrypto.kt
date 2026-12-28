package nl.detussenpartij.tick.core.notify

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.AlgorithmParameters
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * What this phone opens pushes with: a P-256 key pair and the secret that goes with it (RFC 8291). The server gets
 * [publicKey] and [auth] and can only close a message with them; [secret] never leaves the phone.
 *
 * @property secret the private key, 32 bytes.
 * @property publicKey the public key, uncompressed: 0x04, x, y (65 bytes).
 * @property auth the shared secret, 16 random bytes.
 */
class PushKeys(val secret: ByteArray, val publicKey: ByteArray, val auth: ByteArray) {
    /** Never the keys: this may end up in a log. */
    override fun toString(): String = "PushKeys(***)"
}

/**
 * Opens the pushes of the server. They come through Firebase, which may not read them, so the server closes each one
 * for this phone alone: RFC 8291 with one record of `aes128gcm` (RFC 8188), what a browser gets as web push too
 * (`src/fcmseal.ts` closes them).
 *
 * Only `java.security` and `javax.crypto`. Nothing here throws on a bad message and nothing is written to a log.
 */
object PushCrypto {
    const val PUBLIC_KEY = 65
    const val PRIVATE_KEY = 32
    const val AUTH = 16

    private const val SALT = 16
    private const val HEADER = SALT + 4 + 1 + PUBLIC_KEY
    private const val TAG = 16
    private const val COORDINATE = 32

    /** More than Firebase delivers in one message (4096 bytes): not worth any work. */
    private const val MOST = 4096

    /** The byte after the text of the last record; what follows it is only zeros. */
    private const val LAST: Byte = 2

    // ---------- keys ----------

    /** A new pair with its secret; null when this phone cannot make one. */
    fun newKeys(): PushKeys? = try {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec(CURVE)) }.generateKeyPair()
        val point = (pair.public as ECPublicKey).w
        PushKeys(
            secret = fixed((pair.private as ECPrivateKey).s),
            publicKey = byteArrayOf(4) + fixed(point.affineX) + fixed(point.affineY),
            auth = ByteArray(AUTH).also(SecureRandom()::nextBytes),
        )
    } catch (_: GeneralSecurityException) {
        null
    }

    // ---------- opening ----------

    /**
     * The text of the push [sealed] (base64url without padding of the whole body), or null when it is not one that was
     * closed for [keys] in exactly this way, or was changed on the way.
     *
     * The body: salt 16 | record size 4 | length of the id 1 (65) | the server's public key 65 | the record: the text,
     * 0x02 and zeros, encrypted, with its tag of 16.
     */
    fun open(sealed: String, keys: PushKeys): String? = try {
        if (sealed.length > MOST) null else decode(sealed)?.let { open(it, keys) }
    } catch (_: Exception) {
        // The tag is wrong, or a provider of this phone does not take what came: not a message for us either way.
        null
    }

    private fun open(body: ByteArray, keys: PushKeys): String? {
        // At least the 0x02 and the tag.
        if (body.size < HEADER + 1 + TAG) return null
        val record = body.size - HEADER
        // One record: it fits in the size the server says. The smallest size there can be is 18 (RFC 8188).
        val size = ByteBuffer.wrap(body, SALT, 4).int.toLong() and 0xffffffffL
        if (size < 18 || record > size) return null
        if (body[SALT + 4].toInt() != PUBLIC_KEY) return null
        val salt = body.copyOfRange(0, SALT)
        val theirs = body.copyOfRange(SALT + 5, HEADER)
        val curve = curve()
        val point = point(theirs, curve) ?: return null

        val factory = KeyFactory.getInstance("EC")
        val shared = KeyAgreement.getInstance("ECDH").run {
            init(factory.generatePrivate(ECPrivateKeySpec(BigInteger(1, keys.secret), curve)))
            doPhase(factory.generatePublic(ECPublicKeySpec(point, curve)), true)
            generateSecret()
        }
        val input = derive(keys.auth, shared, "WebPush: info\u0000".toByteArray() + keys.publicKey + theirs, 32)
        val key = derive(salt, input, "Content-Encoding: aes128gcm\u0000".toByteArray(), 16)
        val nonce = derive(salt, input, "Content-Encoding: nonce\u0000".toByteArray(), 12)
        val plain = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, nonce))
            doFinal(body, HEADER, record)
        }

        val end = plain.indexOfLast { it != 0.toByte() }
        if (end < 0 || plain[end] != LAST) return null
        // Strict: bytes that are no UTF-8 are an error here, not a question mark.
        return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(plain, 0, end)).toString()
    }

    /** HKDF with SHA-256 (RFC 5869) for at most 32 bytes: one step of each half. */
    private fun derive(salt: ByteArray, input: ByteArray, info: ByteArray, length: Int): ByteArray =
        hmac(hmac(salt, input), info + 1).copyOf(length)

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }

    // ---------- the curve ----------

    private const val CURVE = "secp256r1"

    private fun curve(): ECParameterSpec =
        AlgorithmParameters.getInstance("EC").run { init(ECGenParameterSpec(CURVE)); getParameterSpec(ECParameterSpec::class.java) }

    /**
     * The point an uncompressed public key stands for, or null when it is not a point of the curve. Looked at here and
     * not left to the phone's provider: a point of another curve would give away something of the private key.
     */
    private fun point(raw: ByteArray, curve: ECParameterSpec): ECPoint? {
        if (raw.size != PUBLIC_KEY || raw[0].toInt() != 4) return null
        val x = BigInteger(1, raw.copyOfRange(1, 1 + COORDINATE))
        val y = BigInteger(1, raw.copyOfRange(1 + COORDINATE, PUBLIC_KEY))
        val p = (curve.curve.field as ECFieldFp).p
        if (x >= p || y >= p) return null
        val right = (x.pow(3) + curve.curve.a * x + curve.curve.b).mod(p)
        return if (y.pow(2).mod(p) == right) ECPoint(x, y) else null
    }

    /** A number as 32 bytes, whatever its own length is. */
    private fun fixed(n: BigInteger): ByteArray {
        val bytes = n.toByteArray()
        val from = maxOf(0, bytes.size - COORDINATE)
        return ByteArray(COORDINATE).also { bytes.copyInto(it, COORDINATE - (bytes.size - from), from) }
    }

    // ---------- base64url without padding ----------

    fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    /** Null when [text] is not exactly how these bytes are written: padding, other characters, loose bits at the end. */
    fun decode(text: String): ByteArray? = try {
        Base64.getUrlDecoder().decode(text).takeIf { encode(it) == text }
    } catch (_: IllegalArgumentException) {
        null
    }
}
