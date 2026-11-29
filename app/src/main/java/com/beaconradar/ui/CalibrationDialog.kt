package com.beaconradar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.beaconradar.BleScanner
import com.beaconradar.CalibrationFit
import com.beaconradar.CalibrationFitter
import com.beaconradar.CalibrationHub
import com.beaconradar.CalibrationSample
import com.beaconradar.FitPoint
import com.beaconradar.RadarSettings
import com.beaconradar.RadarSnapshot
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

private val Muted = Color(0xFF6B6B6B)
private val Hint = Color(0xFF9A9A9A)
private val Card = Color(0xFFFFFFFF)
private val Teal = Color(0xFF0B7285)
private val Good = Color(0xFF0F6E56)
private val Warn = Color(0xFFB26A00)
private val Bad = Color(0xFFA32D2D)

private fun fmt(v: Float, digits: Int = 1): String =
    String.format(Locale.US, "%.${digits}f", v)

/** 首页的校准状态卡片：未校准时明确提醒读数不可信 */
@Composable
fun CalibrationStatusCard(
    settings: RadarSettings,
    onOpen: () -> Unit
) {
    val done = settings.calibrated
    Column(
        Modifier
            .fillMaxWidth()
            .background(Card, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (done) "三点校准 · 已完成" else "三点校准 · 未完成",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = if (done) Good else Warn,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onOpen) {
                Text(if (done) "重新校准" else "去校准", fontSize = 12.sp)
            }
        }
        Text(
            if (done) {
                "A=${fmt(settings.rssiAt1m)} dBm · n=${fmt(settings.pathLossN, 2)} " +
                    "· 残差 ±${fmt(settings.calibrationSigmaDb)} dB"
            } else {
                "只填 1 米读数、把环境衰减指数写死，40 米外误差可达 2~3 倍。" +
                    "建议在校门口实测 3 / 10 / 25 米自动拟合。"
            },
            fontSize = 11.sp,
            color = Muted,
            lineHeight = 16.sp
        )
        val ownCount = settings.targets.count { it.hasOwnCalibration }
        if (ownCount > 0) {
            Text(
                "$ownCount 个信标有独立校准参数",
                fontSize = 11.sp,
                color = Teal
            )
        }
    }
}

/**
 * 三点校准向导。
 * 复用 RadarService 已经在跑的扫描（不另起 BLE 扫描器，避免华为 ROM 拒绝注册），
 * 每个距离连续采 8 秒取 RSSI 中位数，最后对 log10(d) 做最小二乘拟合出 A 和 n。
 */
