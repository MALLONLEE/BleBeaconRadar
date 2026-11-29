package com.beaconradar

import java.util.Collections
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * 一次定点采样的结果。
 * 单包 RSSI 有 ±8~10dB 的多径噪声，手抄主界面瞬时值会带来巨大误差；
 * 校准必须连续采若干秒取中位数，并记录离散度作为可信度依据。
 */
data class CalibrationSample(
    val count: Int,
    val medianDbm: Float,
    val meanDbm: Float,
    val stdDevDb: Float,
    val minDbm: Int,
    val maxDbm: Int
) {
    /** 120ms 广播间隔下 8 秒理论约 66 包，要求至少 8 包才算采够 */
    val enough: Boolean get() = count >= 8
    val stable: Boolean get() = stdDevDb <= 9f
    val usable: Boolean get() = enough && stable
}

/**
 * 采样中枢。RadarService 把每个广播包喂进来，校准向导定时读取统计。
 * 刻意不另开一个 BLE 扫描器：华为/荣耀上两个 App 同时注册扫描会被系统拒绝。
 */
object CalibrationHub {

    private val samples = Collections.synchronizedList(mutableListOf<Int>())

    @Volatile private var activeMac = ""
    @Volatile private var startedAtMs = 0L
    @Volatile private var collecting = false

    fun begin(mac: String) {
        activeMac = BleScanner.normalizeMac(mac)
        synchronized(samples) { samples.clear() }
        startedAtMs = System.currentTimeMillis()
        collecting = true
    }

    fun feed(mac: String, rssi: Int) {
        if (!collecting) return
        if (!BleScanner.sameMac(mac, activeMac)) return
        synchronized(samples) { samples.add(rssi) }
    }

    fun stop() {
        collecting = false
    }

    fun elapsedMs(): Long =
        if (startedAtMs == 0L) 0L else System.currentTimeMillis() - startedAtMs

    fun snap(): CalibrationSample? {
        val list = synchronized(samples) { samples.toList() }
        if (list.isEmpty()) return null

        val sorted = list.sorted()
        val median = if (sorted.size % 2 == 1) {
            sorted[sorted.size / 2].toFloat()
        } else {
            (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2f
        }
        val mean = list.sum().toFloat() / list.size
        var variance = 0.0
        for (v in list) {
            val d = v - mean
            variance += d * d
        }
        val sd = if (list.size > 1) sqrt(variance / (list.size - 1)).toFloat() else 0f

        return CalibrationSample(
            count = list.size,
            medianDbm = median,
            meanDbm = mean,
            stdDevDb = sd,
            minDbm = sorted.first(),
            maxDbm = sorted.last()
        )
    }

    fun clear() {
        collecting = false
        activeMac = ""
        startedAtMs = 0L
        synchronized(samples) { samples.clear() }
    }
}

/** 一个采样点：已知距离 + 该距离下测得的 RSSI 中位数 */
data class FitPoint(val distanceM: Float, val rssiDbm: Float)

/**
 * 拟合结果。模型 RSSI = A - 10·n·log10(d)：
 *   A = 1 米处 RSSI，n = 环境路径损耗指数
 * sigmaDb 是拟合残差，用来把单点距离读数变成可信区间。
 */
data class CalibrationFit(
    val rssiAt1m: Float,
    val pathLossN: Float,
    val sigmaDb: Float,
    val r2: Float,
    val residualsDb: List<Float>,
    val pointCount: Int
) {
    /** n 超出物理合理范围，多半是距离量错或中间有强反射体 */
    val physicallyValid: Boolean
        get() = pathLossN in 1.6f..4.2f && rssiAt1m in -95f..-30f

    val good: Boolean
        get() = physicallyValid && sigmaDb <= 8f && pointCount >= 3 && r2 >= 0.6f
}

object CalibrationFitter {

    /** 避开 <2m 的近场（RSSI 易饱和、受握持姿态影响大），并覆盖到目标距离的一半以上 */
    val DISTANCES_M = listOf(3f, 10f, 25f)
    const val SAMPLE_MS = 8_000L

    /**
     * 对 x = log10(d) 做最小二乘线性回归 y = A + slope·x，其中 slope = -10n。
     * 三个点同时解出 A 和 n，比"1 米一个点 + 拍脑袋填 n"精度高得多：
     * n 的误差会在 40 米外被指数放大，是原来最大的误差来源。
     */
    fun fit(points: List<FitPoint>): CalibrationFit? {
        if (points.size < 2) return null

        val xs = points.map { log10(it.distanceM.toDouble()) }
        val ys = points.map { it.rssiDbm.toDouble() }
        val mx = xs.average()
        val my = ys.average()

        var num = 0.0
        var den = 0.0
        for (i in xs.indices) {
            num += (xs[i] - mx) * (ys[i] - my)
            den += (xs[i] - mx) * (xs[i] - mx)
        }
        if (den < 1e-8) return null

        val slope = num / den
        val intercept = my - slope * mx
        val n = (-slope / 10.0).toFloat()
        val a = intercept.toFloat()

        val residuals = xs.indices.map {
            (ys[it] - (intercept + slope * xs[it])).toFloat()
        }
        var sse = 0.0
        for (e in residuals) sse += e * e
        var sst = 0.0
        for (y in ys) sst += (y - my) * (y - my)
        val r2 = if (sst < 1e-8) 1f else (1.0 - sse / sst).toFloat()

        // 残差给 3dB 下限：BLE 单包噪声物理上消不掉，不能过度自信
        val sigma = sqrt(sse / points.size).toFloat().coerceAtLeast(3f)

        return CalibrationFit(
            rssiAt1m = a,
            pathLossN = n,
            sigmaDb = sigma,
            r2 = r2,
            residualsDb = residuals,
            pointCount = points.size
        )
    }

    /** 用拟合出的 A/n 反算某距离应有的 RSSI，用于向导里显示"预计读数" */
    fun expectedRssi(distanceM: Float, a: Float, n: Float): Float =
        a - 10f * n * log10(distanceM.toDouble()).toFloat()
}
