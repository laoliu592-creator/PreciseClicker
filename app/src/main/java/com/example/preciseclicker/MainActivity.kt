package com.example.preciseclicker

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.preciseclicker.core.RushController
import com.example.preciseclicker.core.TimeSyncEngine
import com.example.preciseclicker.ui.OverlayManager
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private lateinit var overlayManager: OverlayManager
    private val accessibilityConnectedState = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        installCrashLogger(applicationContext)
        super.onCreate(savedInstanceState)
        overlayManager = OverlayManager(applicationContext)

        setContent {
            MaterialTheme {
                MainScreen(
                    overlayManager = overlayManager,
                    accessibilityConnected = accessibilityConnectedState.value,
                    onRequestOverlayPermission = { openOverlayPermission() },
                    onRequestAccessibilityPermission = { openAccessibilitySettings() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionState()
        syncOverlayWithState()
    }

    override fun onDestroy() {
        if (isFinishing) {
            overlayManager.hide()
        }
        super.onDestroy()
    }

    private fun refreshPermissionState() {
        val canOverlay = Settings.canDrawOverlays(this)
        val serviceEnabled = isAccessibilityServiceEnabled(this)
        accessibilityConnectedState.value = serviceEnabled
        RushController.update {
            it.copy(hasOverlayPermission = canOverlay)
        }
    }

    private fun syncOverlayWithState() {
        val state = RushController.state.value
        if (state.isOverlayVisible && Settings.canDrawOverlays(this)) {
            overlayManager.show()
        } else {
            overlayManager.hide()
        }
    }

    private fun openOverlayPermission() {
        runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        }
    }

    private fun openAccessibilitySettings() {
        runCatching {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        }
    }

    private fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabledServices.split(':').any {
            it.equals("${context.packageName}/.service.ClickAccessibilityService", ignoreCase = true) ||
                it.contains(context.packageName, ignoreCase = true)
        }
    }

    private fun installCrashLogger(context: Context) {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val report = buildString {
                    appendLine("time=${System.currentTimeMillis()}")
                    appendLine("thread=${thread.name}")
                    appendLine(throwable.stackTraceToString())
                }
                File(context.filesDir, "crash.txt").writeText(report)
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (downloadsDir != null && (downloadsDir.exists() || downloadsDir.mkdirs())) {
                    File(downloadsDir, "preciseclicker_crash.txt").writeText(report)
                }
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }
}

@Composable
private fun MainScreen(
    overlayManager: OverlayManager,
    accessibilityConnected: Boolean,
    onRequestOverlayPermission: () -> Unit,
    onRequestAccessibilityPermission: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by RushController.state.collectAsState()
    val scope = rememberCoroutineScope()

    val formatter = remember {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())
    }

    var targetInput by remember {
        mutableStateOf(formatter.format(Date(state.targetEpochMs.takeIf { it > 0L } ?: (System.currentTimeMillis() + 120_000L))))
    }
    var leadTimeInput by remember {
        mutableStateOf(state.leadTimeMs.toString())
    }

    LaunchedEffect(state.isOverlayVisible, state.hasOverlayPermission) {
        if (state.isOverlayVisible && Settings.canDrawOverlays(context)) {
            overlayManager.show()
        } else if (!state.isOverlayVisible) {
            overlayManager.hide()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val canOverlay = Settings.canDrawOverlays(context)
                RushController.update { it.copy(hasOverlayPermission = canOverlay) }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("状态: ${state.statusText}", style = MaterialTheme.typography.titleMedium)

        Text(
            text = "悬浮窗: ${if (state.hasOverlayPermission) "已授权" else "未授权"} | 无障碍: ${if (accessibilityConnected) "已连接" else "未连接"}",
            style = MaterialTheme.typography.bodyMedium
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onRequestOverlayPermission,
                modifier = Modifier.weight(1f)
            ) {
                Text("悬浮窗权限", maxLines = 1)
            }
            Button(
                onClick = onRequestAccessibilityPermission,
                modifier = Modifier.weight(1f)
            ) {
                Text("无障碍设置", maxLines = 1)
            }
            Button(
                onClick = {
                    scope.launch {
                        RushController.update { it.copy(statusText = "正在校时...") }
                        val res = TimeSyncEngine.syncTime()
                        if (res.isFailure) {
                            RushController.update {
                                it.copy(statusText = "校时失败: ${res.exceptionOrNull()?.message ?: "网络异常"}")
                            }
                        }
                    }
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("校准时间", maxLines = 1)
            }
        }

        Text("快捷整点场次:", style = MaterialTheme.typography.bodyMedium)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("10:00:00.000" to "10:00", "14:00:00.000" to "14:00", "20:00:00.000" to "20:00").forEach { (hms, label) ->
                OutlinedButton(
                    onClick = {
                        val nextEpoch = computeNextSlotEpochMs(hms)
                        targetInput = formatter.format(Date(nextEpoch))
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(label)
                }
            }
        }

        OutlinedTextField(
            value = targetInput,
            onValueChange = { targetInput = it },
            label = { Text("目标时间 (yyyy-MM-dd HH:mm:ss.SSS)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = leadTimeInput,
            onValueChange = { leadTimeInput = it },
            label = { Text("提前量 ms (如 -200)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        val p1Text = state.step1.point?.let { "(${it.x.toInt()}, ${it.y.toInt()})" } ?: "未设置"
        val p2Text = state.step2.point?.let { "(${it.x.toInt()}, ${it.y.toInt()})" } ?: "未设置"
        Text("点1: $p1Text | 点2: $p2Text", style = MaterialTheme.typography.bodyMedium)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = {
                    RushController.update { it.copy(step2 = it.step2.copy(point = null)) }
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("清空点2")
            }

            Button(
                onClick = {
                    val canOverlay = Settings.canDrawOverlays(context)
                    if (!canOverlay) {
                        RushController.update {
                            it.copy(hasOverlayPermission = false, statusText = "请先授权悬浮窗权限")
                        }
                        onRequestOverlayPermission()
                        return@Button
                    }

                    val parsedEpoch = runCatching {
                        formatter.parse(targetInput.trim())?.time
                    }.getOrNull()

                    val parsedLead = leadTimeInput.trim().toLongOrNull()

                    if (parsedEpoch == null || parsedLead == null) {
                        RushController.update { it.copy(statusText = "时间或提前量格式无效") }
                        return@Button
                    }

                    RushController.update {
                        it.copy(
                            hasOverlayPermission = true,
                            targetEpochMs = parsedEpoch,
                            leadTimeMs = parsedLead,
                            isOverlayVisible = true,
                            statusText = "已保存，悬浮窗已显示"
                        )
                    }
                    overlayManager.show()
                },
                modifier = Modifier.weight(2f)
            ) {
                Text("保存并显示悬浮窗")
            }
        }
    }
}

private fun computeNextSlotEpochMs(hmsWithMillis: String): Long {
    val now = System.currentTimeMillis()
    val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
    val fullFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())
    val todayPrefix = dayFmt.format(Date(now))
    val todayTarget = runCatching { fullFmt.parse("$todayPrefix $hmsWithMillis")?.time }.getOrNull()
    return if (todayTarget != null && todayTarget > now) {
        todayTarget
    } else {
        todayTarget?.plus(86_400_000L) ?: (now + 120_000L)
    }
}