@Composable
fun CalibrationDialog(
    settings: RadarSettings,
    snapshot: RadarSnapshot,
    onStartScan: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (RadarSettings) -> Unit
) {
    /** 0/1/2 = 三个采样点，3 = 拟合结果页 */
    var step by remember { mutableStateOf(0) }
    var collecting by remember { mutableStateOf(false) }
    var liveText by remember { mutableStateOf("") }
    val results = remember { mutableStateMapOf<Int, CalibrationSample>() }
    var fit by remember { mutableStateOf<CalibrationFit?>(null) }
    var notice by remember { mutableStateOf("") }
    /** "" = 结果套用到全部信标；否则是某个信标的 MAC */
    var applyTo by remember { mutableStateOf("") }

    DisposableEffect(Unit) {
        onDispose { CalibrationHub.clear() }
    }

    val enabled = settings.enabledTargets
    val sampleMac = if (applyTo.isNotEmpty()) {
        applyTo
    } else {
        enabled.firstOrNull()?.mac ?: ""
    }

    LaunchedEffect(collecting, step) {
        if (!collecting) return@LaunchedEffect
        while (true) {
            delay(200L)
            val s = CalibrationHub.snap()
            val elapsed = CalibrationHub.elapsedMs()
            liveText = "已采 ${s?.count ?: 0} 包 · 中值 " +
                (s?.medianDbm?.roundToInt()?.toString() ?: "—") + " dBm · " +
                fmt(elapsed / 1000f) + " / " +
                fmt(CalibrationFitter.SAMPLE_MS / 1000f) + " 秒"
            if (elapsed >= CalibrationFitter.SAMPLE_MS) {
                CalibrationHub.stop()
                if (s == null) {
                    notice = "一个广播包都没收到。确认信标有电、扫描已开启、距离别太远。"
                } else {
                    results[step] = s
                    notice = when {
                        !s.enough -> "只收到 ${s.count} 个包，样本偏少。可以把信标露出来再测一次。"
                        !s.stable -> "波动 ±${fmt(s.stdDevDb)} dB 偏大，尽量别让人群或身体挡在中间。"
                        else -> ""
                    }
                }
                collecting = false
                break
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (step < 3) "三点校准 · 第 ${step + 1}/3 步" else "三点校准 · 拟合结果",
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium
            )
        },
        text = {
            Column(
                Modifier
                    .heightIn(max = 430.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                if (enabled.isEmpty()) {
                    Text(
                        "还没有绑定信标。先关掉本窗口，用「绑定信标」添加至少一个。",
                        fontSize = 12.sp,
                        color = Bad
                    )
                    return@Column
                }

                if (!snapshot.scanning) {
                    Text(
                        "扫描还没开启，采不到广播包。点下方按钮开启扫描后再回来校准。",
                        fontSize = 12.sp,
                        color = Warn
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onStartScan) { Text("开启扫描", fontSize = 13.sp) }
                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = Color(0xFFEFEFEF))
                    Spacer(Modifier.height(10.dp))
                }

                // 校准对象：多信标时可以为某一个单独拟合
                if (step < 3 && !collecting) {
                    Text("校准对象", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(6.dp))
                    val choices = listOf("" to "全部共用") + enabled.map {
                        it.mac to (it.name.ifEmpty { "…" + it.mac.takeLast(4) })
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        choices.forEach { (mac, label) ->
                            ChoiceRow(
                                label = label,
                                detail = if (mac.isEmpty()) "结果套用到所有信标" else "只给这个信标保存独立参数",
                                selected = applyTo == mac,
                                onClick = { applyTo = mac }
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "采样信标：…${sampleMac.takeLast(6)}。请让孩子按平时的方式背好书包，" +
                            "手机拿在胸前，保持静止、中间不要有人挡住。",
                        fontSize = 11.sp,
                        color = Hint,
                        lineHeight = 16.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = Color(0xFFEFEFEF))
                    Spacer(Modifier.height(10.dp))
                }

                when {
                    step < 3 -> SampleStep(
                        step = step,
                        collecting = collecting,
                        liveText = liveText,
                        result = results[step],
                        notice = notice,
                        canStart = snapshot.scanning && sampleMac.isNotEmpty(),
                        onStart = {
                            results.remove(step)
                            notice = ""
                            liveText = "等待广播包…"
                            CalibrationHub.begin(sampleMac)
                            collecting = true
                        },
                        onRemeasure = {
                            results.remove(step)
                            notice = ""
                            liveText = "等待广播包…"
                            CalibrationHub.begin(sampleMac)
                            collecting = true
                        },
                        onNext = {
                            if (step < 2) {
                                step++
                                liveText = ""
                                notice = ""
                            } else {
                                val pts = (0..2).mapNotNull { i ->
                                    results[i]?.let {
                                        FitPoint(CalibrationFitter.DISTANCES_M[i], it.medianDbm)
                                    }
                                }
                                fit = CalibrationFitter.fit(pts)
                                step = 3
                            }
                        }
                    )

                    else -> ResultStep(
                        fit = fit,
                        results = results,
                        settings = settings,
                        applyTo = applyTo,
                        onSave = { updated ->
                            onSave(updated)
                            onDismiss()
                        }
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭", fontSize = 13.sp) }
        }
    )
}

@Composable
private fun ChoiceRow(
    label: String,
    detail: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(
                if (selected) Color(0xFFE1F5EE) else Color(0xFFF5F6F7),
                RoundedCornerShape(8.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .background(
                    if (selected) Teal else Color(0xFFC9CDCF),
                    RoundedCornerShape(50)
                )
                .padding(4.dp)
        ) {}
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(detail, fontSize = 10.sp, color = Hint)
        }
        if (selected) Text("已选", fontSize = 10.sp, color = Good)
    }
}

@Composable
private fun SampleStep(
    step: Int,
    collecting: Boolean,
    liveText: String,
    result: CalibrationSample?,
    notice: String,
    canStart: Boolean,
    onStart: () -> Unit,
    onRemeasure: () -> Unit,
    onNext: () -> Unit
) {
    val distance = CalibrationFitter.DISTANCES_M[step]
    Text(
        "把信标放到离手机 ${
            if (distance >= 10f) distance.roundToInt().toString() else fmt(distance, 0)
        } 米处",
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium
    )
    Spacer(Modifier.height(6.dp))
    Text(
        when (step) {
            0 -> "3 米是最近点。特意不用 1 米：近场 RSSI 容易饱和，还受握持姿势影响。"
            1 -> "10 米作为中间点，用来稳定拟合斜率。"
            else -> "25 米最关键：它决定外推到 40~50 米时的斜率是否可靠。"
        },
        fontSize = 11.sp,
        color = Muted,
        lineHeight = 16.sp
    )
    Spacer(Modifier.height(12.dp))

    if (collecting) {
        Text("采样中，请保持不动…", fontSize = 12.sp, color = Teal)
        Spacer(Modifier.height(6.dp))
        val elapsed = CalibrationHub.elapsedMs()
        val progress = (elapsed.toFloat() / CalibrationFitter.SAMPLE_MS).coerceIn(0f, 1f)
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .background(Color(0xFFE8ECEE), RoundedCornerShape(3.dp))
        ) {
            Box(
                Modifier
                    .fillMaxWidth(progress)
                    .height(6.dp)
                    .background(Teal, RoundedCornerShape(3.dp))
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(liveText, fontSize = 11.sp, color = Muted)
        return
    }

    if (result == null) {
        Button(
            onClick = onStart,
            enabled = canStart,
            modifier = Modifier.fillMaxWidth()
        ) { Text("开始采样（8 秒）", fontSize = 13.sp) }
        if (!canStart) {
            Text("需要先开启扫描并绑定信标", fontSize = 11.sp, color = Bad)
        }
        return
    }

    Column(
        Modifier
            .fillMaxWidth()
            .background(Color(0xFFF5F8F8), RoundedCornerShape(8.dp))
            .padding(10.dp)
    ) {
        Text("本点结果", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Good)
        Spacer(Modifier.height(5.dp))
        DataRow("RSSI 中位数", "${result.medianDbm.roundToInt()} dBm")
        DataRow("样本数", "${result.count} 包")
        DataRow("离散度", "±${fmt(result.stdDevDb)} dB")
        DataRow("范围", "${result.minDbm} ~ ${result.maxDbm} dBm")
    }
    if (notice.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        Text(notice, fontSize = 11.sp, color = Warn, lineHeight = 16.sp)
    }
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = onRemeasure,
            modifier = Modifier.weight(1f)
        ) { Text("重测", fontSize = 12.sp) }
        Button(
            onClick = onNext,
            modifier = Modifier.weight(1f)
        ) { Text(if (step < 2) "下一步" else "计算拟合", fontSize = 12.sp) }
    }
}

@Composable
private fun ResultStep(
    fit: CalibrationFit?,
    results: Map<Int, CalibrationSample>,
    settings: RadarSettings,
    applyTo: String,
    onSave: (RadarSettings) -> Unit
) {
    if (fit == null) {
        Text("采样数据不足，无法拟合。请关闭后重新校准。", fontSize = 12.sp, color = Bad)
        return
    }

    Text(
        when {
            fit.good -> "拟合质量良好，可以直接应用"
            !fit.physicallyValid -> "结果超出物理合理范围，多半是距离量错或中间有强反射体，建议重测"
            else -> "拟合偏差偏大，可用但距离仅供参考，建议在空旷处重测"
        },
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        color = if (fit.good) Good else Warn,
        lineHeight = 17.sp
    )
    Spacer(Modifier.height(10.dp))

    Column(
        Modifier
            .fillMaxWidth()
            .background(Color(0xFFF5F8F8), RoundedCornerShape(8.dp))
            .padding(10.dp)
    ) {
        DataRow("1 米处 RSSI  A", "${fmt(fit.rssiAt1m)} dBm")
        DataRow("环境衰减指数 n", fmt(fit.pathLossN, 2))
        DataRow("拟合残差 σ", "±${fmt(fit.sigmaDb)} dB")
        DataRow("决定系数 R²", fmt(fit.r2, 2))
    }
    Spacer(Modifier.height(10.dp))

    Text("各点偏差", fontSize = 12.sp, fontWeight = FontWeight.Medium)
    Spacer(Modifier.height(5.dp))
    (0..2).forEach { i ->
        val s = results[i]
        val d = CalibrationFitter.DISTANCES_M[i]
        val predicted = CalibrationFitter.expectedRssi(d, fit.rssiAt1m, fit.pathLossN)
        val error = fit.residualsDb.getOrNull(i) ?: 0f
        DataRow(
            "${d.roundToInt()} 米",
            if (s != null) "实测 ${s.medianDbm.roundToInt()} · 模型 ${predicted.roundToInt()} · 偏差 ${
                if (error >= 0) "+" else ""
            }${fmt(error)} dB" else "未采样"
        )
    }
    Spacer(Modifier.height(8.dp))
    Text(
        "σ 会用来把单一距离读数变成可信区间（例如「约 32 m · 24~43 m」），" +
            "这比假装能给出精确米数更诚实。",
        fontSize = 11.sp,
        color = Hint,
        lineHeight = 16.sp
    )
    Spacer(Modifier.height(12.dp))

    Button(
        onClick = {
            val now = System.currentTimeMillis()
            val updated = if (applyTo.isEmpty()) {
                // 全部共用：清掉各信标的独立参数，避免旧的独立值覆盖新结果
                settings.copy(
                    rssiAt1m = fit.rssiAt1m,
                    pathLossN = fit.pathLossN,
                    calibrationSigmaDb = fit.sigmaDb,
                    calibratedAtMs = now,
                    targets = settings.targets.map {
                        it.copy(rssiAt1m = null, pathLossN = null)
                    }
                )
            } else {
                settings.copy(
                    rssiAt1m = fit.rssiAt1m,
                    pathLossN = fit.pathLossN,
                    calibrationSigmaDb = fit.sigmaDb,
                    calibratedAtMs = now,
                    targets = settings.targets.map { t ->
                        if (BleScanner.sameMac(t.mac, applyTo)) {
                            t.copy(rssiAt1m = fit.rssiAt1m, pathLossN = fit.pathLossN)
                        } else t
                    }
                )
            }
            onSave(updated)
        },
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            if (applyTo.isEmpty()) "保存并应用到全部信标" else "保存为这个信标的独立参数",
            fontSize = 13.sp
        )
    }
    if (applyTo.isNotEmpty()) {
        Spacer(Modifier.height(5.dp))
        Text(
            "全局参数也会同步更新，作为其他未单独校准信标的默认值。",
            fontSize = 10.sp,
            color = Hint
        )
    }
}

@Composable
private fun DataRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, fontSize = 11.sp, color = Muted, modifier = Modifier.weight(1f))
        Text(value, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}
