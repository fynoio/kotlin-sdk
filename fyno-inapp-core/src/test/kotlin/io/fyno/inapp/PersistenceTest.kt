package io.fyno.inapp

import io.fyno.inapp.model.*
import io.fyno.inapp.security.GcmBlob
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.*
import org.junit.Test
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

/**
 * Covers the cache's serialization and blob framing on the JVM.
 * Android Keystore key generation cannot run here - that part is verified by
 * construction, not execution.
 */
class PersistenceTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val serializer = ListSerializer(InAppMessage.serializer())

    @Test fun `message list round-trips through the cache serializer`() {
        val original = listOf(
            InAppMessage(
                id = "m1",
                isRead = true,
                status = listOf(MessageStatus.DELIVERED, MessageStatus.READ),
                notificationContent = NotificationContent(
                    title = "Payment received",
                    body = "₹1,200 credited",
                    actionUrl = "app://payments/1",
                    tag = "payments",
                    additionalData = buildJsonObject {
                        put("orderId", JsonPrimitive("ORD-9"))
                        put("amount", JsonPrimitive(1200))
                    },
                ),
                createdAt = 1_700_000_000L,
            ),
            InAppMessage(id = "m2"),
        )
        val decoded = json.decodeFromString(serializer, json.encodeToString(serializer, original))
        assertEquals(original, decoded)
        // additionalData is opaque app payload - it must survive a cache round-trip.
        assertEquals(
            JsonPrimitive("ORD-9"),
            decoded[0].notificationContent.additionalData!!["orderId"],
        )
    }

    @Test fun `unknown server fields do not break decoding`() {
        val raw = """[{"id":"m1","brandNewFieldFromServer":true}]"""
        val decoded = json.decodeFromString(serializer, raw)
        assertEquals("m1", decoded.single().id)
    }

    @Test fun `gcm blob framing round-trips`() {
        val iv = ByteArray(12) { it.toByte() }
        val body = "ciphertext-bytes".encodeToByteArray()
        val (outIv, outBody) = GcmBlob.unpack(GcmBlob.pack(iv, body))
        assertArrayEquals(iv, outIv)
        assertArrayEquals(body, outBody)
    }

    @Test fun `malformed blobs are rejected rather than half-read`() {
        assertThrows(IllegalArgumentException::class.java) { GcmBlob.unpack(ByteArray(0)) }
        assertThrows(IllegalArgumentException::class.java) { GcmBlob.unpack(byteArrayOf(12, 1, 2)) }
        assertThrows(IllegalArgumentException::class.java) { GcmBlob.unpack(byteArrayOf(0, 1, 2)) }
    }

    @Test fun `full encrypt-decrypt cycle using the same framing recovers plaintext`() {
        // Plain in-memory AES key stands in for the Keystore key.
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val plain = json.encodeToString(serializer, listOf(InAppMessage(id = "secret-1")))

        val enc = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        val blob = GcmBlob.pack(enc.iv, enc.doFinal(plain.encodeToByteArray()))

        // Ciphertext must not leak plaintext.
        assertFalse(blob.decodeToString().contains("secret-1"))

        val (iv, body) = GcmBlob.unpack(blob)
        val dec = Cipher.getInstance("AES/GCM/NoPadding")
            .apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv)) }
        assertEquals(plain, dec.doFinal(body).decodeToString())
    }

    @Test fun `tampered ciphertext fails authentication instead of decrypting`() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val enc = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        val blob = GcmBlob.pack(enc.iv, enc.doFinal("hello".encodeToByteArray()))
        blob[blob.size - 1] = (blob[blob.size - 1] + 1).toByte()

        val (iv, body) = GcmBlob.unpack(blob)
        val dec = Cipher.getInstance("AES/GCM/NoPadding")
            .apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv)) }
        assertThrows(javax.crypto.AEADBadTagException::class.java) { dec.doFinal(body) }
    }

    @Test fun `per-user key aliases are distinct and do not expose the raw userId`() {
        val a = io.fyno.inapp.security.KeystoreCipher.aliasFor("ws1", "alice")
        val b = io.fyno.inapp.security.KeystoreCipher.aliasFor("ws1", "bob")
        val c = io.fyno.inapp.security.KeystoreCipher.aliasFor("ws2", "alice")
        assertNotEquals(a, b)
        assertNotEquals("workspace must be part of the key identity", a, c)
        assertFalse(a.contains("alice"))
        assertEquals(a, io.fyno.inapp.security.KeystoreCipher.aliasFor("ws1", "alice"))
    }
}
