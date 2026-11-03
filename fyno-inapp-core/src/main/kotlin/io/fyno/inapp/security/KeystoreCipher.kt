package io.fyno.inapp.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM using a non-exportable Android Keystore key.
 *
 * The key material never leaves the TEE/StrongBox, so the ciphertext on disk is
 * unreadable off-device even from a root/ADB image. One key alias per user, which
 * makes logout a key-destroy rather than a best-effort file wipe.
 *
 * androidx.security:security-crypto (EncryptedSharedPreferences) is deliberately
 * NOT used: it is deprecated and gives no per-user key separation.
 */
internal class KeystoreCipher(private val alias: String) {

    private val keyStore: KeyStore =
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun secretKey(): SecretKey {
        (keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                // No setUserAuthenticationRequired: the inbox must render without
                // a biometric prompt. Confidentiality here is at-rest, not at-use.
                .build()
        )
        return gen.generateKey()
    }

    /** Output layout: [1-byte iv length][iv][ciphertext+tag]. */
    fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        return GcmBlob.pack(cipher.iv, cipher.doFinal(plain))
    }

    fun decrypt(blob: ByteArray): ByteArray {
        val (iv, body) = GcmBlob.unpack(blob)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, iv))
        return cipher.doFinal(body)
    }

    /** Irreversibly destroys the key; any surviving ciphertext becomes undecryptable. */
    fun destroyKey() {
        runCatching { if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias) }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128
        fun aliasFor(workspaceId: String, userId: String): String =
            "fyno_inapp_" + sha256Hex("$workspaceId|$userId")

        private fun sha256Hex(s: String): String =
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
