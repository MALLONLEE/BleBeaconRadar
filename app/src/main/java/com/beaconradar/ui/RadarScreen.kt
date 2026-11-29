package com.beaconradar.ui

import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.beaconradar.BeaconTarget
import com.beaconradar.BleScanner
import com.beaconradar.DeviceStatus
import com.beaconradar.RadarSettings
import com.beaconradar.RadarSnapshot
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val TextMuted = Color(0xFF6B6B6B)
private val TextHint = Color(0xFF9A9A9A)
private val CardBg = Color(0xFFFFFFFF)
private val PageBg = Color(0xFFF7F8F8)

/** 雷达盘最大量程，超过这个距离统一贴在边缘 */
private const val MAX_RANGE_M = 60f

private data class DeviceRow(
    val mac: String,
    val name: String,
    val rssi: Int,
    val seenAt: Long
)

@Composable
fun RadarScreen(
    snapshot: RadarSnapshot,
    settings: RadarSettings,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onSaveSettings: (RadarSettings) -> Unit,
    onOpenBatterySettings: () -> Unit
) {
    var showBindDialog by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showCalibrationDialog by remember { mutableStateOf(false) }
    var showHuaweiGuide by remember { mutableStateOf(false) }

    val deviceStatus = rememberDeviceStatus()
    val accent = if (snapshot.alerting) Color(0xFFA32D2D) else Color(0xFF0B7285)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PageBg)
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("信标雷达", fontSize = 20.sp, fontWeight = FontWeight.Medium)
                Text(
                    text = when {
                        settings.targets.isEmpty() -> "还没有绑定信标"
                        settings.targets.size == 1 ->
                            settings.targets.first().name.ifEmpty { settings.targets.first().mac }
                        else -> "已绑定 ${settings.targets.size} 个信标 · 在线 ${snapshot.onlineCount}"
                    },
                    fontSize = 12.sp,
                    color = TextMuted
                )
            }
            Box(
                modifier = Modifier
                    .background(
                        color = if (snapshot.scanning) Color(0xFFE1F5EE) else Color(0xFFEFEFEF),
                        shape = RoundedCornerShape(20.dp)
                    )
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = if (snapshot.scanning) "扫描中" else "已停止",
                    fontSize = 11.sp,
                    color = if (snapshot.scanning) Color(0xFF0F6E56) else TextMuted
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            RadarCanvas(snapshot = snapshot, accent = accent)
        }

        Spacer(Modifier.height(6.dp))

        Text(
            text = distanceHeadline(snapshot),
            fontSize = 34.sp,
            fontWeight = FontWeight.Medium,
            color = accent,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = statusLine(snapshot, settings),
            fontSize = 12.sp,
            color = TextMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        if (snapshot.scanning && snapshot.distanceLowM > 0f && snapshot.distanceHighM > 0f) {
            Text(
                text = "可信范围 ${snapshot.distanceLowM.roundToInt()}~" +
                    "${snapshot.distanceHighM.roundToInt()} m · " +
                    if (snapshot.calibrated) "已三点校准" else "未校准，仅供参考",
                fontSize = 11.sp,
                color = if (snapshot.calibrated) TextHint else Color(0xFFB26A00),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(Modifier.height(16.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricCard(
                label = "信号强度",
                value = if (snapshot.scanning && snapshot.lastSeenAgeMs < 15000) "${snapshot.rawRssi} dBm" else "—",
                hint = if (snapshot.packets > 0) "已收 ${snapshot.packets} 包" else "等待信号",
                modifier = Modifier.weight(1f)
            )
            MetricCard(
                label = "方位",
                value = snapshot.bearingDeg?.let { "${it.roundToInt()}°" } ?: "未知",
                hint = "转动手机可推测",
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(Modifier.height(12.dp))

        CalibrationStatusCard(settings = settings) { showCalibrationDialog = true }

        Spacer(Modifier.height(12.dp))

        SelfCheckCard(
            status = deviceStatus,
            onFixBattery = onOpenBatterySettings,
            onOpenGuide = { showHuaweiGuide = true }
        )

        Spacer(Modifier.height(12.dp))
        ScanDiagCard(snapshot)

        if (snapshot.beaconCount > 0) {
            Spacer(Modifier.height(12.dp))
            BeaconListCard(snapshot)
        }

        Spacer(Modifier.height(16.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = onStart,
                enabled = !snapshot.scanning,
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(10.dp)
            ) { Text(if (snapshot.scanning) "扫描中" else "开始扫描", fontSize = 14.sp) }

            OutlinedButton(
                onClick = onStop,
                enabled = snapshot.scanning,
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(10.dp)
            ) { Text("停止", fontSize = 14.sp) }
        }

        Spacer(Modifier.height(10.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = { showBindDialog = true },
                modifier = Modifier.weight(1f).height(44.dp),
                shape = RoundedCornerShape(10.dp)
            ) { Text("绑定信标", fontSize = 13.sp) }

            OutlinedButton(
                onClick = { showSettingsDialog = true },
                modifier = Modifier.weight(1f).height(44.dp),
                shape = RoundedCornerShape(10.dp)
            ) { Text("参数与校准", fontSize = 13.sp) }
        }

        Spacer(Modifier.height(6.dp))

        TextButton(
            onClick = onOpenBatterySettings,
            colors = ButtonDefaults.textButtonColors(contentColor = TextMuted)
        ) { Text("允许后台运行（防息屏被冻结）", fontSize = 12.sp) }

        Spacer(Modifier.height(8.dp))

        Column(
            Modifier
                .fillMaxWidth()
                .background(CardBg, RoundedCornerShape(12.dp))
                .padding(14.dp)
        ) {
            Text("怎么用", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = Color(0xFFEFEFEF))
            Spacer(Modifier.height(8.dp))
            HintLine("1", "把信标绑在书包肩带上，尽量别被身体挡住")
            HintLine("2", "第一次用先做「三点校准」：3 / 10 / 25 米各采 8 秒，自动拟合出环境参数")
            HintLine("3", "到校门口点开始扫描，手机放胸前口袋，锁屏也会一直扫")
            HintLine("4", "提醒距离建议先设 45 米，实测后再调整")
        }

        Spacer(Modifier.height(24.dp))

        Text(
            text = "距离为估算值，用于判断\"近不近\"，不能作为精确测距。请勿让孩子单独依赖本工具。",
            fontSize = 11.sp,
            color = TextHint,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(16.dp))
    }

    if (showBindDialog) {
        BindDialog(
            settings = settings,
            onDismiss = { showBindDialog = false },
            onSave = onSaveSettings
        )
    }

    if (showSettingsDialog) {
        SettingsDialog(
            settings = settings,
            onDismiss = { showSettingsDialog = false },
            onSave = onSaveSettings
        )
    }

    if (showCalibrationDialog) {
        CalibrationDialog(
            settings = settings,
            snapshot = snapshot,
            onStartScan = onStart,
            onDismiss = { showCalibrationDialog = false },
            onSave = onSaveSettings
        )
    }

    if (showHuaweiGuide) {
        HuaweiGuideDialog(onDismiss = { showHuaweiGuide = false })
    }
}

/**
 * 每次回到前台重新检测一次——用户可能刚去设置里改了权限，
 * 不在 onResume 刷新的话卡片会一直显示旧状态，让人以为没生效。
 */
@Composable
private fun rememberDeviceStatus(): DeviceStatus {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var status by remember { mutableStateOf(DeviceStatus.check(context)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                status = DeviceStatus.check(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return status
}

@Composable
private fun SelfCheckCard(
    status: DeviceStatus,
    onFixBattery: () -> Unit,
    onOpenGuide: () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(CardBg, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("运行自检", fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text(
                text = if (status.allGood) "可以正常使用" else "有项目需要处理",
                fontSize = 11.sp,
                color = if (status.allGood) Color(0xFF0F6E56) else Color(0xFFA32D2D)
            )
        }
        Spacer(Modifier.height(6.dp))
        StatusLine("蓝牙", status.bluetoothOn, if (status.bluetoothOn) "已开启" else "未开启")
        StatusLine("通知", status.notificationGranted, if (status.notificationGranted) "已允许" else "被禁止")
        StatusLine(
            "后台限制",
            status.batteryUnrestricted,
            if (status.batteryUnrestricted) "已放行" else "会被息屏冻结"
        )
        StatusLine(
            "蓝牙/定位权限",
            status.permissionsGranted,
            if (status.permissionsGranted) "已允许" else "缺权限，扫描会没结果"
        )
        StatusLine(
            "位置信息开关",
            status.locationOn,
            if (status.locationOn) "已打开" else "未打开，华为必须开"
        )

        if (!status.permissionsGranted) {
            val context = LocalContext.current
            TextButton(
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:${context.packageName}")
                            )
                        )
                    }
                },
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp)
            ) { Text("去开启权限", fontSize = 12.sp, color = Color(0xFF0B7285)) }
        }

        if (!status.batteryUnrestricted) {
            TextButton(
                onClick = onFixBattery,
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp)
            ) { Text("去解除电池限制", fontSize = 12.sp, color = Color(0xFF0B7285)) }
        }

        if (status.isHuaweiFamily) {
            TextButton(
                onClick = onOpenGuide,
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp)
            ) { Text("华为 / 荣耀 后台保活设置 →", fontSize = 12.sp, color = Color(0xFF0B7285)) }
        }
    }
}

