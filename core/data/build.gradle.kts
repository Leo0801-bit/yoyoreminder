import java.util.Properties

// :core-data — Room, DataStore, repositories and the domain facade (PRD 1.4, R27).
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.room)
}

android {
    namespace = "com.yoyo.reminder.core.data"
    sourceSets["test"].assets.srcDir("$projectDir/schemas")
    buildFeatures { buildConfig = true }
    defaultConfig {
        // Built-in AI service for timetable recognition. The key comes from local.properties (deepseek.apiKey,
        // git-ignored) or the DEEPSEEK_API_KEY environment variable, never from the repository. Without one the
        // built-in service reports itself as not configured and users can set their own in AI 识别设置.
        val local = Properties()
        rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { local.load(it) }
        val aiKey = local.getProperty("deepseek.apiKey") ?: System.getenv("DEEPSEEK_API_KEY").orEmpty()
        buildConfigField("String", "AI_API_KEY", "\"${aiKey.trim()}\"")
        buildConfigField("String", "AI_BASE_URL", "\"https://api.deepseek.com\"")
        buildConfigField("String", "AI_MODEL", "\"deepseek-flash\"")
        // Account backend (PocketBase). Debug talks to the PocketBase on the development computer: with the phone on USB,
        // `adb reverse tcp:8090 tcp:8090` makes the phone's 127.0.0.1:8090 reach it. Override with pocketbase.baseUrl in
        // local.properties (e.g. a LAN address); for release set the production https domain below. Must end with "/".
        val pbLocal = local.getProperty("pocketbase.baseUrl")?.trim()?.let { if (it.endsWith("/")) it else "$it/" }
        buildConfigField("String", "BASE_URL", "\"${pbLocal ?: "http://127.0.0.1:8090/"}\"")
    }
    buildTypes {
        release {
            // TODO before publishing: the production PocketBase domain, e.g. "https://api.example.com/".
            buildConfigField("String", "BASE_URL", "\"http://127.0.0.1:8090/\"")
        }
    }
}

room {
    // Exported schemas are checked in; migrations are hand-written and tested (R27.1).
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    api(project(":core-domain"))
    api(libs.kotlinx.coroutines.android)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging) // attached in debug builds only, at BASIC level (no bodies: passwords, tokens)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    testImplementation(libs.room.testing)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit5.api)
    testImplementation(libs.junit5.params)
    testRuntimeOnly(libs.junit5.engine)
    testRuntimeOnly(libs.junit5.vintage)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.junit4)
    testImplementation(libs.turbine)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockk)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.okhttp.mockwebserver)
}
