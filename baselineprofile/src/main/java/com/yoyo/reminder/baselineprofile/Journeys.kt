package com.yoyo.reminder.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until

/** Package of the app under test: the benchmark variants of :app install as com.yoyo.reminder.bench. */
val targetPackage: String =
    InstrumentationRegistry.getArguments().getString("targetAppId") ?: "com.yoyo.reminder.bench"

private const val WAIT_MS = 5_000L

/**
 * A fresh install opens on the privacy page. Accepting it is part of the real first-run journey, and afterwards
 * every launch goes straight to the home tab.
 */
fun MacrobenchmarkScope.acceptPrivacyIfShown() {
    device.wait(Until.findObject(By.text("同意并继续")), WAIT_MS)?.click()
    device.wait(Until.hasObject(By.text("首页")), WAIT_MS)
}

/** The everyday path: open each bottom tab, scroll where there is a list, and come back home. */
fun MacrobenchmarkScope.visitTabs() {
    for (tab in listOf("月历", "课程表", "设置", "首页")) {
        device.wait(Until.findObject(By.text(tab)), WAIT_MS)?.click() ?: continue
        device.waitForIdle()
        // Compose may recompose the list while it scrolls; a stale handle only skips the scroll, not the journey.
        runCatching {
            device.findObject(By.scrollable(true))?.let { list ->
                list.setGestureMargin(device.displayWidth / 5)
                list.fling(androidx.test.uiautomator.Direction.DOWN)
                device.waitForIdle()
            }
            device.findObject(By.scrollable(true))?.fling(androidx.test.uiautomator.Direction.UP)
        }
    }
}
