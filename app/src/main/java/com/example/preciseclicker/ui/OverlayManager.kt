package com.example.preciseclicker.ui

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.*
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.preciseclicker.core.AppLog
import com.example.preciseclicker.core.RushController
import com.example.preciseclicker.core.TargetSlot
import com.example.preciseclicker.core.TimeSyncEngine
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

class OverlayManager(private val context: Context) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var panelView: ComposeView? = null
    private var crosshairView: ComposeView? = null
    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private var crossParams: WindowManager.LayoutParams? = null
    private var exactCrossX: Float = 0f
    private var exactCrossY: Float = 0f
    private var halfPx: Float = 0f

    fun show() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { showOnMain() }
            return
        }
        showOnMain()
    }

    private fun showOnMain() {
        if (panelView != null || crosshairView != null) {
            hideOnMain()
        }

        val owner = OverlayLifecycleOwner().apply {
            create()
            start()
            resume()
        }
        lifecycleOwner = owner

        val metrics = context.resources.displayMetrics
        halfPx = (56.dp.value * metrics.density) / 2f

        val panelParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 32
            y = 120
        }

        val stateNow = RushController.state.value
        val activePt = if (stateNow.activeSlot == TargetSlot.STEP_1) {
            stateNow.step1.point
        } else {
            stateNow.step2.point
        } ?: stateNow.step1.point

        val maxCrossX = (metrics.widthPixels - halfPx * 2f).coerceAtLeast(0f)
        val maxCrossY = (metrics.heightPixels - halfPx * 2f).coerceAtLeast(0f)
        exactCrossX = ((activePt?.x ?: (metrics.widthPixels / 2f)) - halfPx).coerceIn(0f, maxCrossX)
        exactCrossY = ((activePt?.y ?: (metrics.heightPixels * 0.45f)) - halfPx).coerceIn(0f, maxCrossY)

        val cParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = exactCrossX.roundToInt()
            y = exactCrossY.roundToInt()
        }
        crossParams = cParams

        val pView = ComposeView(context).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent {
                OverlayPanel(
                    onDrag = { dx, dy ->
                        panelParams.x = (panelParams.x + dx).coerceAtLeast(0)
                        panelParams.y = (panelParams.y + dy).coerceAtLeast(0)
                        runCatching { windowManager.updateViewLayout(this, panelParams) }
                    },
                    onSelectSlot = { slot ->
                        RushController.update { it.copy(activeSlot = slot) }
                        moveCrosshairToSlot(slot)
                    },
                    onNudge = { dxPx, dyPx ->
                        nudgeCrosshair(dxPx, dyPx)
                    },
                    onHideOverlay = {
                        RushController.update { it.copy(isOverlayVisible = false, isRunning = false) }
                    }
                )
            }
        }

        val cView = ComposeView(context).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent {
                CrosshairTarget(
                    onMove = { dx, dy ->
                        applyCrosshairDelta(dx, dy)
                    }
                )
            }
        }

        val addedPanel = runCatching {
            windowManager.addView(pView, panelParams)
        }.onFailure {
            AppLog.e("addView panel failed", it)
        }.isSuccess

        val addedCross = if (addedPanel) {
            runCatching {
                windowManager.addView(cView, cParams)
            }.onFailure {
                AppLog.e("addView crosshair failed", it)
            }.isSuccess
        } else {
            false
        }

        if (addedPanel && addedCross) {
            panelView = pView
            crosshairView = cView
            AppLog.i("Overlay shown on main thread")
        } else {
            runCatching { if (addedPanel) windowManager.removeView(pView) }
            runCatching { if (addedCross) windowManager.removeView(cView) }
            owner.destroy()
            lifecycleOwner = null
            crossParams = null
            RushController.update {
                it.copy(
                    isOverlayVisible = false,
                    statusText = "悬浮窗显示失败，请检查悬浮窗权限"
                )
            }
        }
    }

    private fun applyCrosshairDelta(dx: Float, dy: Float) {
        val cView = crosshairView ?: return
        val cParams = crossParams ?: return
        val metrics = context.resources.displayMetrics
        val maxCrossX = (metrics.widthPixels - halfPx * 2f).coerceAtLeast(0f)
        val maxCrossY = (metrics.heightPixels - halfPx * 2f).coerceAtLeast(0f)

        exactCrossX = (exactCrossX + dx).coerceIn(0f, maxCrossX)
        exactCrossY = (exactCrossY + dy).coerceIn(0f, maxCrossY)
        cParams.x = exactCrossX.roundToInt()
        cParams.y = exactCrossY.roundToInt()

        runCatching { windowManager.updateViewLayout(cView, cParams) }
        val centerX = exactCrossX + halfPx
        val centerY = exactCrossY + halfPx
        RushController.setPoint(RushController.state.value.activeSlot, centerX, centerY)
    }

    private fun nudgeCrosshair(dxPx: Float, dyPx: Float) {
        if (RushController.state.value.isCrosshairLocked) return
        applyCrosshairDelta(dxPx, dyPx)
    }

    private fun moveCrosshairToSlot(slot: TargetSlot) {
        val cView = crosshairView ?: return
        val cParams = crossParams ?: return
        val metrics = context.resources.displayMetrics
        val maxCrossX = (metrics.widthPixels - halfPx * 2f).coerceAtLeast(0f)
        val maxCrossY = (metrics.heightPixels - halfPx * 2f).coerceAtLeast(0f)
        val st = RushController.state.value
        val pt = if (slot == TargetSlot.STEP_1) st.step1.point else st.step2.point
        if (pt != null) {
            exactCrossX = (pt.x - halfPx).coerceIn(0f, maxCrossX)
            exactCrossY = (pt.y - halfPx).coerceIn(0f, maxCrossY)
            cParams.x = exactCrossX.roundToInt()
            cParams.y = exactCrossY.roundToInt()
            runCatching { windowManager.updateViewLayout(cView, cParams) }
        }
    }

    fun hide() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { hideOnMain() }
            return
        }
        hideOnMain()
    }

    private fun hideOnMain() {
        panelView?.let { runCatching { windowManager.removeView(it) } }
        crosshairView?.let { runCatching { windowManager.removeView(it) } }
        panelView = null
        crosshairView = null
        crossParams = null
        lifecycleOwner?.destroy()
        lifecycleOwner = null
    }
}

