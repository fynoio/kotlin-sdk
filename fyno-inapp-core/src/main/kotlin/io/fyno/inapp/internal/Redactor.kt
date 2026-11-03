package io.fyno.inapp.internal

/**
 * Strips the HMAC signature out of anything about to be logged or surfaced.
 *
 * The signature is sent in both the Socket.IO auth map and the `x-fyno-signature`
 * header, and a server error body can echo a rejected header back verbatim - so
 * every diagnostic string is filtered here before it reaches logcat or the UI.
 */
internal object Redactor {
    @Volatile private var secrets: List<String> = emptyList()

    /**
     * Additive: registering a second instance's signature must not stop redacting
     * the first. (FynoLog and Redactor are process-wide; one SDK instance per
     * process is the supported configuration.)
     */
    @Synchronized
    fun register(vararg values: String?) {
        // Very short values would redact harmless substrings; ignore them.
        secrets = (secrets + values.filterNotNull().filter { it.length >= 8 }).distinct()
    }

    fun clear() { secrets = emptyList() }

    fun redact(s: String?): String? {
        if (s.isNullOrEmpty()) return s
        var out = s
        secrets.forEach { out = out?.replace(it, "***REDACTED***") }
        return out
    }
}
