pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "yoyo-reminder"

// Module layout of PRD 1.4. Pure Kotlin modules keep their original directories.
include(
    ":core-model", ":core-domain", ":core-ui", ":core-data", ":core-notification",
    ":feature-today", ":feature-calendar", ":feature-event", ":feature-holiday", ":feature-timetable", ":feature-settings",
    ":widget", ":app",
    // Generates the app's Baseline Profile and measures startup (com.android.test module, never shipped).
    ":baselineprofile",
)
project(":core-model").projectDir = file("core/model")
project(":core-domain").projectDir = file("core/domain")
project(":core-ui").projectDir = file("core/ui")
project(":core-data").projectDir = file("core/data")
project(":core-notification").projectDir = file("core/notification")
project(":feature-today").projectDir = file("feature/today")
project(":feature-calendar").projectDir = file("feature/calendar")
project(":feature-event").projectDir = file("feature/event")
project(":feature-holiday").projectDir = file("feature/holiday")
project(":feature-timetable").projectDir = file("feature/timetable")
project(":feature-settings").projectDir = file("feature/settings")
