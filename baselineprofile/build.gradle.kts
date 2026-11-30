// :baselineprofile — generates the app's Baseline Profile and measures cold-start time. Test-only, never shipped.
//   Generate: Android Studio run configuration "Generate Baseline Profile", or ./gradlew :app:generateReleaseBaselineProfile
//   Measure:  ./gradlew :baselineprofile:connectedBenchmarkReleaseAndroidTest
// Both need a connected device or emulator with API 28+ (a physical phone needs API 33+, or root, to generate).
plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.baselineprofile)
}

android {
    namespace = "com.yoyo.reminder.baselineprofile"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        minSdk = 28
        targetSdk = 35
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The benchmark variants of :app are installed as com.yoyo.reminder.bench (see app/build.gradle.kts).
        testInstrumentationRunnerArguments["targetAppId"] = "com.yoyo.reminder.bench"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    targetProjectPath = ":app"
}

baselineProfile {
    useConnectedDevices = true
}

dependencies {
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.androidx.test.runner)
    implementation(libs.uiautomator)
    implementation(libs.benchmark.macro.junit4)
}
