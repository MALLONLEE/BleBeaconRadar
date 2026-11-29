package com.beaconradar

import android.content.Context
import android.content.SharedPreferences
import java.net.URLDecoder
import java.net.URLEncoder

class SettingsStore(context: Context) {

    private val sp: SharedPreferences =
        context.getSharedPreferences("radar_settings", Context.MODE_PRIVATE)

    fun load(): RadarSettings = RadarSettings(
        targets = loadTargets(),
        rssiAt1m = sp.getFloat("rssi_1m", -59f),
        pathLossN = sp.getFloat("path_loss_n", 2.8f),
        calibrationSigmaDb = sp.getFloat("calib_sigma", 6f),
        calibratedAtMs = sp.getLong("calib_at", 0L),
        alertDistanceM = sp.getFloat("alert_distance", 45f),
        alertCooldownSec = sp.getInt("alert_cooldown", 60),
        soundEnabled = sp.getBoolean("sound", true),
        vibrateEnabled = sp.getBoolean("vibrate", true)
    )

    fun save(s: RadarSettings) {
        sp.edit()
            .putString("targets", encodeTargets(s.targets))
            .putFloat("rssi_1m", s.rssiAt1m)
            .putFloat("path_loss_n", s.pathLossN)
            .putFloat("calib_sigma", s.calibrationSigmaDb)
            .putLong("calib_at", s.calibratedAtMs)
            .putFloat("alert_distance", s.alertDistanceM)
            .putInt("alert_cooldown", s.alertCooldownSec)
            .putBoolean("sound", s.soundEnabled)
            .putBoolean("vibrate", s.vibrateEnabled)
            .apply()
    }

    /**
     * v0.1.x 只存单个 target_mac / target_name。这里做一次迁移，
     * 老用户覆盖安装后原来的绑定不会丢，直接变成列表里的第一个信标。
     */
    private fun loadTargets(): List<BeaconTarget> {
        val raw = sp.getString("targets", "") ?: ""
        if (raw.isNotBlank()) return decodeTargets(raw)

        val legacyMac = sp.getString("target_mac", "") ?: ""
        if (legacyMac.isBlank()) return emptyList()
        val mac = BleScanner.normalizeMac(legacyMac)
        if (mac.length != 12) return emptyList()
        return listOf(
            BeaconTarget(mac = mac, name = sp.getString("target_name", "") ?: "")
        )
    }

    /**
     * 格式：mac~url(name)~enabled~rssiAt1m~pathLossN
     * 后两字段可为空（表示回退全局参数），这样 v0.2.x 的三字段旧数据能直接读。
     */
    private fun encodeTargets(list: List<BeaconTarget>): String =
        list.joinToString(";") { t ->
            listOf(
                t.mac,
                URLEncoder.encode(t.name, "UTF-8"),
                if (t.enabled) "1" else "0",
                t.rssiAt1m?.toString() ?: "",
                t.pathLossN?.toString() ?: ""
            ).joinToString("~")
        }

    private fun decodeTargets(raw: String): List<BeaconTarget> =
        raw.split(";").mapNotNull { part ->
            val f = part.split("~")
            if (f.size < 2) return@mapNotNull null
            val mac = BleScanner.normalizeMac(f[0])
            if (mac.length != 12) return@mapNotNull null
            BeaconTarget(
                mac = mac,
                name = runCatching { URLDecoder.decode(f[1], "UTF-8") }.getOrDefault(""),
                enabled = f.getOrNull(2) != "0",
                rssiAt1m = f.getOrNull(3)?.toFloatOrNull(),
                pathLossN = f.getOrNull(4)?.toFloatOrNull()
            )
        }
}
