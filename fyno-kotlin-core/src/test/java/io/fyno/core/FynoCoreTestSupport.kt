package io.fyno.core

import android.content.Context
import android.os.Bundle
import org.robolectric.Shadows.shadowOf

internal object FynoCoreTestSupport {
    /** Android's HttpURLConnection sends PATCH; the desktop JVM's refuses it, so allow it for e2e tests. */
    fun allowPatch() {
        val field = java.net.HttpURLConnection::class.java.getDeclaredField("methods")
        val unsafeClass = Class.forName("sun.misc.Unsafe") // not on the Android compile classpath: reflection only
        val unsafe = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        @Suppress("UNCHECKED_CAST")
        val current = field.apply { isAccessible = true }.get(null) as Array<String>
        if ("PATCH" in current) return
        val base = unsafeClass.getMethod("staticFieldBase", java.lang.reflect.Field::class.java).invoke(unsafe, field)
        val offset = unsafeClass.getMethod("staticFieldOffset", java.lang.reflect.Field::class.java).invoke(unsafe, field)
        unsafeClass.getMethod("putObject", Any::class.java, Long::class.javaPrimitiveType, Any::class.java)
            .invoke(unsafe, base, offset, current + "PATCH")
    }

    fun attach(context: Context) = FynoCore.attach(context)

    /** Sets the manifest meta-data the SDK reads its base URL from. */
    fun setBaseUrlMeta(context: Context, url: String?) {
        val info = shadowOf(context.packageManager).getInternalMutablePackageInfo(context.packageName).applicationInfo!!
        info.metaData = Bundle().apply { url?.let { putString(FynoCore.BASE_URL_META_KEY, it) } }
    }
}
