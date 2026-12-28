package nl.detussenpartij.tick.core.testing

import nl.detussenpartij.tick.core.notify.PushKeys
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The server's half of a push, for tests: closes a text for a phone as `src/fcmseal.ts` does, or wrong in one way. */
object PushSeal {
    fun seal(text: String, keys: PushKeys, size: Int = 512): String = write(body(text.toByteArray() + 2, keys, size))

    /** [plain] is what goes into the record, with its delimiter; zeros come after it up to [size]. */
    fun body(plain: ByteArray, keys: PushKeys, size: Int = 512, recordSize: Int = 4096): ByteArray {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val own = pair.public as ECPublicKey
        val public = byteArrayOf(4) + number(own.w.affineX) + number(own.w.affineY)
        val x = BigInteger(1, keys.publicKey.copyOfRange(1, 33))
        val y = BigInteger(1, keys.publicKey.copyOfRange(33, 65))
        val shared = KeyAgreement.getInstance("ECDH").run {
            init(pair.private)
            doPhase(KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), own.params)), true)
            generateSecret()
        }
        val salt = ByteArray(16) { (it * 7 + plain.size).toByte() }
        val input = expand(mac(keys.auth, shared), "WebPush: info\u0000".toByteArray() + keys.publicKey + public, 32)
        val start = mac(salt, input)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE, SecretKeySpec(expand(start, "Content-Encoding: aes128gcm\u0000".toByteArray(), 16), "AES"),
            GCMParameterSpec(128, expand(start, "Content-Encoding: nonce\u0000".toByteArray(), 12)),
        )
        val record = cipher.doFinal(plain.copyOf(maxOf(size, plain.size)))
        return salt + ByteBuffer.allocate(4).putInt(recordSize).array() + 65 + public + record
    }

    fun write(body: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(body)

    fun read(text: String): ByteArray = Base64.getUrlDecoder().decode(text)

    private fun mac(key: ByteArray, data: ByteArray) = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }

    private fun expand(key: ByteArray, info: ByteArray, length: Int) = mac(key, info + 1).copyOf(length)

    private fun number(n: BigInteger): ByteArray = n.toString(16).padStart(64, '0').chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
