package io.fyno.inapp.internal

import android.content.Context
import android.content.pm.PackageManager

/**
 * Works out the origin reported to the server.
 *
 * The server validates `handshake.headers.origin`. Native Android sends no browser
 * Origin, so the SDK supplies the app's package name - but `context.packageName`
 * returns the **applicationId**, which includes any `applicationIdSuffix`
 * (`.debug`, a flavor suffix). That value will not match the origin registered for
 * the integration.
 *
 * AGP rewrites the merged manifest's `package` attribute to the applicationId, so
 * the original namespace cannot be recovered from it. The declarative fix is an
 * application-level `<meta-data>` entry:
 *
 * ```xml
 * <application>
 *     <meta-data android:name="io.fyno.inapp.ORIGIN" android:value="com.customer.app" />
 * </application>
 * ```
 */
internal object OriginResolver {

    const val META_DATA_KEY = "io.fyno.inapp.ORIGIN"

    enum class Source { CONFIG, MANIFEST, PACKAGE_NAME }

    data class Resolved(val origin: String, val source: Source)

    fun resolve(context: Context, configOrigin: String?): Resolved {
        // 1. Explicit code override wins - for apps that compute it at runtime.
        configOrigin?.takeIf { it.isNotBlank() }?.let {
            return Resolved(it, Source.CONFIG)
        }

        // 2. Manifest meta-data: declarative, no Kotlin needed in the host app.
        readManifestOrigin(context)?.let { return Resolved(it, Source.MANIFEST) }

        // 3. Fall back to the applicationId. Correct whenever no suffix is applied.
        return Resolved(context.packageName, Source.PACKAGE_NAME)
    }

    private fun readManifestOrigin(context: Context): String? = runCatching {
        // Application-level meta-data lands on ApplicationInfo, not PackageInfo.
        val appInfo = context.packageManager.getApplicationInfo(
            context.packageName,
            PackageManager.GET_META_DATA,
        )
        // metaData is null when the app declares none at all.
        // getString returns null if the value was written as a resource reference
        // rather than a literal - fall through rather than send a wrong origin.
        appInfo.metaData?.getString(META_DATA_KEY)?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrElse {
        FynoLog.w("could not read $META_DATA_KEY from manifest", detail = it.javaClass.simpleName)
        null
    }
}
