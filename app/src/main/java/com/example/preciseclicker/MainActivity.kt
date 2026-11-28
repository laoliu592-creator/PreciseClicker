package com.example.preciseclicker

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.preciseclicker.core.AppLog
import com.example.preciseclicker.core.RushController
import com.example.preciseclicker.core.TimeSyncEngine
import com.example.preciseclicker.ui.CoordinateInputDialog
import com.example.preciseclicker.ui.OverlayManager
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private lateinit var overlayManager: OverlayManager
    private val accessibilityConnectedState = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        AppLog.init(applicationContext)
        installCrashLogger()
        super.onCreate(savedInstanceState)
        overlayManager = OverlayManager(applicationContext)
        AppLog.i("MainActivity created")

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
        AppLog.i("MainActivity resumed")
    }

    override fun onDestroy() {
        if (isFinishing) {
            overlayManager.hide()
            AppLog.i("MainActivity finishing and hiding overlay")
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
            runCatching { overlayManager.show() }
                .onFailure { AppLog.e("syncOverlayWithState show failed", it) }
        } else {
            runCatching { overlayManager.hide() }
                .onFailure { AppLog.e("syncOverlayWithState hide failed", it) }
        }
    }

    private fun openOverlayPermission() {
        runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        }.onFailure { AppLog.e("openOverlayPermission failed", it) }
    }

    private fun openAccessibilitySettings() {
        runCatching {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        }.onFailure { AppLog.e("openAccessibilitySettings failed", it) }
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

    private fun installCrashLogger() {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            AppLog.recordUncaughtCrash(thread.name, throwable)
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
    var showCoordDialog by remember { mutableStateOf(false) }

    if (showCoordDialog) {
        CoordinateInputDialog(
            initialSlot = state.activeSlot,
            onDismiss = { showCoordDialog = false },
            onApplied = { slot, xVal, yVal ->
                RushController.update {
                    it.copy(
                        activeSlot = slot,
                        statusText = "已设${if (slot.name == "STEP_1") "点1" else "点2"}: (${xVal.toInt()}, ${yVal.toInt()})"
                    )
                }
                if (RushController.state.value.isOverlayVisible && Settings.canDrawOverlays(context)) {
                    runCatching { overlayManager.show() }
                        .onFailure { err -> AppLog.e("refresh overlay after coord input failed", err) }
                }
            }
        )
    }

    LaunchedEffect(state.isOverlayVisible, state.hasOverlayPermission) {
        if (state.isOverlayVisible && Settings.canDrawOverlays(context)) {
            runCatching { overlayManager.show() }
                .onFailure { AppLog.e("LaunchedEffect overlayManager.show failed", it) }
        } else if (!state.isOverlayVisible) {
            runCatching { overlayManager.hide() }
                .onFailure { AppLog.e("LaunchedEffect overlayManager.hide failed", it) }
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
                        AppLog.i("Syncing time")
                        RushController.update { it.copy(statusText = "正在校时...") }
                        val res = runCatching { TimeSyncEngine.syncTime() }.getOrElse { Result.failure(it) }
                        if (res.isFailure) {
                            val errMsg = res.exceptionOrNull()?.message ?: "网络异常"
                            AppLog.e("Sync time failed: $errMsg", res.exceptionOrNull())
                            RushController.update {
                                it.copy(statusText = "校时失败: $errMsg")
                            }
                        } else {
                            AppLog.i("Sync time success")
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
                        AppLog.i("Selected slot $label -> ${targetInput}")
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
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "点1: $p1Text | 点2: $p2Text",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            OutlinedButton(
                onClick = { showCoordDialog = true },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text("填坐标", maxLines = 1)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = {
                    RushController.update { it.copy(step2 = it.step2.copy(point = null)) }
                    AppLog.i("Cleared step2")
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("清空点2")
            }

            Button(
                onClick = {
                    AppLog.i("Save & show overlay clicked")
                    val canOverlay = Settings.canDrawOverlays(context)
                    if (!canOverlay) {
                        AppLog.w("Overlay permission not granted")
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
                        AppLog.w("Invalid targetInput=$targetInput or leadTimeInput=$leadTimeInput")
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
                    runCatching {
                        overlayManager.show()
                        AppLog.i("overlayManager.show() finished")
                    }.onFailure {
                        AppLog.e("overlayManager.show() threw", it)
                        RushController.update { st ->
                            st.copy(isOverlayVisible = false, statusText = "显示异常: ${it.message}")
                        }
                    }
                },
                modifier = Modifier.weight(2f)
            ) {
                Text("保存并显示悬浮窗")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("运行与崩溃日志:", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        val textToCopy = AppLog.entries.joinToString("\n")
                        cm?.setPrimaryClip(ClipData.newPlainText("PreciseClickerLog", textToCopy))
                    }
                ) {
                    Text("复制")
                }
                TextButton(
                    onClick = { AppLog.clear() }
                ) {
                    Text("清空")
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 160.dp, max = 280.dp)
                .background(Color(0xFF0F172A))
                .padding(8.dp)
        ) {
            val logScroll = rememberScrollState()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(logScroll),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                AppLog.entries.forEach { line ->
                    Text(
                        text = line,
                        color = when {
                            line.contains("[E]") || line.contains("CRASH") || line.contains("Exception") -> Color(0xFFF87171)
                            line.contains("[W]") -> Color(0xFFFBBF24)
                            else -> Color(0xFFE2E8F0)
                        },
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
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