@Composable
private fun OverlayPanel(
    onDrag: (Int, Int) -> Unit,
    onSelectSlot: (TargetSlot) -> Unit,
    onNudge: (Float, Float) -> Unit,
    onHideOverlay: () -> Unit
) {
    val state by RushController.state.collectAsState()
    var remainMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(state.targetEpochMs, state.leadTimeMs) {
        while (true) {
            remainMs = (state.targetEpochMs + state.leadTimeMs) - TimeSyncEngine.nowSyncedMs()
            delay(33L)
        }
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xEC12151C),
        contentColor = Color.White,
        modifier = Modifier
            .widthIn(min = 228.dp, max = 300.dp)
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    onDrag(dragAmount.x.roundToInt(), dragAmount.y.roundToInt())
                }
            }
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "剩 ${remainMs}ms",
                    fontSize = 14.sp,
                    color = if (remainMs <= 3000L && remainMs >= -4000L) Color(0xFF4ADE80) else Color(0xFF93C5FD)
                )
                TextButton(
                    onClick = onHideOverlay,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(24.dp)
                ) {
                    Text("收起", fontSize = 11.sp, color = Color(0xFFCBD5E1))
                }
            }

            Text(state.statusText, fontSize = 11.sp, color = Color(0xFFE2E8F0))

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TargetSlot.entries.forEach { slot ->
                    FilterChip(
                        selected = state.activeSlot == slot,
                        onClick = { onSelectSlot(slot) },
                        label = {
                            Text(if (slot == TargetSlot.STEP_1) "点1" else "点2", fontSize = 11.sp)
                        },
                        modifier = Modifier.height(28.dp)
                    )
                }

                FilterChip(
                    selected = state.isCrosshairLocked,
                    onClick = {
                        RushController.update { it.copy(isCrosshairLocked = !it.isCrosshairLocked) }
                    },
                    label = {
                        Text(if (state.isCrosshairLocked) "已锁" else "解锁", fontSize = 11.sp)
                    },
                    modifier = Modifier.height(28.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(
                    "←" to (-1f to 0f),
                    "→" to (1f to 0f),
                    "↑" to (0f to -1f),
                    "↓" to (0f to 1f)
                ).forEach { (arrow, delta) ->
                    OutlinedButton(
                        onClick = { onNudge(delta.first, delta.second) },
                        enabled = !state.isCrosshairLocked,
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(26.dp)
                    ) {
                        Text(arrow, fontSize = 12.sp)
                    }
                }
            }

            Button(
                onClick = {
                    if (state.isRunning) {
                        RushController.stop("已急停")
                    } else {
                        RushController.start()
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (state.isRunning) Color(0xFFDC2626) else Color(0xFF16A34A)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp),
                contentPadding = PaddingValues(vertical = 2.dp)
            ) {
                Text(if (state.isRunning) "急停" else "开始", fontSize = 13.sp, color = Color.White)
            }
        }
    }
}

@Composable
private fun CrosshairTarget(
    onMove: (Float, Float) -> Unit
) {
    val state by RushController.state.collectAsState()
    val locked = state.isCrosshairLocked
    val pt = if (state.activeSlot == TargetSlot.STEP_1) state.step1.point else state.step2.point

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(56.dp)
            .pointerInput(locked) {
                if (!locked) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        onMove(dragAmount.x, dragAmount.y)
                    }
                }
            }
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .border(
                    width = 2.dp,
                    color = if (locked) Color(0xFF38BDF8) else Color(0xFFFF4D4F),
                    shape = CircleShape
                )
                .background(
                    color = if (locked) Color(0x2238BDF8) else Color(0x33FF4D4F),
                    shape = CircleShape
                )
        )
        Box(
            modifier = Modifier
                .size(6.dp)
                .background(Color.Yellow, CircleShape)
        )
        if (pt != null) {
            Text(
                text = "${pt.x.toInt()},${pt.y.toInt()}",
                fontSize = 9.sp,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .background(Color(0xAA000000), RoundedCornerShape(4.dp))
                    .padding(horizontal = 3.dp)
            )
        }
    }
}

private class OverlayLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    fun create() {
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    fun start() = registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
    fun resume() = registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    fun destroy() {
        registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
    }
}
