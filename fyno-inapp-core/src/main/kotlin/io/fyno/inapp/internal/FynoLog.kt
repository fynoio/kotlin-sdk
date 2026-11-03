package io.fyno.inapp.internal

import android.util.Log
import io.fyno.inapp.model.DiagnosticEntry
import io.fyno.inapp.model.DiagnosticLevel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * SECURITY: notification bodies/titles must never reach logcat - other apps with
 * log access, crash reporters and bug-report dumps would capture user content.
 * Only identifiers and protocol diagnostics are logged, and every string is passed
 * through [Redactor] so the HMAC signature cannot leak via an echoed error body.
 *
 * Warnings and errors are ALWAYS written to logcat: an SDK that goes silent on
 * failure in production is the reason socket errors are hard to diagnose. Only
 * verbose debug output is gated behind [verbose].
 */
internal object FynoLog {
    private const val TAG = "FynoInApp"
    private const val MAX_ENTRIES = 64

    /** Verbose (DEBUG) logging. Warnings/errors are emitted regardless. */
    @Volatile var verbose: Boolean = false

    /** Retain entries in [diagnostics] for display inside the host app. */
    @Volatile var diagnosticsEnabled: Boolean = false

    private val _diagnostics = MutableStateFlow<List<DiagnosticEntry>>(emptyList())
    val diagnostics: StateFlow<List<DiagnosticEntry>> = _diagnostics.asStateFlow()

    fun d(msg: String, event: String? = null, detail: String? = null) {
        val m = Redactor.redact(msg).orEmpty()
        val de = Redactor.redact(detail)
        if (verbose) Log.d(TAG, line(m, event, de))
        record(DiagnosticLevel.DEBUG, m, event, de)
    }

    fun i(msg: String, event: String? = null, detail: String? = null) {
        val m = Redactor.redact(msg).orEmpty()
        val de = Redactor.redact(detail)
        if (verbose) Log.i(TAG, line(m, event, de))
        record(DiagnosticLevel.INFO, m, event, de)
    }

    fun w(msg: String, event: String? = null, detail: String? = null) {
        val m = Redactor.redact(msg).orEmpty()
        val de = Redactor.redact(detail)
        Log.w(TAG, line(m, event, de))
        record(DiagnosticLevel.WARN, m, event, de)
    }

    fun e(msg: String, t: Throwable? = null, event: String? = null, detail: String? = null) {
        val m = Redactor.redact(msg).orEmpty()
        val de = Redactor.redact(detail ?: t?.let { "${it.javaClass.simpleName}: ${it.message}" })
        Log.e(TAG, line(m, event, de), t)
        record(DiagnosticLevel.ERROR, m, event, de)
    }

    fun clear() { _diagnostics.value = emptyList() }

    private fun line(msg: String, event: String?, detail: String?) =
        (event?.let { "[$it] " } ?: "") + msg + (detail?.let { " - $it" } ?: "")

    private fun record(level: DiagnosticLevel, msg: String, event: String?, detail: String?) {
        if (!diagnosticsEnabled) return
        val entry = DiagnosticEntry(System.currentTimeMillis(), level, msg, event, detail)
        // Bounded ring buffer, newest first so a UI panel needs no reversal.
        // update() not value= : transport callbacks and the SDK scope log from
        // different threads, and a read-modify-write would silently drop entries.
        _diagnostics.update { (listOf(entry) + it).take(MAX_ENTRIES) }
    }
}