/**
 * 扫描诊断。把「完全扫不到」「扫到了但绑定错了」「一切正常」三种情况明确区分开，
 * 以前这些信息全被丢掉，用户只能看到"搜不到"三个字。
 */
@Composable
private fun ScanDiagCard(snapshot: RadarSnapshot) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(CardBg, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("扫描诊断", fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text(
                text = when {
                    snapshot.scanError.isNotEmpty() -> "扫描失败"
                    !snapshot.scanning -> "未扫描"
                    snapshot.allPackets > 0 -> "收到 ${snapshot.allPackets} 个包"
                    else -> "一个包都没收到"
                },
                fontSize = 11.sp,
                color = if (snapshot.scanError.isEmpty() && snapshot.allPackets > 0)
                    Color(0xFF0F6E56) else Color(0xFFA32D2D)
            )
        }
        Spacer(Modifier.height(6.dp))

        if (snapshot.scanError.isNotEmpty()) {
            Text(snapshot.scanError, fontSize = 12.sp, color = Color(0xFFA32D2D))
            Spacer(Modifier.height(4.dp))
        }
        Text(
            "附近所有蓝牙设备累计 ${snapshot.allPackets} 个广播包（含别人的设备）",
            fontSize = 12.sp,
            color = TextMuted
        )
        if (snapshot.lastSeenDevice.isNotEmpty()) {
            Text("最近：${snapshot.lastSeenDevice}", fontSize = 11.sp, color = TextHint)
        }
        if (snapshot.scanning && snapshot.allPackets == 0 && snapshot.scanError.isEmpty()) {
            Text(
                "一个包都收不到 = 权限或「位置信息」开关的问题，不是信标没电。" +
                    "检查上方两项自检，并关掉其他正在扫描的蓝牙 App。",
                fontSize = 11.sp,
                color = Color(0xFFA32D2D)
            )
        }
        if (snapshot.bound && snapshot.allPackets > 0 && snapshot.packets == 0) {
            Text(
                "能收到别人的设备、却收不到任何已绑定信标 —— MAC 填错了，或者信标没电了。" +
                    "在绑定窗口核对 MAC，并看下方每个信标的状态。",
                fontSize = 11.sp,
                color = Color(0xFFA32D2D)
            )
        }
    }
}

