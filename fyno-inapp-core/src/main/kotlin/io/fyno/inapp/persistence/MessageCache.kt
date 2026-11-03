package io.fyno.inapp.persistence

import io.fyno.inapp.model.InAppMessage

internal interface MessageCache {
    suspend fun load(): List<InAppMessage>
    suspend fun save(messages: List<InAppMessage>)
    /** Logout path: destroy ciphertext AND key. Must be irreversible. */
    suspend fun purge()
}

internal object NoopMessageCache : MessageCache {
    override suspend fun load(): List<InAppMessage> = emptyList()
    override suspend fun save(messages: List<InAppMessage>) = Unit
    override suspend fun purge() = Unit
}
