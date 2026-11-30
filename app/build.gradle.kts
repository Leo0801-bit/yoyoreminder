// :app — Application, navigation graph, theme and startup flow (PRD 1.4).
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.baselineprofile)
}

// Release signing comes from keystore.properties in the project root (never committed; see
// keystore.properties.example). Without it the release build is still produced, unsigned, and Android Studio's
// Build > Generate Signed App Bundle / APK can sign it.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.isFile) f.inputStream().use(::load)
}
val hasReleaseKey = listOf("storeFile", "storePassword", "keyAlias", "keyPassword").all { !keystoreProps.getProperty(it).isNullOrBlank() }

android {
    namespace = "com.yoyo.reminder.app"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.yoyo.reminder"
        // java.time is native from API 26, so no desugaring (PRD 1.1).
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Every instrumented test starts from a fresh install state (first-run privacy page included). Only the e2e
        // app's own data is cleared; see testBuildType below.
        testInstrumentationRunnerArguments["clearPackageData"] = "true"
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    // Instrumented tests (src/androidTest) run against the "e2e" build: a debug build under its own application id
    // (com.yoyo.reminder.e2e), so running them on a phone never touches the data of an installed debug or release app.
    testBuildType = "e2e"

    buildTypes {
        release {
            // R8: shrink, optimise and obfuscate the code, drop unused resources. The mapping file needed to read
            // obfuscated stack traces is written to app/build/outputs/mapping/release/mapping.txt — keep it with each
            // release you publish (app stores accept it as the "deobfuscation file").
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasReleaseKey) signingConfig = signingConfigs.getByName("release")
        }
        create("e2e") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".e2e"
            matchingFallbacks += listOf("debug")
        }
        // Performance testing only: the debug build with debugging off, so ART compiles the code and applies the
        // Compose baseline profiles as for users. Same id and debug signature, so it installs over debug keeping data.
        create("profile") {
            initWith(getByName("debug"))
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/9/previous-compilation-data.bin", "META-INF/LICENSE*.md")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.all { it.useJUnitPlatform() }
        execution = "ANDROIDX_TEST_ORCHESTRATOR"
    }
}

// The Baseline Profile module installs these two benchmark variants on the device. They get their own application id
// so generating a profile or measuring startup on a phone never replaces or clears an installed copy of the app.
androidComponents {
    onVariants(selector().withBuildType("nonMinifiedRelease")) { it.applicationId.set("com.yoyo.reminder.bench") }
    onVariants(selector().withBuildType("benchmarkRelease")) { it.applicationId.set("com.yoyo.reminder.bench") }
}

baselineProfile {
    // Profiles are generated on demand (Generate Baseline Profile run configuration or
    // ./gradlew :app:generateReleaseBaselineProfile), saved under src/release/generated/ and committed.
    automaticGenerationDuringBuild = false
}

dependencies {
    implementation(project(":core-ui"))
    implementation(project(":core-data"))
    implementation(project(":core-notification"))
    implementation(project(":feature-today"))
    implementation(project(":feature-calendar"))
    implementation(project(":feature-event"))
    implementation(project(":feature-holiday"))
    implementation(project(":feature-timetable"))
    implementation(project(":feature-settings"))
    implementation(project(":widget"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.hilt.android)
    implementation(libs.hilt.navigation.compose)
    ksp(libs.hilt.compiler)
    debugImplementation(libs.compose.ui.tooling)
    // Applies the bundled Baseline Profile on installs that do not come from Google Play (domestic stores, APK files).
    implementation(libs.profileinstaller)
    baselineProfile(project(":baselineprofile"))

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.uiautomator)
    androidTestUtil(libs.androidx.test.orchestrator)
    androidTestUtil(libs.androidx.test.services)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit5.api)
    testRuntimeOnly(libs.junit5.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}
