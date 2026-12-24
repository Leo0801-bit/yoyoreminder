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
        // Built-in AI service for timetable recognition goes through our own PocketBase (pb_hooks/ai_proxy.pb.js)：
        // the DeepSeek key lives only on the server (environment variable DEEPSEEK_API_KEY), never in the APK.
        // Users can still configure their own OpenAI-compatible service in AI 识别设置.
        val local = Properties()
        rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { local.load(it) }
        buildConfigField("String", "AI_BASE_URL", "\"http://127.0.0.1:8090/api/yoyo/ai\"")
        buildConfigField("String", "AI_MODEL", "\"deepseek-flash\"")
        // Account backend (PocketBase). Debug talks to the PocketBase on the development computer: with the phone on USB,
        // `adb reverse tcp:8090 tcp:8090` makes the phone's 127.0.0.1:8090 reach it. Override with pocketbase.baseUrl in
        // local.properties (e.g. a LAN address); for release set the production https domain below. Must end with "/".
        val pbLocal = local.getProperty("pocketbase.baseUrl")?.trim()?.let { if (it.endsWith("/")) it else "$it/" }
        buildConfigField("String", "BASE_URL", "\"${pbLocal ?: "http://127.0.0.1:8090/"}\"")
    }
    buildTypes {
        release {
            buildConfigField("String", "BASE_URL", "\"https://api.yoyoreminder.cn/\"")
            buildConfigField("String", "AI_BASE_URL", "\"https://api.yoyoreminder.cn/api/yoyo/ai\"")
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
