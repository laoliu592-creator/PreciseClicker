package com.example.preciseclicker.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.preciseclicker.core.AppLog
import com.example.preciseclicker.core.RushController
import com.example.preciseclicker.core.TargetSlot

@Composable
fun CoordinateInputDialog(
    initialSlot: TargetSlot,
    onDismiss: () -> Unit,
    onApplied: (TargetSlot, Float, Float) -> Unit
) {
    val state by RushController.state.collectAsState()
    var selectedSlot by remember { mutableStateOf(initialSlot) }

    val currentPt = if (selectedSlot == TargetSlot.STEP_1) state.step1.point else state.step2.point
    var xText by remember(selectedSlot, currentPt) {
        mutableStateOf(currentPt?.x?.toInt()?.toString() ?: "")
    }
    var yText by remember(selectedSlot, currentPt) {
        mutableStateOf(currentPt?.y?.toInt()?.toString() ?: "")
    }
    var rawPasteText by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    fun applyParsedPair(raw: String) {
        val matches = Regex("""-?\d+(?:\.\d+)?""").findAll(raw).map { it.value }.toList()
        if (matches.size >= 2) {
            xText = matches[0].toFloatOrNull()?.toInt()?.toString() ?: matches[0]
            yText = matches[1].toFloatOrNull()?.toInt()?.toString() ?: matches[1]
            errorMsg = null
        } else {
            errorMsg = "未识别出两个坐标数字，例如 540, 972"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("手动录入坐标") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TargetSlot.entries.forEach { slot ->
                        FilterChip(
                            selected = selectedSlot == slot,
                            onClick = {
                                selectedSlot = slot
                                errorMsg = null
                            },
                            label = {
                                Text(if (slot == TargetSlot.STEP_1) "点 1" else "点 2")
                            }
                        )
                    }
                }

                OutlinedTextField(
                    value = rawPasteText,
                    onValueChange = {
                        rawPasteText = it
                        if (it.contains(",") || it.contains("，") || it.contains(" ")) {
                            applyParsedPair(it)
                        }
                    },
                    label = { Text("快捷填入（如 540,972）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = xText,
                        onValueChange = {
                            xText = it
                            errorMsg = null
                        },
                        label = { Text("X 坐标") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = yText,
                        onValueChange = {
                            yText = it
                            errorMsg = null
                        },
                        label = { Text("Y 坐标") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (errorMsg != null) {
                    Text(
                        text = errorMsg!!,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val xVal = xText.trim().toFloatOrNull()
                    val yVal = yText.trim().toFloatOrNull()
                    if (xVal == null || yVal == null || xVal < 0f || yVal < 0f) {
                        errorMsg = "请输入有效的非负 X、Y 坐标"
                        return@Button
                    }
                    RushController.setPoint(selectedSlot, xVal, yVal)
                    AppLog.i("Manual point set slot=$selectedSlot x=$xVal y=$yVal")
                    onApplied(selectedSlot, xVal, yVal)
                    onDismiss()
                }
            ) {
                Text("应用")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
