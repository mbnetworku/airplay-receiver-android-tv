plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.mb.airplay"
    compileSdk = 34
    ndkVersion = "26.1.10909125"
    defaultConfig {
        applicationId = "com.mb.airplayreceiver"
        minSdk = 21
        // All the permissions this app uses are the automatic kind, so no permission pop-ups on a TV.
        targetSdk = 33
        versionCode = 15
        versionName = "0.4.7"
        // The box is 32-bit ARM; arm64 is added so it also runs on newer boxes.
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
        externalNativeBuild { cmake { cppFlags += "-std=c++14"; arguments += "-DANDROID_STL=c++_shared" } }
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    buildFeatures { prefab = true }
    buildTypes { release { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("debug") } }
    lint { checkReleaseBuilds = false; abortOnError = false }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    // Google's prebuilt OpenSSL 1.1.1 for the NDK (needed for AirPlay pairing and decryption).
    implementation("com.android.ndk.thirdparty:openssl:1.1.1q-beta-1")
    // The player for videos cast from an iPhone (plays plain files and HLS streams)
    implementation("androidx.media3:media3-exoplayer:1.2.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.2.1")
}
