package com.beaconradar

/**
 * 一个被绑定的信标。mac 统一存 12 位纯十六进制，避免带冒号/不带冒号两套写法。
 * rssiAt1m / pathLossN 为 null 时回退到全局参数——这样老版本数据、以及
 * "只校准一次套用到所有信标"的用法都不受影响。
 */
data class BeaconTarget(
    val mac: String,
    val name: String,
    val enabled: Boolean = true,
    val rssiAt1m: Float? = null,
    val pathLossN: Float? = null
) {
    val hasOwnCalibration: Boolean get() = rssiAt1m != null && pathLossN != null
}

/** 单个信标的实时状态，用于首页列表 */
data class BeaconStatus(
    val mac: String,
    val name: String,
    val rssi: Int,
    val distanceM: Float,
    /** 距上次收到广播的毫秒数，Long.MAX_VALUE 表示从未收到 */
    val ageMs: Long,
    val online: Boolean,
    val packets: Int,
    val individuallyCalibrated: Boolean = false
)

/** 一次扫描的完整快照，UI 直接订阅这个对象 */
data class RadarSnapshot(
    val scanning: Boolean = false,
    val bound: Boolean = false,
    /** 当前生效（信号最强）的信标 */
    val targetName: String = "",
    val targetMac: String = "",
    val rawRssi: Int = 0,
    val smoothRssi: Float = 0f,
    /** 估算距离，单位米；-1 表示还没有数据 */
    val distanceM: Float = -1f,
    /** 可信区间下界/上界，-1 表示无数据。比单一数字诚实得多 */
    val distanceLowM: Float = -1f,
    val distanceHighM: Float = -1f,
    /** RSSI 变化率，dBm/秒；正数代表正在接近 */
    val trendDbmPerSec: Float = 0f,
    /** 距上次收到广播的毫秒数 */
    val lastSeenAgeMs: Long = Long.MAX_VALUE,
    /** 估计方位角（0=正北，顺时针），null 表示尚不可信 */
    val bearingDeg: Float? = null,
    /** 手机当前朝向，-1 表示没有指南针 */
    val compassDeg: Float = -1f,
    val alerting: Boolean = false,
    val packets: Int = 0,
    val error: String = "",
    /** 扫描期间收到的**所有** BLE 广播包数（含非目标设备） */
    val allPackets: Int = 0,
    /** 最近看到的任一设备，格式 "MAC · 名称 · RSSI" */
    val lastSeenDevice: String = "",
    /** 扫描失败/权限问题的人话描述，空串表示扫描正常 */
    val scanError: String = "",
    val permissionsGranted: Boolean = true,
    val locationOn: Boolean = true,
    /** 每个已绑定信标的实时状态 */
    val beacons: List<BeaconStatus> = emptyList(),
    val beaconCount: Int = 0,
    val onlineCount: Int = 0,
    /** 是否已经做过三点校准（未校准时界面要提醒读数不可信） */
    val calibrated: Boolean = false
)

/** 可调参数。A 和 n 是距离精度的全部来源，必须用三点校准现场拟合 */
data class RadarSettings(
    /** 可绑定多个信标（书包一个、挂件一个），取信号最强者作为当前距离 */
    val targets: List<BeaconTarget> = emptyList(),
    /** 1 米处 RSSI（三点拟合的截距）。+4dBm 下通常 -45 ~ -58 */
    val rssiAt1m: Float = -59f,
    /** 环境路径损耗指数：空旷 2.0，人群/走廊 2.5-3.2，由三点拟合得出 */
    val pathLossN: Float = 2.8f,
    /** 校准拟合残差（dB），决定距离可信区间的宽度 */
    val calibrationSigmaDb: Float = 6f,
    /** 上次完成三点校准的时间戳，0 表示从未校准 */
    val calibratedAtMs: Long = 0L,
    /** 触发提醒的距离阈值 */
    val alertDistanceM: Float = 45f,
    /** 同一档提醒的最短间隔（秒） */
    val alertCooldownSec: Int = 60,
    val soundEnabled: Boolean = true,
    val vibrateEnabled: Boolean = true
) {
    val enabledTargets: List<BeaconTarget> get() = targets.filter { it.enabled }
    val bound: Boolean get() = enabledTargets.isNotEmpty()
    val calibrated: Boolean get() = calibratedAtMs > 0L

    /** 取某个信标实际使用的 (A, n)：优先用该信标自己的校准值 */
    fun profileFor(mac: String): Pair<Float, Float> {
        val t = targets.firstOrNull { BleScanner.sameMac(it.mac, mac) }
        return (t?.rssiAt1m ?: rssiAt1m) to (t?.pathLossN ?: pathLossN)
    }
}

object DistanceModel {
    /**
     * 对数距离路径损耗模型：
     * RSSI = A - 10 * n * log10(d)  =>  d = 10^((A - RSSI) / (10n))
     */
    fun toDistance(rssi: Float, rssiAt1m: Float, n: Float): Float {
        if (rssi >= 0f) return -1f
        val safeN = if (n < 1.2f) 1.2f else n
        val exp = (rssiAt1m - rssi) / (10f * safeN)
        val d = Math.pow(10.0, exp.toDouble()).toFloat()
        return if (d.isNaN() || d.isInfinite()) -1f else d.coerceIn(0.2f, 300f)
    }

    /**
     * 可信区间。sigmaDb 是校准残差（含多径与 RSSI 噪声），
     * 信号强 ±sigma 对应距离更近 / 更远，返回 (近端, 远端)。
     */
    fun toRange(rssi: Float, rssiAt1m: Float, n: Float, sigmaDb: Float): Pair<Float, Float> {
        val s = sigmaDb.coerceIn(3f, 12f)
        val near = toDistance(rssi + s, rssiAt1m, n)
        val far = toDistance(rssi - s, rssiAt1m, n)
        return near to far
    }
}
