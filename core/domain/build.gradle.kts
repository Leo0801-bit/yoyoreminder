import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

// :core-domain — pure Kotlin business rules (PRD 1.4). Whitelist: JDK, Kotlin stdlib, kotlinx.serialization.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kover)
}

// Coverage gate of PRD 1.5 (W9-01a §3.8): :core-domain line coverage >= 80 %.
kover {
    reports {
        verify {
            rule {
                minBound(80)
            }
        }
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        languageVersion.set(KotlinVersion.KOTLIN_2_0)
        allWarningsAsErrors.set(true)
    }
}

dependencies {
    api(project(":core-model"))
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit4)
    // Existing JUnit4 tests run unchanged on the JUnit Platform through the vintage engine; new tests use JUnit5 (PRD 1.1).
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit5.api)
    testRuntimeOnly(libs.junit5.engine)
    testRuntimeOnly(libs.junit5.vintage)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}
