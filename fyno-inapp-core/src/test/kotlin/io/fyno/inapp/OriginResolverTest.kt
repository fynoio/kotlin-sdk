package io.fyno.inapp

import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import io.fyno.inapp.internal.OriginResolver
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * `context.packageName` returns the applicationId INCLUDING any
 * applicationIdSuffix, so it cannot be trusted as the origin on its own. AGP
 * rewrites the merged manifest's `package` attribute to that same applicationId,
 * so the namespace is only recoverable from explicit meta-data.
 */
@RunWith(RobolectricTestRunner::class)
class OriginResolverTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun declareManifestOrigin(value: String?) {
        val pm = shadowOf(context.packageManager)
        val appInfo = context.packageManager.getApplicationInfo(
            context.packageName, PackageManager.GET_META_DATA,
        )
        appInfo.metaData = Bundle().apply {
            value?.let { putString(OriginResolver.META_DATA_KEY, it) }
        }
        pm.getInternalMutablePackageInfo(context.packageName).applicationInfo = appInfo
    }

    @Test fun `falls back to package name when nothing is declared`() {
        val r = OriginResolver.resolve(context, configOrigin = null)
        assertEquals(context.packageName, r.origin)
        assertEquals(OriginResolver.Source.PACKAGE_NAME, r.source)
    }

    @Test fun `manifest meta-data is used when present`() {
        declareManifestOrigin("io.fyno.inapp.sample")
        val r = OriginResolver.resolve(context, configOrigin = null)
        assertEquals("io.fyno.inapp.sample", r.origin)
        assertEquals(OriginResolver.Source.MANIFEST, r.source)
    }

    @Test fun `manifest value is trimmed`() {
        declareManifestOrigin("  io.fyno.inapp.sample  ")
        assertEquals("io.fyno.inapp.sample", OriginResolver.resolve(context, null).origin)
    }

    @Test fun `blank manifest value falls through instead of sending an empty origin`() {
        declareManifestOrigin("   ")
        val r = OriginResolver.resolve(context, configOrigin = null)
        assertEquals(context.packageName, r.origin)
        assertEquals(OriginResolver.Source.PACKAGE_NAME, r.source)
    }

    @Test fun `config override wins over the manifest`() {
        declareManifestOrigin("io.fyno.inapp.sample")
        val r = OriginResolver.resolve(context, configOrigin = "com.override.app")
        assertEquals("com.override.app", r.origin)
        assertEquals(OriginResolver.Source.CONFIG, r.source)
    }

    @Test fun `a blank config override is ignored rather than sent`() {
        val r = OriginResolver.resolve(context, configOrigin = "   ")
        assertEquals(context.packageName, r.origin)
        assertEquals(OriginResolver.Source.PACKAGE_NAME, r.source)
    }

    @Test fun `resolution never yields a blank origin`() {
        listOf(null, "", "   ").forEach {
            assertTrue(OriginResolver.resolve(context, it).origin.isNotBlank())
        }
    }
}
