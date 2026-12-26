package info.free.scp.ui.reader

import info.free.scp.service.DeviceConditions
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrefetchTest {
    private val wifi = DeviceConditions(online = true, metered = false, dataSaver = false, batteryLow = false)
    private val mobile = wifi.copy(metered = true)

    @Test
    fun mobileDataFollowsTheSetting() {
        assertTrue(Prefetch.fromNetwork(wifi, allowMetered = false))
        assertTrue(Prefetch.fromNetwork(mobile, allowMetered = true))
        assertFalse(Prefetch.fromNetwork(mobile, allowMetered = false))
    }

    @Test
    fun savingPowerOrDataMeansNoDownloads() {
        assertFalse(Prefetch.fromNetwork(wifi.copy(batteryLow = true), allowMetered = true))
        assertFalse(Prefetch.fromNetwork(mobile.copy(dataSaver = true), allowMetered = true))
        assertFalse(Prefetch.fromNetwork(wifi.copy(online = false), allowMetered = true))
    }

    /** 本地正文不看网络，只在快没电时停下。 */
    @Test
    fun localTextOnlyNeedsPower() {
        assertTrue(Prefetch.fromDevice(mobile.copy(online = false, dataSaver = true)))
        assertFalse(Prefetch.fromDevice(wifi.copy(batteryLow = true)))
    }
}
