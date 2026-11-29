package com.beaconradar

/**
 * 用"人体遮挡"做粗略测向。
 *
 * 原理：手机正对信标时，你的身体在手机背后，不挡信号；
 * 你背对信标时，身体正好挡在中间，RSSI 会掉 6-15dB。
 * 所以边缓慢转身边记录，RSSI 最强的那个方位角就是信标的方位。
 *
 * 这不是真正的测向（真正测向需要蓝牙 5.1 的 AoA 多天线），
 * 精度大约 ±30°，只适合"他大概在哪个方向"这种需求，界面需注明仅供参考。
 */
class BearingEstimator(
    private val bucketDeg: Int = 15,
    private val validMs: Long = 25_000L
) {

    private val bucketCount = 360 / bucketDeg
    private val buckets = IntArray(bucketCount) { Int.MIN_VALUE }
    private val stamps = LongArray(bucketCount) { 0L }

    fun feed(azimuthDeg: Float, rssi: Float, nowMs: Long) {
        if (azimuthDeg < 0f) return
        var idx = (azimuthDeg / bucketDeg).toInt()
        if (idx >= bucketCount) idx = bucketCount - 1
        if (idx < 0) return

        buckets[idx] = if (buckets[idx] == Int.MIN_VALUE) {
            rssi.toInt()
        } else {
            (buckets[idx] * 0.7f + rssi.toInt() * 0.3f).toInt()
        }
        stamps[idx] = nowMs
    }

    /** 只在最近 25 秒内有数据的方位里找最强值，避免用过期读数 */
    fun estimate(nowMs: Long): Float? {
        var bestIdx = -1
        var bestVal = Int.MIN_VALUE
        for (i in 0 until bucketCount) {
            if (nowMs - stamps[i] > validMs) continue
            if (buckets[i] == Int.MIN_VALUE) continue
            if (buckets[i] > bestVal) {
                bestVal = buckets[i]
                bestIdx = i
            }
        }
        return if (bestIdx < 0) null else bestIdx * bucketDeg + bucketDeg / 2f
    }

    fun clear() {
        buckets.fill(Int.MIN_VALUE)
        stamps.fill(0L)
    }
}
