package com.example.preciseclicker.core

import android.graphics.PointF

enum class TargetSlot {
    STEP_1,
    STEP_2
}

data class ClickStepConfig(
    val point: PointF? = null,
    val minIntervalMs: Long = 45L,
    val maxIntervalMs: Long = 85L,
    val maxDurationMs: Long = 3500L,
    val jitterPx: Float = 8f
)

data class RushUiState(
    val isServiceConnected: Boolean = false,
    val hasOverlayPermission: Boolean = false,
    val isOverlayVisible: Boolean = false,
    val isCrosshairLocked: Boolean = false,
    val isRunning: Boolean = false,
    val clockOffsetMs: Long = 0L,
    val targetEpochMs: Long = defaultNextSessionEpochMs(10, 0),
    val leadTimeMs: Long = -200L,
    val activeSlot: TargetSlot = TargetSlot.STEP_1,
    val step1: ClickStepConfig = ClickStepConfig(),
    val step2: ClickStepConfig = ClickStepConfig(),
    val statusText: String = "就绪"
)

fun defaultNextSessionEpochMs(hour: Int, minute: Int): Long {
    val now = java.util.Calendar.getInstance()
    val cal = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.HOUR_OF_DAY, hour)
        set(java.util.Calendar.MINUTE, minute)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
        if (timeInMillis <= now.timeInMillis) {
            add(java.util.Calendar.DAY_OF_YEAR, 1)
        }
    }
    return cal.timeInMillis
}