/** 每个绑定信标的在线状态：哪个没电了一眼就能看出来 */
@Composable
private fun BeaconListCard(snapshot: RadarSnapshot) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(CardBg, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("已绑定信标", fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text("${snapshot.onlineCount}/${snapshot.beaconCount} 在线", fontSize = 11.sp, color = TextMuted)
        }
        Spacer(Modifier.height(6.dp))
        snapshot.beacons.forEach { b ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .background(
                            color = if (b.online) Color(0xFF12897A) else Color(0xFFC9CDCF),
                            shape = RoundedCornerShape(50)
                        )
                        .padding(5.dp)
                ) {}
                Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        b.name.ifEmpty { "信标 ${b.mac.takeLast(4)}" },
                        fontSize = 13.sp,
                        color = if (b.online) Color.Unspecified else TextHint
                    )
                    Text("…${b.mac.takeLast(6)}", fontSize = 11.sp, color = TextHint)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        if (b.online && b.distanceM > 0f) "约 ${b.distanceM.roundToInt()} m" else "无信号",
                        fontSize = 13.sp,
                        color = if (b.online) Color(0xFF0F6E56) else TextHint
                    )
                    Text(
                        if (b.online) "${b.rssi} dBm" else "超过 15 秒未收到",
                        fontSize = 11.sp,
                        color = TextHint
                    )
                }
            }
            if (b.mac == snapshot.targetMac && b.online) {
                Text(
                    "当前取这个信标的信号" + if (b.individuallyCalibrated) " · 独立校准" else "",
                    fontSize = 10.sp,
                    color = Color(0xFF0B7285)
                )
            } else if (b.individuallyCalibrated) {
                Text("已单独校准", fontSize = 10.sp, color = Color(0xFF0F6E56))
            }
            HorizontalDivider(color = Color(0xFFF2F2F2))
        }
        Text(
            "提醒按信号最强的信标触发；某个信标没电不影响其他信标。",
            fontSize = 11.sp,
            color = TextHint
        )
    }
}

