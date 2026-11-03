plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}
android {
    namespace = "io.fyno.inapp.sample"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.fyno.inapp.sample"
        minSdk = 23
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }
    // NOTE: no applicationIdSuffix on these flavors. context.packageName returns
    // the applicationId, so a suffix would make the SDK send an origin of
    // io.fyno.inapp.sample.headless while the registered origin is
    // io.fyno.inapp.sample. Only one flavor can be installed at a time.
    flavorDimensions += "mode"
    productFlavors {
        // Flag 1: SDK ships its own Compose notification centre.
        create("withUi") {
            dimension = "mode"
            // Android Studio otherwise selects the alphabetically-first flavor,
            // which is `headless`. This makes withUiDebug the default variant.
            isDefault = true
            buildConfigField("boolean", "USE_SDK_UI", "true")
        }
        // Flag 2: headless - app consumes state and renders its own UI.
        create("headless") {
            dimension = "mode"
            applicationIdSuffix = ".headless"
            buildConfigField("boolean", "USE_SDK_UI", "false")
        }
    }
    buildTypes {
        release {
            // material-icons-extended is large; R8 strips the unused icons.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
}
dependencies {
    implementation(project(":fyno-inapp-core"))
    "withUiImplementation"(project(":fyno-inapp-compose"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.lifecycle.runtime.compose)
}
