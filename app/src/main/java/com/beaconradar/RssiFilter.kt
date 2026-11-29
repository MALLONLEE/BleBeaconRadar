package com.beaconradar

/**
 * RSSI 平滑与趋势估计。
 *
 * 单包 RSSI 波动可达 ±10dB，直接用会让读数疯狂跳动。
 * 这里先取最近窗口的中位数（抗突发尖峰），再做 EMA（平滑但保留响应速度），
 * 趋势用 10 秒窗口的线性回归斜率表示，而不是"和上一次比"。
 */
class RssiFilter(
    private val windowSize: Int = 7,
    private val alpha: Float = 0.28f,
    private val historySize: Int = 40
) {

    private val raw = ArrayDeque<Pair<Long, Int>>()
    private var ema: Float? = null

    fun add(rssi: Int, nowMs: Long): Float {
        raw.addLast(nowMs to rssi)
        while (raw.size > historySize) raw.removeFirst()

        val recent = raw.takeLast(windowSize).map { it.second }.sorted()
        val median = recent[recent.size / 2].toFloat()

        val prev = ema
        ema = if (prev == null) median else prev + alpha * (median - prev)
        return ema!!
    }

    fun smoothed(): Float = ema ?: 0f

    fun hasData(): Boolean = ema != null

    /** dBm / 秒。正值表示信号在变强，也就是正在接近 */
    fun trend(nowMs: Long, spanMs: Long = 10_000L): Float {
        val pts = raw.filter { nowMs - it.first <= spanMs }
        if (pts.size < 4) return 0f

        val t0 = pts.first().first
        val xs = FloatArray(pts.size) { (pts[it].first - t0) / 1000f }
        val ys = FloatArray(pts.size) { pts[it].second.toFloat() }

        val mx = xs.average().toFloat()
        val my = ys.average().toFloat()
        var num = 0f
        var den = 0f
        for (i in xs.indices) {
            num += (xs[i] - mx) * (ys[i] - my)
            den += (xs[i] - mx) * (xs[i] - mx)
        }
        return if (den < 1e-4f) 0f else num / den
    }

    fun clear() {
        raw.clear()
        ema = null
    }
}