@Composable
private fun StatusLine(label: String, ok: Boolean, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .background(
                    color = if (ok) Color(0xFF12897A) else Color(0xFFE24B4A),
                    shape = RoundedCornerShape(50)
                )
                .padding(3.dp)
        ) {}
        Spacer(Modifier.width(8.dp))
        Text(label, fontSize = 12.sp, color = TextMuted, modifier = Modifier.weight(1f))
        Text(value, fontSize = 12.sp, color = if (ok) Color(0xFF0F6E56) else Color(0xFFA32D2D))
    }
}

@Composable
private fun HuaweiGuideDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("华为 / 荣耀 后台保活", fontSize = 16.sp, fontWeight = FontWeight.Medium) },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                Text(
                    "不做这几步，锁屏 5~10 分钟后扫描会被系统掐掉。改完回来看自检卡片是否全部变绿。",
                    fontSize = 12.sp,
                    color = TextMuted
                )
                Spacer(Modifier.height(12.dp))
                GuideStep("1", "应用启动管理", "设置 → 应用和服务 → 应用启动管理 → 信标雷达 → 关闭\"自动管理\"，三个开关全打开（自启动 / 关联启动 / 后台活动）")
                GuideStep("2", "电池优化", "设置 → 电池 → 让信标雷达进入\"不受限制\"，或点首页的\"去解除电池限制\"")
                GuideStep("3", "位置信息", "下拉通知栏把「位置信息 / GPS」也打开。老系统（Android 11 及以下）扫描蓝牙必须有它，否则一个包都收不到")
                GuideStep("4", "锁定后台", "多任务界面下拉本应用卡片，出现小锁图标，防止一键清理被杀")
                GuideStep("5", "通知", "设置 → 通知 → 信标雷达 → 允许通知，打开横幅和锁屏通知")
                GuideStep("6", "安装被拦", "设置 → 系统和更新 → 纯净模式 → 关闭，否则装不上 APK")
                Spacer(Modifier.height(10.dp))
                Text(
                    "注意：如果是 HarmonyOS 5.0（纯血鸿蒙），APK 本身装不上，需要另做鸿蒙原生版本。",
                    fontSize = 11.sp,
                    color = Color(0xFFA32D2D)
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("知道了", fontSize = 13.sp) } }
    )
}

