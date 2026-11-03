package io.fyno.inapp.security

/**
 * Wire framing for encrypted blobs: [1-byte iv length][iv][ciphertext+tag].
 *
 * Split out from [KeystoreCipher] so the framing can be unit-tested on the JVM -
 * Android Keystore itself cannot run under Robolectric.
 */
internal object GcmBlob {

    fun pack(iv: ByteArray, body: ByteArray): ByteArray {
        require(iv.size in 1..16) { "iv length ${iv.size} out of range" }
        return ByteArray(1 + iv.size + body.size).also {
            it[0] = iv.size.toByte()
            iv.copyInto(it, 1)
            body.copyInto(it, 1 + iv.size)
        }
    }

    /** @return iv to ciphertext. Throws on truncated or malformed input. */
    fun unpack(blob: ByteArray): Pair<ByteArray, ByteArray> {
        require(blob.isNotEmpty()) { "empty blob" }
        val ivLen = blob[0].toInt()
        require(ivLen in 1..16 && blob.size > 1 + ivLen) { "malformed blob" }
        return blob.copyOfRange(1, 1 + ivLen) to blob.copyOfRange(1 + ivLen, blob.size)
    }
}
