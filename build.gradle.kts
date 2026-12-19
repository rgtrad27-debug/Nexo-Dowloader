plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.nexodownload.mobile"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nexodownload.mobile"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "2.0"
    }
}


dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
}
