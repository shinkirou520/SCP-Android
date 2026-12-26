package info.free.scp.ui.reader

import info.free.scp.service.DeviceConditions

/** 什么时候准备下一篇。刚打开就关掉、随便翻翻的不算，看得出会接着读才准备。 */
internal object Prefetch {
    /** 至少停留这么久，首屏和图片先走。 */
    const val SETTLE = 3_000L

    /** 短文章没有可滚动的地方，或者读得很慢，停留到这时也算在读。 */
    const val PATIENCE = 30_000L

    /** 读过这么多就可以准备了。 */
    const val PROGRESS = 0.4f

    /** 本地已经有正文，只花一点处理器时间。 */
    fun fromDevice(device: DeviceConditions): Boolean = !device.batteryLow

    fun fromNetwork(device: DeviceConditions, allowMetered: Boolean): Boolean =
        device.online && !device.batteryLow && !device.dataSaver && (allowMetered || !device.metered)
}
