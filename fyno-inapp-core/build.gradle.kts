plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}
android {
    namespace = "io.fyno.inapp.core"
    compileSdk = 36
    defaultConfig {
        minSdk = 23
        consumerProguardFiles("consumer-rules.pro")
    }
    buildTypes {
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // Warnings/errors always call android.util.Log, which is a throwing stub
            // on the JVM. org.json is unaffected: the real implementation is a test
            // dependency and takes precedence over the stub.
            isReturnDefaultValues = true
        }
    }
}
dependencies {
    api(libs.kotlin.coroutines.core)
    implementation(libs.kotlin.coroutines.android)
    implementation(libs.kotlin.serialization.json)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.socketio.client) { exclude(group = "org.json", module = "json") }
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.coroutines.test)
    // Real org.json: the Android stub throws "not mocked" in JVM tests, and
    // returnDefaultValues would silently turn put() into a no-op.
    testImplementation(libs.json)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
