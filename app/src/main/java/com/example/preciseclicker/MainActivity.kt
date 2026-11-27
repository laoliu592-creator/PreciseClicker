package com.example.preciseclicker

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.example.preciseclicker.core.*
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val timeFormatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refreshPermissions()

        setContent {
            val state by RushController.state.collectAsState()
            var targetText by remember(state.targetEpochMs) {
                mutableStateOf(timeFormatter.format(Date(state.targetEpochMs)))
            }
            var leadText by remember(state.leadTimeMs) {
                mutableStateOf(state.leadTimeMs.toString())
            }

            MaterialTheme {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("状态：${state.statusText}", style = MaterialTheme.typography.titleMedium)
                    Text("悬浮窗：${if (state.hasOverlayPermission) "已授权" else "未授权"} | 无障碍：${if (state.isServiceConnected) "已连接" else "未开启"}")

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            if (!Settings.canDrawOverlays(this@MainActivity)) {
                                startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:$packageName")
                                    )
                                )
                            }
                        }) { Text("悬浮窗权限") }

                        Button(onClick = {
                            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }) { Text("无障碍设置") }

                        Button(onClick = {
                            lifecycleScope.launch {
                                TimeSyncEngine.syncViaHttpDate()
                            }
                        }) { Text("校准时间") }
                    }

                    Text("快捷整点场次：")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(10, 14, 20).forEach { hour ->
                            OutlinedButton(onClick = {
                                val epoch = defaultNextSessionEpochMs(hour, 0)
                                targetText = timeFormatter.format(Date(epoch))
                                RushController.update { it.copy(targetEpochMs = epoch) }
                            }) {
                                Text("${hour}:00")
                            }
                        }
                    }

                    OutlinedTextField(
                        value = targetText,
                        onValueChange = { targetText = it },
                        label = { Text("目标时间 (yyyy-MM-dd HH:mm:ss.SSS)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = leadText,
                        onValueChange = { leadText = it },
                        label = { Text("提前量 ms（如 -200）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Text(
                        "点1：${state.step1.point?.let { "(${it.x.toInt()}, ${it.y.toInt()})" } ?: "未设置"}  |  " +
                            "点2：${state.step2.point?.let { "(${it.x.toInt()}, ${it.y.toInt()})" } ?: "未设置"}"
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { RushController.clearPoint(TargetSlot.STEP_2) }) {
                            Text("清空点2")
                        }
                        Button(
                            onClick = {
                                val parsed = runCatching { timeFormatter.parse(targetText)?.time }.getOrNull()
                                val lead = leadText.toLongOrNull() ?: -200L
                                if (parsed != null) {
                                    RushController.update {
                                        it.copy(
                                            targetEpochMs = parsed,
                                            leadTimeMs = lead,
                                            isOverlayVisible = true,
                                            statusText = "悬浮窗已就绪"
                                        )
                                    }
                                    lifecycleScope.launch {
                                        PrefsStore.saveConfig(this@MainActivity, RushController.state.value)
                                    }
                                } else {
                                    RushController.update { it.copy(statusText = "时间格式无效") }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("保存并显示悬浮窗")
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
    }

    private fun refreshPermissions() {
        RushController.update {
            it.copy(hasOverlayPermission = Settings.canDrawOverlays(this))
        }
    }
}
