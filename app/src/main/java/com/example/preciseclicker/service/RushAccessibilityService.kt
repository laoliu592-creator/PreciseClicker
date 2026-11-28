package com.example.preciseclicker.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import com.example.preciseclicker.core.AppLog
import com.example.preciseclicker.core.ClickStepConfig
import com.example.preciseclicker.core.RushController
import com.example.preciseclicker.core.TimeSyncEngine
import com.example.preciseclicker.ui.OverlayManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.ThreadLocalRandom
import kotlin.coroutines.resume

class RushAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var rushJob: Job? = null
    private var overlayManager: OverlayManager? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        overlayManager = OverlayManager(this)
        AppLog.i("RushAccessibilityService connected")
        RushController.update { it.copy(isServiceConnected = true, statusText = "无障碍已连接") }

        serviceScope.launch {
            var lastRunning = false
            RushController.state.collectLatest { state ->
                withContext(Dispatchers.Main) {
                    if (state.isOverlayVisible) {
                        overlayManager?.show()
                    } else {
                        overlayManager?.hide()
                    }
                }

                if (state.isRunning && !lastRunning) {
                    startRushLoop()
                } else if (!state.isRunning && lastRunning) {
                    rushJob?.cancel()
                    rushJob = null
                }
                lastRunning = state.isRunning
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() {
        AppLog.w("RushAccessibilityService interrupted")
        RushController.stop("服务被中断")
    }

    override fun onDestroy() {
        rushJob?.cancel()
        serviceScope.launch(Dispatchers.Main) {
            overlayManager?.hide()
        }
        serviceScope.cancel()
        instance = null
        AppLog.i("RushAccessibilityService destroyed")
        RushController.update { it.copy(isServiceConnected = false, isRunning = false) }
        super.onDestroy()
    }

    private fun startRushLoop() {
        rushJob?.cancel()
        rushJob = serviceScope.launch {
            val snapshot = RushController.state.value
            val steps = listOfNotNull(
                snapshot.step1.point?.let { "点1" to snapshot.step1 },
                snapshot.step2.point?.let { "点2" to snapshot.step2 }
            )
            if (steps.isEmpty()) {
                AppLog.w("No target point configured before start")
                RushController.stop("请先拖动准星记录坐标")
                return@launch
            }

            AppLog.i("Waiting for target=${snapshot.targetEpochMs}, lead=${snapshot.leadTimeMs}")
            RushController.update { it.copy(statusText = "准点等待中...") }
            TimeSyncEngine.awaitTrigger(
                targetEpochMs = snapshot.targetEpochMs,
                leadTimeMs = snapshot.leadTimeMs,
                isActive = { RushController.state.value.isRunning }
            )

            if (!RushController.state.value.isRunning) return@launch

            for ((label, cfg) in steps) {
                if (!RushController.state.value.isRunning) break
                AppLog.i("Executing $label burst")
                RushController.update { it.copy(statusText = "$label 连点中...") }
                runStepBurst(cfg)
            }

            if (RushController.state.value.isRunning) {
                AppLog.i("Rush burst finished")
                RushController.stop("本轮连点完成")
            }
        }
    }

    private suspend fun runStepBurst(cfg: ClickStepConfig) {
        val pt = cfg.point ?: return
        val startElapsed = SystemClock.elapsedRealtime()
        val random = ThreadLocalRandom.current()

        while (RushController.state.value.isRunning) {
            if (SystemClock.elapsedRealtime() - startElapsed > cfg.maxDurationMs) break

            val dx = random.nextDouble(-cfg.jitterPx.toDouble(), cfg.jitterPx.toDouble()).toFloat()
            val dy = random.nextDouble(-cfg.jitterPx.toDouble(), cfg.jitterPx.toDouble()).toFloat()
            val x = (pt.x + dx).coerceAtLeast(1f)
            val y = (pt.y + dy).coerceAtLeast(1f)
            val pressMs = random.nextLong(18L, 42L)

            dispatchTapSuspend(x, y, pressMs)

            val interval = random.nextLong(cfg.minIntervalMs, cfg.maxIntervalMs)
            SystemClock.sleep(interval)
        }
    }

    private suspend fun dispatchTapSuspend(x: Float, y: Float, durationMs: Long): Boolean =
        suspendCancellableCoroutine { cont ->
            val path = Path().apply { moveTo(x, y) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()

            val dispatched = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null
            )
            if (!dispatched && cont.isActive) {
                cont.resume(false)
            }
        }

    companion object {
        @Volatile var instance: RushAccessibilityService? = null
            private set
    }
}
