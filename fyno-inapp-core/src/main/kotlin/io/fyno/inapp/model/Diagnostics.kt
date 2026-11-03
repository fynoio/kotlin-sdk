package io.fyno.inapp.model

/** Severity of a diagnostic entry. */
enum class DiagnosticLevel { DEBUG, INFO, WARN, ERROR }

/**
 * One diagnostic line, suitable for display in an in-app debug panel.
 *
 * SECURITY: [message] and [detail] carry protocol/transport diagnostics only.
 * Notification titles and bodies must never be placed here - see FynoLog.
 * All strings are passed through [io.fyno.inapp.internal.Redactor] first.
 */
data class DiagnosticEntry(
    val timestamp: Long,
    val level: DiagnosticLevel,
    val message: String,
    /** Socket event this relates to, when applicable. */
    val event: String? = null,
    val detail: String? = null,
) {
    /** `14:03:22.104 E [message:read] emit dropped: not connected` */
    fun format(): String {
        val t = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US)
            .format(java.util.Date(timestamp))
        val lvl = level.name.first()
        val ev = event?.let { " [$it]" } ?: ""
        val det = detail?.let { " - $it" } ?: ""
        return "$t $lvl$ev $message$det"
    }
}
