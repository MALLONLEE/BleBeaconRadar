package com.beaconradar

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

/**
 * 手机朝向（方位角）。用于"转动手机找信号最强方向"这个测向法。
 * 没有地磁传感器的机器会一直返回 -1，界面自动隐藏方向提示。
 */
class CompassProvider(context: Context) : SensorEventListener {

    private val sensorManager =
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val rotationSensor: Sensor? =
        sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    private val rotationMatrix = FloatArray(9)
    private val orientation = FloatArray(3)

    @Volatile
    var azimuthDeg: Float = -1f
        private set

    fun start() {
        val s = rotationSensor ?: return
        sensorManager?.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME)
    }

    fun stop() {
        sensorManager?.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ROTATION_VECTOR) return
        SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
        SensorManager.getOrientation(rotationMatrix, orientation)
        var deg = Math.toDegrees(orientation[0].toDouble()).toFloat()
        if (deg < 0f) deg += 360f
        azimuthDeg = if (azimuthDeg < 0f) deg else lowPass(azimuthDeg, deg)
    }

    /** 允许跨越 0/360 边界的低通滤波 */
    private fun lowPass(prev: Float, current: Float): Float {
        var delta = current - prev
        if (delta > 180f) delta -= 360f
        if (delta < -180f) delta += 360f
        var v = prev + 0.22f * delta
        if (v < 0f) v += 360f
        if (v >= 360f) v -= 360f
        return v
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    val hasCompass: Boolean get() = rotationSensor != null
}
