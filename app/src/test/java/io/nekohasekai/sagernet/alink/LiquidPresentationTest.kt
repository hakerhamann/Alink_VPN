package io.nekohasekai.sagernet.alink

import org.junit.Assert.assertEquals
import org.junit.Test

class LiquidPresentationTest {
    @Test
    fun coreFollowsTheServiceAndVerification() {
        fun scene(stopping: Boolean = false, waiting: Boolean = false, up: Boolean = false,
                  verified: Boolean = false, switching: Boolean = false, exhausted: Boolean = false,
                  recovery: Boolean = false, failed: Boolean = false, regionFailed: Boolean = false) =
            LinkScene.resolve(stopping, waiting, up, verified, switching, exhausted, recovery, failed, regionFailed)

        assertEquals(LinkScene.OFF, scene(verified = true))
        assertEquals(LinkScene.CONNECTING, scene(waiting = true))
        assertEquals(LinkScene.CONNECTING, scene(up = true))
        assertEquals(LinkScene.ACTIVE, scene(up = true, verified = true))
        assertEquals(LinkScene.SWITCHING, scene(up = true, verified = true, switching = true))
        assertEquals(LinkScene.DEGRADED, scene(up = true, verified = true, regionFailed = true))
        assertEquals(LinkScene.RECOVERING, scene(up = true, exhausted = true, recovery = true))
        assertEquals(LinkScene.ERROR, scene(up = true, failed = true))
        assertEquals(LinkScene.STOPPING, scene(stopping = true, up = true, verified = true))
    }

    @Test
    fun powerAndHeatOverrideManualGraphics() {
        assertEquals(LiquidQuality.ULTRA, LiquidQuality.choose(LiquidQuality.ULTRA, false, false, false))
        assertEquals(LiquidQuality.BALANCED, LiquidQuality.choose(LiquidQuality.AUTO, false, false, false))
        assertEquals(LiquidQuality.ECO, LiquidQuality.choose(LiquidQuality.AUTO, false, false, true))
        assertEquals(LiquidQuality.ECO, LiquidQuality.choose(LiquidQuality.ULTRA, true, false, false))
        assertEquals(LiquidQuality.ECO, LiquidQuality.choose(LiquidQuality.ULTRA, false, true, false))
    }

    @Test
    fun sessionDurationNeverShowsNegativeOrWrapsHours() {
        assertEquals("00:00:00", LiquidDashboard.formatDuration(-2))
        assertEquals("02:47:18", LiquidDashboard.formatDuration(10038))
        assertEquals("100:00:00", LiquidDashboard.formatDuration(360000))
    }
}