@Composable
private fun GuideStep(index: String, title: String, detail: String) {
    Column(Modifier.padding(bottom = 10.dp)) {
        Text("$index. $title", fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Text(detail, fontSize = 12.sp, color = TextMuted, lineHeight = 17.sp)
    }
}

private fun distanceHeadline(snapshot: RadarSnapshot): String {
    if (!snapshot.scanning) return "—"
    val d = snapshot.distanceM
    return if (d > 0f) "约 ${d.roundToInt()} m" else "—"
}

private fun statusLine(snapshot: RadarSnapshot, settings: RadarSettings): String = when {
    snapshot.error.isNotEmpty() -> snapshot.error
    !snapshot.bound -> "请先绑定孩子书包上的信标"
    !snapshot.scanning -> "未开始扫描"
    snapshot.lastSeenAgeMs > 15000L -> "信号丢失，可能已超出范围"
    snapshot.trendDbmPerSec > 1.5f -> "正在接近 · 信号变强"
    snapshot.trendDbmPerSec < -1.5f -> "正在远离"
    else -> "距离变化不大 · 提醒阈值 ${settings.alertDistanceM.roundToInt()} 米"
}

@Composable
private fun HintLine(index: String, text: String) {
    Row(Modifier.padding(vertical = 3.dp)) {
        Text("$index. ", fontSize = 12.sp, color = Color(0xFF0B7285))
        Text(text, fontSize = 12.sp, color = TextMuted)
    }
}

@Composable
private fun MetricCard(label: String, value: String, hint: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .background(CardBg, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Text(label, fontSize = 11.sp, color = TextHint)
        Spacer(Modifier.height(4.dp))
        Text(value, fontSize = 18.sp, fontWeight = FontWeight.Medium)
        Text(hint, fontSize = 11.sp, color = TextHint)
    }
}

@Composable
private fun RadarCanvas(snapshot: RadarSnapshot, accent: Color) {
    val transition = rememberInfiniteTransition(label = "sweep")
    val sweepAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sweepAngle"
    )

    Canvas(modifier = Modifier.fillMaxSize()) {
        val radius = size.minDimension / 2f - 8.dp.toPx()
        val center = Offset(size.width / 2f, size.height / 2f)
        val ringColor = Color(0xFFCFE4F5)

        listOf(1f, 0.667f, 0.333f).forEach { factor ->
            drawCircle(
                color = ringColor,
                radius = radius * factor,
                center = center,
                style = Stroke(width = 1f)
            )
        }
        drawLine(ringColor, Offset(center.x - radius, center.y), Offset(center.x + radius, center.y), 1f)
        drawLine(ringColor, Offset(center.x, center.y - radius), Offset(center.x, center.y + radius), 1f)

        for (i in 0 until 24) {
            val angle = sweepAngle - i * 3.2f
            val t = (24 - i) / 24f
            drawArc(
                color = accent.copy(alpha = t * t * 0.20f),
                startAngle = angle,
                sweepAngle = 3.4f,
                useCenter = true,
                topLeft = Offset(center.x - radius, center.y - radius),
                size = Size(radius * 2f, radius * 2f)
            )
        }

        // 手机朝向指针：转到指针与光点重合，就是大致对着孩子的方向
        if (snapshot.compassDeg >= 0f) {
            val headingRad = Math.toRadians(snapshot.compassDeg.toDouble())
            val tip = Offset(
                x = center.x + (radius * 0.92f * sin(headingRad)).toFloat(),
                y = center.y - (radius * 0.92f * cos(headingRad)).toFloat()
            )
            drawLine(Color(0xFF9AA5AC), center, tip, strokeWidth = 1.5f)
            drawCircle(Color(0xFF6B7477), radius = 3.dp.toPx(), center = tip)
        }

        val fresh = snapshot.lastSeenAgeMs < 15000L
        val visible = snapshot.beacons.filter { it.online && it.distanceM > 0f }
        if (snapshot.bound && fresh && visible.isNotEmpty()) {
            val baseBearing = snapshot.bearingDeg ?: 0f
            visible.forEachIndexed { idx, b ->
                // 只有主信标有推测方位；其余光点按固定间隔铺开，方位仅作示意
                val rad = Math.toRadians((baseBearing + idx * 38f).toDouble())
                val r = (b.distanceM / MAX_RANGE_M).coerceIn(0.05f, 1f) * radius
                val point = Offset(
                    x = center.x + (r * sin(rad)).toFloat(),
                    y = center.y - (r * cos(rad)).toFloat()
                )
                val isPrimary = b.mac == snapshot.targetMac
                val dot = if (isPrimary) accent else Color(0xFFBA7517)
                if (isPrimary) {
                    drawCircle(dot.copy(alpha = 0.16f), radius = 22.dp.toPx(), center = point)
                    drawCircle(dot.copy(alpha = 0.42f), radius = 11.dp.toPx(), center = point)
                } else {
                    drawCircle(dot.copy(alpha = 0.16f), radius = 13.dp.toPx(), center = point)
                }
                drawCircle(dot, radius = if (isPrimary) 6.dp.toPx() else 5.dp.toPx(), center = point)
            }
        }

        drawCircle(Color(0xFF0B7285), radius = 6.dp.toPx(), center = center)
        drawCircle(Color.White, radius = 2.5.dp.toPx(), center = center)
    }
}

