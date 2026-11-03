package io.fyno.inapp.persistence

import android.content.Context
import io.fyno.inapp.internal.FynoLog
import io.fyno.inapp.model.InAppMessage
import io.fyno.inapp.security.KeystoreCipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Per-user encrypted inbox cache.
 *
 * Only notification CONTENT is cached. Credentials (signature), preferences and
 * connection state are never written to disk.
 */
internal class EncryptedMessageCache(
    context: Context,
    private val workspaceId: String,
    private val userId: String,
    private val maxMessages: Int = 100,
) : MessageCache {

    private val appContext = context.applicationContext
    private val alias = KeystoreCipher.aliasFor(workspaceId, userId)
    private val cipher = KeystoreCipher(alias)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    // Filed under a per-user hashed name so two accounts on one device cannot
    // read each other's inbox, and so the raw userId is not exposed on the fs.
    private val dir = File(appContext.noBackupFilesDir, "fyno-inapp")
    private val file = File(dir, "$alias.bin")

    override suspend fun load(): List<InAppMessage> = withContext(Dispatchers.IO) {
        runCatching {
            if (!file.exists()) return@runCatching emptyList()
            json.decodeFromString(MESSAGES,
                cipher.decrypt(file.readBytes()).decodeToString()
            )
        }.getOrElse {
            // Tamper, key rotation or corruption -> drop it. Never surface partial data.
            FynoLog.w("cache unreadable, discarding (${it.javaClass.simpleName})")
            runCatching { file.delete() }
            emptyList()
        }
    }

    override suspend fun save(messages: List<InAppMessage>) = withContext(Dispatchers.IO) {
        runCatching {
            dir.mkdirs()
            val payload = json.encodeToString(MESSAGES, messages.take(maxMessages))
            val tmp = File(dir, "${file.name}.tmp")
            tmp.writeBytes(cipher.encrypt(payload.encodeToByteArray()))
            if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true); tmp.delete() }
            hardenPermissions()
        }.onFailure { FynoLog.w("cache save failed (${it.javaClass.simpleName})") }
        Unit
    }

    override suspend fun purge() = withContext(Dispatchers.IO) {
        // Order matters: destroy the key first. If file deletion is interrupted,
        // the residual bytes are already cryptographically dead.
        cipher.destroyKey()
        runCatching {
            if (file.exists()) {
                // Best-effort overwrite before unlink.
                runCatching { file.writeBytes(ByteArray(file.length().toInt().coerceAtMost(1 shl 20))) }
                file.delete()
            }
            File(dir, "${file.name}.tmp").delete()
        }
        FynoLog.d("cache purged")
        Unit
    }

    private fun hardenPermissions() {
        runCatching {
            file.setReadable(false, false); file.setReadable(true, true)
            file.setWritable(false, false); file.setWritable(true, true)
            file.setExecutable(false, false)
        }
    }

    private companion object {
        private val MESSAGES = ListSerializer(InAppMessage.serializer())
    }
}
