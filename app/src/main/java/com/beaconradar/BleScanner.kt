package com.beaconradar

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context

data class AdvPacket(
    val mac: String,
    val name: String?,
    val rssi: Int,
    val timeMs: Long
)

/**
 * BLE 扫描封装。LOW_LATENCY 是能听到 40-50 米外弱信号的前提。
 *
 * 关键：onScanFailed 必须上报。以前把它吞掉，扫描被系统拒绝时界面会一直
 * 显示"正在搜索"却没有任何设备，用户完全无法判断是没信号还是没权限。
 */
class BleScanner(private val context: Context) {

    private val adapter: BluetoothAdapter? by lazy {
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    }

    private var callback: ScanCallback? = null

    val isSupported: Boolean get() = adapter != null

    val isEnabled: Boolean
        get() = try {
            adapter?.isEnabled == true
        } catch (e: SecurityException) {
            false
        }

    companion object {
        /** 归一化成 12 位纯十六进制，兼容 5806260203D2 与 58:06:26:02:03:D2 */
        fun normalizeMac(raw: String): String =
            raw.filter { it.isDigit() || it in 'A'..'F' || it in 'a'..'f' }
                .uppercase()

        /** 用户可能从 RL Beacon Tool 抄来无冒号的 MAC，比较时不能做严格字符串相等 */
        fun sameMac(a: String, b: String): Boolean {
            val na = normalizeMac(a)
            val nb = normalizeMac(b)
            return na.length == 12 && na == nb
        }

        private fun describeError(code: Int): String = when (code) {
            ScanCallback.SCAN_FAILED_ALREADY_STARTED ->
                "重复扫描：可能别的蓝牙工具正在占用，关掉它再试"
            ScanCallback.SCAN_FAILED_APPLICATION_REGISTRATION_FAILED ->
                "系统拒绝扫描注册（国产 ROM 常见）：请打开「位置信息」开关、关掉其他蓝牙 App、把蓝牙关掉再打开"
            ScanCallback.SCAN_FAILED_INTERNAL_ERROR ->
                "蓝牙内部错误：把蓝牙关掉再打开"
            ScanCallback.SCAN_FAILED_FEATURE_UNSUPPORTED ->
                "这台手机不支持该扫描特性"
            ScanCallback.SCAN_FAILED_OUT_OF_HARDWARE_RESOURCES ->
                "蓝牙资源被占满，等几秒再试"
            ScanCallback.SCAN_FAILED_SCANNING_TOO_FREQUENTLY ->
                "扫描过于频繁被系统限流，等几秒再试"
            else -> "扫描失败（错误码 $code）"
        }
    }

    /** 返回 true 表示扫描已启动；失败原因通过 onError 回传给界面 */
    @SuppressLint("MissingPermission")
    fun start(onPacket: (AdvPacket) -> Unit, onError: (String) -> Unit = {}): Boolean {
        val leScanner = try {
            adapter?.bluetoothLeScanner
        } catch (e: SecurityException) {
            onError("缺少「附近的设备」权限：设置 → 应用 → 信标雷达 → 权限，全部允许")
            return false
        }
        if (leScanner == null) {
            onError("蓝牙未开启或不可用，请先打开手机蓝牙")
            return false
        }

        stop()

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setReportDelay(0L)
            .build()

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                onPacket(
                    AdvPacket(
                        mac = result.device.address ?: return,
                        name = result.scanRecord?.deviceName,
                        rssi = result.rssi,
                        timeMs = System.currentTimeMillis()
                    )
                )
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, it) }
            }

            override fun onScanFailed(errorCode: Int) {
                onError(describeError(errorCode))
            }
        }

        return try {
            leScanner.startScan(null, settings, cb)
            callback = cb
            true
        } catch (e: SecurityException) {
            onError("缺少蓝牙/定位权限：设置 → 应用 → 信标雷达 → 权限，把「附近的设备」和「位置信息」都设为允许")
            false
        } catch (e: IllegalStateException) {
            onError("蓝牙适配器异常：把蓝牙关掉再打开")
            false
        }
    }

    fun stop() {
        val cb = callback ?: return
        try {
            adapter?.bluetoothLeScanner?.stopScan(cb)
        } catch (e: Exception) {
            // 蓝牙已关闭时会抛异常，忽略即可
        }
        callback = null
    }
}
