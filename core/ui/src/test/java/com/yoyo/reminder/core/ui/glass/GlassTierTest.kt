package com.yoyo.reminder.core.ui.glass

import android.app.ActivityManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * W9-01a case 1: the tier matrix. The §5.7 "sdk = [37]" case runs at 35: Robolectric 4.14.1 supports SDK ≤ 35
 * (37 is the dev phone's level; both are in the LENS range ≥ 33).
 */
@RunWith(RobolectricTestRunner::class)
class GlassTierTest {
    private fun detect(memBytes: Long): GlassLevel {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val am = ctx.getSystemService(ActivityManager::class.java)
        shadowOf(am).setMemoryInfo(ActivityManager.MemoryInfo().apply { totalMem = memBytes })
        return LiquidGlassTier.detect(ctx)
    }

    @Test
    @Config(sdk = [30])
    fun sdk30_isNone() = assertEquals(GlassLevel.NONE, detect(8L shl 30))

    @Test
    @Config(sdk = [31])
    fun sdk31_lowMem_isFake() = assertEquals(GlassLevel.FAKE, detect(2L shl 30))

    @Test
    @Config(sdk = [31])
    fun sdk31_highMem_isBlur() = assertEquals(GlassLevel.BLUR, detect(8L shl 30))

    @Test
    @Config(sdk = [32])
    fun sdk32_highMem_isBlur() = assertEquals(GlassLevel.BLUR, detect(8L shl 30))

    @Test
    @Config(sdk = [33])
    fun sdk33_lowMem_isFake() = assertEquals(GlassLevel.FAKE, detect(2L shl 30))

    @Test
    @Config(sdk = [33])
    fun sdk33_highMem_isLens() = assertEquals(GlassLevel.LENS, detect(8L shl 30))

    @Test
    @Config(sdk = [35])
    fun sdk35_highMem_isLens() = assertEquals(GlassLevel.LENS, detect(8L shl 30))
}
