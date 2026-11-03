package io.fyno.inapp.core

enum class LifecycleMode { Automatic, Manual }

/**
 * SDK configuration.
 *
 * SECURITY: [signature] is an HMAC credential minted by the customer's backend.
 * It is held in memory only and is NEVER written to disk. The host app must
 * re-supply it on every [FynoInApp.create]. There is deliberately no field for
 * an integration token - that must never ship inside an Android binary.
 */
data class FynoInAppConfig(
    val workspaceId: String,
    val integrationId: String,
    val userId: String,
    val signature: String,
    val endpoint: String,
    val lifecycleMode: LifecycleMode = LifecycleMode.Automatic,
    /** Cache notification content on disk (encrypted) so the inbox is not blank on cold start. */
    val persistenceEnabled: Boolean = true,
    val pageSize: Int = 20,
    /**
     * Origin reported to the server. Defaults to the app's package name, derived
     * by the SDK from the Context - leave it null in normal use.
     *
     * Override ONLY when the build applies an `applicationIdSuffix` (e.g. a
     * `.debug` build type). `context.packageName` returns the applicationId
     * INCLUDING that suffix, which will not match the origin registered for the
     * integration and the handshake will be rejected. Set this to the registered
     * package name in that case.
     */
    val origin: String? = null,
    /** Verbose DEBUG logging. Warnings and errors are always logged regardless. */
    val debugLogging: Boolean = false,
    /**
     * Retain transport/protocol diagnostics in [FynoInApp.diagnostics] for display
     * in an in-app debug panel. Off by default so production apps do not keep a
     * buffer they never read.
     */
    val diagnosticsEnabled: Boolean = false,
) {
    init {
        require(workspaceId.isNotBlank()) { "workspaceId must not be blank" }
        require(integrationId.isNotBlank()) { "integrationId must not be blank" }
        require(userId.isNotBlank()) { "userId must not be blank" }
        require(signature.isNotBlank()) { "signature must not be blank" }
        require(endpoint.startsWith("https://") || endpoint.startsWith("wss://")) {
            "endpoint must use TLS (https:// or wss://). Cleartext transport is refused."
        }
        require(origin == null || origin.isNotBlank()) {
            "origin, when supplied, must not be blank - a blank origin is rejected by the server"
        }
    }

    /** Redacted - prevents the signature leaking via accidental logging of the config. */
    override fun toString(): String =
        "FynoInAppConfig(workspaceId=$workspaceId, integrationId=$integrationId, " +
            "userId=$userId, signature=***REDACTED***, endpoint=$endpoint, " +
            "lifecycleMode=$lifecycleMode, persistenceEnabled=$persistenceEnabled)"
}
