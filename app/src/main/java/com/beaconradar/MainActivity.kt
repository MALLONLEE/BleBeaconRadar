package com.beaconradar

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.beaconradar.ui.RadarScreen

class MainActivity : ComponentActivity() {

    private lateinit var store: SettingsStore

    /** 用户是否已经点过「开始扫描」，用于权限给全之后自动补一次 */
    private var wantsScanning = false

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            if (result.values.all { it } && wantsScanning) {
                RadarService.start(this)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = SettingsStore(this)
        RadarService.settings = store.load()

        // 权限必须在任何 BLE 扫描之前申请。绑定弹窗自己就会启动扫描，
        // 以前只在「开始扫描」按钮里申请，用户第一次点「绑定信标」必然失败。
        requestMissingPermissions()

        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Color(0xFF0B7285),
                    onPrimary = Color.White,
                    secondary = Color(0xFF12897A),
                    onSecondary = Color.White,
                    surface = Color.White,
                    background = Color(0xFFF7F8F8),
                    error = Color(0xFFA32D2D)
                )
            ) {
                val snapshot by RadarService.state.collectAsStateWithLifecycle()
                var settings by remember { mutableStateOf(store.load()) }

                RadarScreen(
                    snapshot = snapshot,
                    settings = settings,
                    onStart = {
                        wantsScanning = true
                        requestMissingPermissions()
                        RadarService.start(this@MainActivity)
                    },
                    onStop = {
                        wantsScanning = false
                        RadarService.stop(this@MainActivity)
                    },
                    onSaveSettings = { updated ->
                        store.save(updated)
                        settings = updated
                        RadarService.settings = updated
                    },
                    onOpenBatterySettings = { openBatterySettings() }
                )
            }
        }
    }

    private fun requiredPermissions(): List<String> {
        val list = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            list += Manifest.permission.BLUETOOTH_SCAN
            list += Manifest.permission.BLUETOOTH_CONNECT
        }
        // 全版本都申请定位权限。华为 / 荣耀即使 Android 12+ 也常要求它，
        // 少了它扫描能启动但不返回任何广播包（静默失败，最难查）。
        list += Manifest.permission.ACCESS_FINE_LOCATION
        list += Manifest.permission.ACCESS_COARSE_LOCATION
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list += Manifest.permission.POST_NOTIFICATIONS
        }
        return list
    }

    private fun requestMissingPermissions() {
        val missing = requiredPermissions().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    /**
     * 国产 ROM 默认会在息屏后冻结后台，必须手动允许后台运行（或在电池设置里选"不优化"），
     * 否则锁屏久了扫描会被掐掉。这个按钮直接跳过去。
     */
    private fun openBatterySettings() {
        val direct = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName")
        )
        val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        try {
            startActivity(direct)
        } catch (e: Exception) {
            runCatching { startActivity(fallback) }
        }
    }
}
