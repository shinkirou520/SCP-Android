package info.free.scp.service

import android.content.Context
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.PowerManager
import info.free.scp.ScpApplication

/** 决定要不要做“锦上添花”的工作时看的几个条件。 */
data class DeviceConditions(val online: Boolean, val metered: Boolean, val dataSaver: Boolean, val batteryLow: Boolean) {
    companion object {
        private const val LOW_BATTERY = 20

        fun now(context: Context = ScpApplication.context): DeviceConditions {
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            val battery = context.getSystemService(BatteryManager::class.java)
            val level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            return DeviceConditions(
                online = HttpManager.isOnline(),
                metered = connectivity.isActiveNetworkMetered,
                dataSaver = connectivity.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED,
                batteryLow = context.getSystemService(PowerManager::class.java).isPowerSaveMode || (level in 1..LOW_BATTERY && !battery.isCharging)
            )
        }
    }
}
