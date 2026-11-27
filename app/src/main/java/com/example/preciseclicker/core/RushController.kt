package com.example.preciseclicker.core

import android.graphics.PointF
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

object RushController {
    private val _state = MutableStateFlow(RushUiState())
    val state: StateFlow<RushUiState> = _state.asStateFlow()

    fun update(transform: (RushUiState) -> RushUiState) {
        _state.update(transform)
    }

    fun setPoint(slot: TargetSlot, x: Float, y: Float) {
        _state.update { cur ->
            val pt = PointF(x.coerceAtLeast(1f), y.coerceAtLeast(1f))
            when (slot) {
                TargetSlot.STEP_1 -> cur.copy(step1 = cur.step1.copy(point = pt))
                TargetSlot.STEP_2 -> cur.copy(step2 = cur.step2.copy(point = pt))
            }
        }
    }

    fun clearPoint(slot: TargetSlot) {
        _state.update { cur ->
            when (slot) {
                TargetSlot.STEP_1 -> cur.copy(step1 = cur.step1.copy(point = null))
                TargetSlot.STEP_2 -> cur.copy(step2 = cur.step2.copy(point = null))
            }
        }
    }

    fun start() {
        _state.update { it.copy(isRunning = true, statusText = "待命中...") }
    }

    fun stop(reason: String = "已急停") {
        _state.update { it.copy(isRunning = false, statusText = reason) }
    }
}
