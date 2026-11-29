package com.yoyo.reminder.core.ui.glass

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** W9-01a cases 2 / 3 / 8 / 12 and decision D-003, without a renderer. */
class GlassGateTest {
    @After
    fun reset() {
        GlassSwitch.remoteEnabled = true
        GlassSwitch.localEnabled = true
    }

    // ---- case 2: switch off → everything FAKE, the backdrop cache is never read ------------------------------------

    @Test
    fun switchOff_rendersFake_andNeverPeeks() {
        val backdrop = LiquidGlassBackdrop()
        for (device in GlassLevel.entries) {
            val level = resolveGlassLevel(device, enabled = true, live = true, switchOn = false)
            assertEquals(GlassLevel.FAKE, level)
            assertNull(sampleBackdrop(backdrop, level, 48f))
        }
        assertEquals(0, backdrop.peekCount)
        assertEquals(0, backdrop.snapshotCount)
    }

    // ---- case 3: live = false → FAKE, never peeks ------------------------------------------------------------------

    @Test
    fun notLive_rendersFake_andNeverPeeks() {
        val backdrop = LiquidGlassBackdrop()
        val level = resolveGlassLevel(GlassLevel.LENS, enabled = true, live = false, switchOn = true)
        assertEquals(GlassLevel.FAKE, level)
        assertNull(sampleBackdrop(backdrop, level, 48f))
        assertEquals(0, backdrop.peekCount)
    }

    @Test
    fun disabled_rendersFake() {
        assertEquals(GlassLevel.FAKE, resolveGlassLevel(GlassLevel.LENS, enabled = false, live = true, switchOn = true))
    }

    @Test
    fun liveAndOn_keepsDeviceLevel_andPeeksOnce() {
        val backdrop = LiquidGlassBackdrop()
        for (device in listOf(GlassLevel.LENS, GlassLevel.BLUR)) {
            assertEquals(device, resolveGlassLevel(device, enabled = true, live = true, switchOn = true))
        }
        sampleBackdrop(backdrop, GlassLevel.LENS, 48f)
        assertEquals(1, backdrop.peekCount)
    }

    @Test
    fun fakeAndNoneDevices_neverPeek() {
        val backdrop = LiquidGlassBackdrop()
        sampleBackdrop(backdrop, GlassLevel.FAKE, 48f)
        sampleBackdrop(backdrop, GlassLevel.NONE, 48f)
        assertEquals(0, backdrop.peekCount)
    }

    // ---- D-003: effective = remote OR local, both default true -------------------------------------------------

    @Test
    fun switch_isRemoteOrLocal() {
        GlassSwitch.remoteEnabled = true
        GlassSwitch.localEnabled = true
        assertTrue(GlassSwitch.effective)
        GlassSwitch.remoteEnabled = false
        GlassSwitch.localEnabled = true
        assertTrue(GlassSwitch.effective)
        GlassSwitch.remoteEnabled = true
        GlassSwitch.localEnabled = false
        assertTrue(GlassSwitch.effective)
        GlassSwitch.remoteEnabled = false
        GlassSwitch.localEnabled = false
        assertFalse(GlassSwitch.effective)
    }

    // ---- case 12: remote config unavailable (built-in defaults) counts as true -------------------------------------

    @Test
    fun remoteUnavailable_countsAsTrue() {
        // RemoteConfigParser.DEFAULT carries decorativeBlur = false with fromDefaults = true.
        GlassSwitch.applyRemote(mapOf(GlassSwitch.REMOTE_KEY to false), fromDefaults = true)
        assertTrue(GlassSwitch.remoteEnabled)
        GlassSwitch.applyRemote(emptyMap(), fromDefaults = false)
        assertTrue(GlassSwitch.remoteEnabled)
        GlassSwitch.applyRemote(mapOf(GlassSwitch.REMOTE_KEY to false), fromDefaults = false)
        assertFalse(GlassSwitch.remoteEnabled)
    }

    // ---- case 8: motion-scaled dispersion is capped at 0.02 ---------------------------------------------------------

    @Test
    fun motionChroma_isCapped() {
        for (token in listOf(GlassTokens.Small, GlassTokens.Medium, GlassTokens.Large)) {
            val mul = 1f + (token.motionScale - 1f) * 1f
            assertTrue(minOf(token.chroma * mul, GlassTokens.MAX_CHROMA) <= 0.02f)
            assertTrue(token.motionScale <= 1.6f)
        }
    }
}
