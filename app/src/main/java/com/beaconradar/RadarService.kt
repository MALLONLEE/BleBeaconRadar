package com.beaconradar

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale

/**
 * 前台服务：锁屏、切到别的 App、熄屏都不会中断扫描。
 * 这是本项目不用小程序的核心原因——小程序切后台会被系统直接停掉蓝牙扫描。
 */
class RadarService : Service() {

    companion object {
        const val ACTION_START = "com.beaconradar.action.START"
        const val ACTION_STOP = "com.beaconradar.action.STOP"

        private const val CHANNEL_ID = "radar_channel"
        private const val NOTIFICATION_ID = 1001

        /** 全局状态，UI 直接订阅 */
        val state = MutableStateFlow(RadarSnapshot())

        /** 参数由 Activity 写入，服务读取 */
        @Volatile
        var settings: RadarSettings = RadarSettings()

        fun start(context: Context) {
            val intent = Intent(context, RadarService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, RadarService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var scanner: BleScanner
    private lateinit var compass: CompassProvider
    private val bearing = BearingEstimator()
    private val alertPlayer: AlertPlayer by lazy { AlertPlayer(this) }

    private var wakeLock: PowerManager.WakeLock? = null
    private var running = false

    private var lastPacketAt = 0L
    private var lastAlertAt = 0L
    private var lastNotificationAt = 0L
    private var alerting = false
    private var packets = 0

    private var rawRssi = 0
    private var smoothRssi = 0f
    private var distanceM = -1f
    private var distanceLowM = -1f
    private var distanceHighM = -1f
    private var trend = 0f
    private var errorMsg = ""
    private var allPackets = 0
    private var lastSeenDeviceText = ""
    private var scanErrorMsg = ""
    private var activeMac = ""
    private var activeName = ""
    private var onlineBeaconCount = 0
    private var totalBeaconCount = 0

    /** 每个信标独立滤波：切换"当前最强信标"时不会把两条 RSSI 曲线搅在一起 */
    private val runtimes = LinkedHashMap<String, BeaconRuntime>()

    private class BeaconRuntime(val mac: String, var name: String) {
        val filter = RssiFilter()
        var rawRssi = 0
        var smoothRssi = 0f
        var lastSeenMs = 0L
        var packets = 0

        fun reset() {
            filter.clear()
            rawRssi = 0
            smoothRssi = 0f
            lastSeenMs = 0L
            packets = 0
        }
    }

    /** 按当前设置同步运行时：新绑定的立刻开始跟踪，删掉的立刻停止 */
    private fun syncRuntimes() {
        val wanted = settings.enabledTargets
        runtimes.keys.retainAll(wanted.map { it.mac }.toSet())
        wanted.forEach { t ->
            val r = runtimes[t.mac]
            if (r == null) runtimes[t.mac] = BeaconRuntime(t.mac, t.name)
            else r.name = t.name
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            publish()
            handler.postDelayed(this, 400L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        scanner = BleScanner(this)
        compass = CompassProvider(this)
        createChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                shutdown()
                return START_NOT_STICKY
            }
            else -> beginScanning()
        }
        return START_STICKY
    }

    private fun beginScanning() {
        if (running) return

        startForegroundCompat(buildNotification(0f, false))

        if (!scanner.isSupported) {
            errorMsg = "这台手机不支持蓝牙低功耗"
            publish()
            return
        }
        if (!scanner.isEnabled) {
            errorMsg = "请先打开手机蓝牙"
            publish()
            return
        }
        // 未绑定也照常启动扫描。以前这里直接 return，用户点「开始扫描」后
        // 界面毫无反应、也看不到信标在不在广播，等于把排障线索全掐掉了。

        acquireWakeLock()
        compass.start()
        syncRuntimes()
        runtimes.values.forEach { it.reset() }
        bearing.clear()
        activeMac = ""
        activeName = ""
        lastPacketAt = 0L
        lastAlertAt = 0L
        alerting = false
        packets = 0
        allPackets = 0
        lastSeenDeviceText = ""
        scanErrorMsg = ""
        errorMsg = if (!settings.bound) {
            "还没绑定信标，先点下方「绑定信标」；当前仍会扫描附近所有设备"
        } else {
            ""
        }

        // BLE 回调不在主线程，统一切回主线程处理，避免多线程读写互相干扰
        val started = scanner.start(
            onPacket = { packet -> handler.post { onPacket(packet) } },
            onError = { msg ->
                handler.post {
                    scanErrorMsg = msg
                    errorMsg = msg
                    running = false
                    handler.removeCallbacks(ticker)
                    scanner.stop()
                    publish()
                }
            }
        )
        if (!started) {
            errorMsg = scanErrorMsg.ifEmpty { "扫描启动失败，请检查蓝牙权限" }
            releaseWakeLock()
            publish()
            return
        }

        running = true
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    /** 每收到一个广播包走这里（已切回主线程） */
    private fun onPacket(packet: AdvPacket) {
        val current = settings

        // 先统计所有设备，不管有没有绑定、MAC 对不对得上
        allPackets++
        // 校准向导复用同一条扫描链路，不另起 BLE 扫描器
        CalibrationHub.feed(packet.mac, packet.rssi)
        val label = packet.name?.takeIf { it.isNotBlank() } ?: "无名称"
        lastSeenDeviceText = "${packet.mac} · $label · ${packet.rssi} dBm"

        if (scanErrorMsg.isNotEmpty()) {
            // 能收到包就说明扫描已经恢复，把旧的错误提示清掉
            scanErrorMsg = ""
            errorMsg = ""
        }

        val mac = BleScanner.normalizeMac(packet.mac)
        val runtime = runtimes[mac] ?: return

        val now = packet.timeMs
        runtime.rawRssi = packet.rssi
        runtime.smoothRssi = runtime.filter.add(packet.rssi, now)
        runtime.lastSeenMs = now
        runtime.packets++
        packets++

        // 多个信标都在孩子身上，取"最近 15 秒内有信号且最强"的那个。
        // 任何一个零星命中都够触发提醒，比盯死单个信标更不容易漏报。
        val best = runtimes.values
            .filter { now - it.lastSeenMs <= 15_000L }
            .maxByOrNull { it.smoothRssi } ?: return

        activeMac = best.mac
        activeName = best.name
        rawRssi = best.rawRssi
        smoothRssi = best.smoothRssi
        trend = best.filter.trend(now)
        // 每个信标可以有自己的校准参数：书包肩带和挂件的天线朝向/遮挡不同，
        // 共用一组 A/n 会让其中一个信标的距离系统性偏差。
        val (calA, calN) = current.profileFor(best.mac)
        distanceM = DistanceModel.toDistance(smoothRssi, calA, calN)
        val range = DistanceModel.toRange(
            smoothRssi, calA, calN, current.calibrationSigmaDb
        )
        distanceLowM = range.first
        distanceHighM = range.second
        lastPacketAt = best.lastSeenMs

        val azimuth = compass.azimuthDeg
        if (azimuth >= 0f) bearing.feed(azimuth, smoothRssi, now)

        val cooldownMs = current.alertCooldownSec * 1000L
        if (distanceM in 0.5f..current.alertDistanceM && now - lastAlertAt > cooldownMs) {
            lastAlertAt = now
            alerting = true
            alertPlayer.fire(current.vibrateEnabled, current.soundEnabled)
            handler.postDelayed({ alertPlayer.stopSound() }, 8_000L)
        }

        // 走远超过 8 米（迟滞区间）才解除告警态，避免在阈值边缘反复横跳
        if (distanceM > current.alertDistanceM + 8f) {
            alerting = false
        }
    }

    private fun publish() {
        syncRuntimes()
        val now = System.currentTimeMillis()
        val age = if (lastPacketAt == 0L) Long.MAX_VALUE else now - lastPacketAt
        val lost = age > 15_000L

        val beaconList = runtimes.values.map { r ->
            val rAge = if (r.lastSeenMs == 0L) Long.MAX_VALUE else now - r.lastSeenMs
            val (pa, pn) = settings.profileFor(r.mac)
            val ownCal = settings.targets.any {
                BleScanner.sameMac(it.mac, r.mac) && it.hasOwnCalibration
            }
            BeaconStatus(
                mac = r.mac,
                name = r.name,
                rssi = r.rawRssi,
                distanceM = if (r.filter.hasData() && rAge <= 15_000L)
                    DistanceModel.toDistance(r.smoothRssi, pa, pn)
                else -1f,
                ageMs = rAge,
                online = rAge <= 15_000L,
                packets = r.packets,
                individuallyCalibrated = ownCal
            )
        }
        onlineBeaconCount = beaconList.count { it.online }
        totalBeaconCount = beaconList.size

        state.value = RadarSnapshot(
            scanning = running,
            bound = settings.bound,
            targetName = activeName,
            targetMac = activeMac,
            rawRssi = rawRssi,
            smoothRssi = smoothRssi,
            distanceM = if (lost) -1f else distanceM,
            distanceLowM = if (lost) -1f else distanceLowM,
            distanceHighM = if (lost) -1f else distanceHighM,
            trendDbmPerSec = if (lost) 0f else trend,
            lastSeenAgeMs = age,
            bearingDeg = if (lost) null else bearing.estimate(now),
            compassDeg = compass.azimuthDeg,
            alerting = alerting && !lost,
            packets = packets,
            error = errorMsg,
            allPackets = allPackets,
            lastSeenDevice = lastSeenDeviceText,
            scanError = scanErrorMsg,
            permissionsGranted = DeviceStatus.hasScanPermissions(this),
            locationOn = DeviceStatus.isLocationOn(this),
            beacons = beaconList,
            beaconCount = beaconList.size,
            onlineCount = onlineBeaconCount,
            calibrated = settings.calibrated
        )

        if (now - lastNotificationAt > 1_000L) {
            lastNotificationAt = now
            updateNotification(if (lost) -1f else distanceM, alerting)
        }
    }

    private fun shutdown() {
        running = false
        handler.removeCallbacksAndMessages(null)
        scanner.stop()
        compass.stop()
        alertPlayer.stopSound()
        releaseWakeLock()
        state.value = RadarSnapshot(scanning = false, error = "")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        runCatching { scanner.stop() }
        runCatching { compass.stop() }
        releaseWakeLock()
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BeaconRadar::scan").apply {
            setReferenceCounted(false)
            acquire(60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "信标雷达",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "扫描期间常驻显示孩子与你的距离"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(distance: Float, isAlerting: Boolean): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val title: String
        val text: String
        when {
            isAlerting -> {
                title = "孩子已进入提醒范围"
                text = String.format(Locale.US, "距离约 %.0f 米，注意看前方", distance)
            }
            distance < 0f -> {
                title = "雷达扫描中"
                text = if (totalBeaconCount > 0)
                    "已绑定 $totalBeaconCount 个信标 · 等待信号"
                else "尚未绑定信标"
            }
            else -> {
                title = "雷达扫描中"
                text = String.format(
                    Locale.US, "距离约 %.0f 米 · %d/%d 个信标在线",
                    distance, onlineBeaconCount, totalBeaconCount
                )
            }
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_radar)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openIntent)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(distance: Float, isAlerting: Boolean) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        runCatching { manager.notify(NOTIFICATION_ID, buildNotification(distance, isAlerting)) }
    }
}