@Composable
private fun BindDialog(
    settings: RadarSettings,
    onDismiss: () -> Unit,
    onSave: (RadarSettings) -> Unit
) {
    val context = LocalContext.current
    val devices = remember { mutableStateMapOf<String, DeviceRow>() }
    var message by remember { mutableStateOf("正在搜索附近的信标…") }
    var totalPackets by remember { mutableStateOf(0) }
    var manualMac by remember { mutableStateOf("") }
    var manualName by remember { mutableStateOf("") }
    var bound by remember { mutableStateOf(settings.targets) }
    val status = remember { DeviceStatus.check(context) }

    fun addTarget(macRaw: String, nameRaw: String) {
        val mac = BleScanner.normalizeMac(macRaw)
        if (mac.length != 12 || bound.any { it.mac == mac }) return
        bound = bound + BeaconTarget(mac, nameRaw.ifBlank { "信标 ${mac.takeLast(4)}" })
        manualMac = ""
        manualName = ""
    }

    DisposableEffect(Unit) {
        val scanner = BleScanner(context)
        val mainHandler = Handler(Looper.getMainLooper())

        if (!scanner.isSupported) {
            mainHandler.post { message = "这台手机不支持蓝牙低功耗" }
        } else if (!scanner.isEnabled) {
            mainHandler.post { message = "请先打开手机蓝牙再回来" }
        } else if (!DeviceStatus.hasScanPermissions(context)) {
            mainHandler.post {
                message = "缺少「附近的设备」或定位权限。设置 → 应用 → 信标雷达 → 权限，全部允许后重开本窗口"
            }
        } else {
            val ok = scanner.start(
                onPacket = { packet ->
                    mainHandler.post {
                        totalPackets++
                        val old = devices[packet.mac]
                        if (old == null || packet.rssi > old.rssi) {
                            devices[packet.mac] =
                                DeviceRow(packet.mac, packet.name ?: "", packet.rssi, packet.timeMs)
                        }
                    }
                },
                onError = { msg -> mainHandler.post { message = msg } }
            )
            if (!ok && message == "正在搜索附近的信标…") {
                mainHandler.post { message = "扫描启动失败，请检查蓝牙权限" }
            }
        }

        onDispose { scanner.stop() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("绑定信标（可多个）", fontSize = 16.sp, fontWeight = FontWeight.Medium) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text("已绑定 ${bound.size} 个 · 建议书包和挂件各放一个", fontSize = 12.sp, color = TextMuted)
                Spacer(Modifier.height(6.dp))
                if (bound.isEmpty()) {
                    Text("还没绑定。从下面设备列表点选，或直接填 MAC。", fontSize = 12.sp, color = TextHint)
                }
                bound.forEach { t ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(t.name, fontSize = 13.sp)
                            Text(t.mac, fontSize = 11.sp, color = TextHint)
                        }
                        TextButton(onClick = { bound = bound.filterNot { it.mac == t.mac } }) {
                            Text("移除", fontSize = 12.sp, color = Color(0xFFA32D2D))
                        }
                    }
                    HorizontalDivider(color = Color(0xFFF2F2F2))
                }

                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = Color(0xFFEFEFEF))
                Spacer(Modifier.height(8.dp))
                Text("附近设备（点击添加）· 已收到 $totalPackets 个广播包", fontSize = 12.sp, color = TextMuted)
                if (!status.locationOn) {
                    Text(
                        "系统「位置信息」开关没打开，华为/荣耀会一个设备都扫不到",
                        fontSize = 11.sp,
                        color = Color(0xFFA32D2D)
                    )
                }
                if (!status.permissionsGranted) {
                    Text("权限没给全，扫描不会有结果", fontSize = 11.sp, color = Color(0xFFA32D2D))
                }
                Spacer(Modifier.height(6.dp))
                val sorted = devices.values.sortedByDescending { it.rssi }.take(12)
                if (sorted.isEmpty()) {
                    Text(message, fontSize = 12.sp, color = TextHint)
                }
                sorted.forEach { device ->
                    val mac = BleScanner.normalizeMac(device.mac)
                    val already = bound.any { it.mac == mac }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !already) { addTarget(device.mac, device.name) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                device.name.ifEmpty { "未知设备" },
                                fontSize = 13.sp,
                                color = if (already) TextHint else Color.Unspecified
                            )
                            Text(device.mac, fontSize = 11.sp, color = TextHint)
                        }
                        Text(
                            if (already) "已添加" else "+ 添加",
                            fontSize = 12.sp,
                            color = if (already) TextHint else Color(0xFF0B7285)
                        )
                    }
                    HorizontalDivider(color = Color(0xFFF2F2F2))
                }

                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = Color(0xFFEFEFEF))
                Spacer(Modifier.height(8.dp))
                Text("列表刷不出来？直接填 MAC，并给它起个备注名：", fontSize = 12.sp, color = TextMuted)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = manualMac,
                    onValueChange = { manualMac = it },
                    label = { Text("MAC 地址", fontSize = 12.sp) },
                    placeholder = { Text("5806260203D2", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = manualName,
                    onValueChange = { manualName = it },
                    label = { Text("备注名（选填，如 书包）", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { addTarget(manualMac, manualName) },
                    enabled = BleScanner.normalizeMac(manualMac).length == 12,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("添加到已绑定列表", fontSize = 13.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(settings.copy(targets = bound))
                onDismiss()
            }) { Text("保存", fontSize = 13.sp) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", fontSize = 13.sp) }
        }
    )
}

@Composable
private fun SettingsDialog(
    settings: RadarSettings,
    onDismiss: () -> Unit,
    onSave: (RadarSettings) -> Unit
) {
    var rssiText by remember { mutableStateOf(settings.rssiAt1m.toString()) }
    var nText by remember { mutableStateOf(settings.pathLossN.toString()) }
    var distanceText by remember { mutableStateOf(settings.alertDistanceM.roundToInt().toString()) }
    var cooldownText by remember { mutableStateOf(settings.alertCooldownSec.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("参数与校准", fontSize = 16.sp, fontWeight = FontWeight.Medium) },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text(
                    "推荐用首页的「三点校准」自动拟合 A 和 n，比手填单点准得多。" +
                        "这里是高级手动入口，改错会让距离偏差成倍放大。",
                    fontSize = 12.sp,
                    color = TextMuted,
                    lineHeight = 17.sp
                )
                Spacer(Modifier.height(8.dp))
                NumberField("1 米处 RSSI  A（dBm）", rssiText) { rssiText = it }
                NumberField("环境衰减指数 n（空旷 2.0 / 人群 2.6~3.2）", nText) { nText = it }
                NumberField("提醒距离（米）", distanceText) { distanceText = it }
                NumberField("提醒最短间隔（秒）", cooldownText) { cooldownText = it }
                Spacer(Modifier.height(10.dp))
                Text(
                    "A 和 n 共同决定距离：d = 10^((A − RSSI) / (10n))。" +
                        "n 差 1.0，40 米外的读数能差 2~3 倍，所以不要用猜的值。",
                    fontSize = 11.sp,
                    color = TextHint,
                    lineHeight = 16.sp
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    settings.copy(
                        rssiAt1m = rssiText.toFloatOrNull() ?: settings.rssiAt1m,
                        pathLossN = nText.toFloatOrNull() ?: settings.pathLossN,
                        alertDistanceM = distanceText.toFloatOrNull() ?: settings.alertDistanceM,
                        alertCooldownSec = cooldownText.toIntOrNull() ?: settings.alertCooldownSec
                    )
                )
                onDismiss()
            }) { Text("保存", fontSize = 13.sp) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", fontSize = 13.sp) }
        }
    )
}

@Composable
private fun NumberField(label: String, value: String, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { input ->
            onValueChange(input.filter { it.isDigit() || it == '.' || it == '-' })
        },
        label = { Text(label, fontSize = 11.sp) },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
    )
}
