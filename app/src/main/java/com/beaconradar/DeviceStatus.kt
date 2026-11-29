package com.beaconradar

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * 运行环境自检。
 *
 * 华为 / 荣耀这类 ROM 最大的坑不是代码，而是系统静默地把 BLE 扫描结果过滤为空：
 * 定位权限没给、或下拉通知栏里的「位置信息」开关没打开，扫描照样能启动、不报错，
 * 但一个广播包都收不到。所以这两项必须摆到界面上让用户看得见。
 */
data class DeviceStatus(
    val bluetoothOn: Boolean,
    val notificationGranted: Boolean,
    val batteryUnrestricted: Boolean,
    val permissionsGranted: Boolean,
    val locationOn: Boolean,
    val isHuaweiFamily: Boolean
) {
    val allGood: Boolean
        get() = bluetoothOn && notificationGranted && batteryUnrestricted &&
            permissionsGranted && locationOn

    companion object {
        /** 所有版本都查定位权限：去掉 neverForLocation 后，Android 12+ 同样需要它 */
        fun hasScanPermissions(context: Context): Boolean {
            val fine = granted(context, Manifest.permission.ACCESS_FINE_LOCATION)
            val coarse = granted(context, Manifest.permission.ACCESS_COARSE_LOCATION)
            val locationOk = fine || coarse
            val btOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                granted(context, Manifest.permission.BLUETOOTH_SCAN)
            } else {
                true
            }
            return locationOk && btOk
        }

        /** 系统级「位置信息」总开关，和 App 权限是两回事，两个都要开 */
        fun isLocationOn(context: Context): Boolean = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                lm?.isLocationEnabled ?: true
            } else {
                @Suppress("DEPRECATION")
                val mode = Settings.Secure.getInt(
                    context.contentResolver, Settings.Secure.LOCATION_MODE
                )
                @Suppress("DEPRECATION")
                mode != Settings.Secure.LOCATION_MODE_OFF
            }
        } catch (e: Exception) {
            true
        }

        private fun granted(context: Context, permission: String): Boolean =
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

        fun check(context: Context): DeviceStatus {
            val bluetoothOn = runCatching { BleScanner(context).isEnabled }.getOrDefault(false)

            val notificationGranted =
                runCatching { NotificationManagerCompat.from(context).areNotificationsEnabled() }
                    .getOrDefault(true)

            val powerManager =
                context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val batteryUnrestricted = runCatching {
                powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
            }.getOrDefault(false)

            val maker = (Build.MANUFACTURER ?: "").lowercase()
            val brand = (Build.BRAND ?: "").lowercase()
            val isHuaweiFamily = maker.contains("huawei") || maker.contains("honor") ||
                brand.contains("huawei") || brand.contains("honor")

            return DeviceStatus(
                bluetoothOn = bluetoothOn,
                notificationGranted = notificationGranted,
                batteryUnrestricted = batteryUnrestricted,
                permissionsGranted = hasScanPermissions(context),
                locationOn = isLocationOn(context),
                isHuaweiFamily = isHuaweiFamily
            )
        }
    }
}
