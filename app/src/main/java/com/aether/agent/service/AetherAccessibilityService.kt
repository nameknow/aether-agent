package com.aether.agent.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.aether.core.action.ActionResult
import com.aether.core.action.AgentAction
import com.aether.core.perception.DeltaUiPruner
import com.aether.core.perception.PrunedScreen
import com.aether.core.perception.ScreenSnapshot
import com.aether.core.perception.UiBounds
import com.aether.core.perception.UiElement
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Tier-1 Zero-Latency Perception & Native Action Engine.
 * Streams pruned UI trees in <30ms without spawning slow shell dumps.
 */
class AetherAccessibilityService : AccessibilityService() {

    private var lastCapturedMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
        refreshSnapshot(force = true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val now = System.currentTimeMillis()
        if (now - lastCapturedMs < MIN_CAPTURE_INTERVAL_MS) return
        refreshSnapshot(force = false)
    }

    override fun onInterrupt() {
        // Keep service state ready for next event
    }

    override fun onUnbind(intent: Intent?): Boolean {
        _isConnected.value = false
        instance = null
        return super.onUnbind(intent)
    }

    fun refreshSnapshot(force: Boolean = true): PrunedScreen? {
        val root = rootInActiveWindow ?: return null
        val now = System.currentTimeMillis()
        if (!force && now - lastCapturedMs < MIN_CAPTURE_INTERVAL_MS) return _latestScreen.value
        lastCapturedMs = now

        val pkg = root.packageName?.toString().orEmpty()
        val raw = ArrayList<UiElement>(64)
        collectNodes(root, raw, depth = 0)
        val pruned = DeltaUiPruner.prune(
            packageName = pkg,
            activityName = "",
            rawElements = raw,
            previous = _latestScreen.value?.snapshot,
            timestampMs = now
        )
        _latestScreen.value = pruned
        return pruned
    }

    suspend fun executeAction(action: AgentAction): ActionResult {
        return when (action) {
            is AgentAction.Tap -> dispatchTap(action.x.toFloat(), action.y.toFloat())
            is AgentAction.Swipe -> dispatchSwipe(
                action.startX.toFloat(),
                action.startY.toFloat(),
                action.endX.toFloat(),
                action.endY.toFloat(),
                action.durationMs
            )
            is AgentAction.TypeText -> typeIntoFocused(action.text)
            AgentAction.Back -> ActionResult(performGlobalAction(GLOBAL_ACTION_BACK), "Geri basıldı")
            AgentAction.Home -> ActionResult(performGlobalAction(GLOBAL_ACTION_HOME), "Ana ekrana dönüldü")
            is AgentAction.OpenUrl -> openUrl(action.url)
        }
    }

    private suspend fun dispatchTap(x: Float, y: Float): ActionResult =
        suspendCancellableCoroutine { cont ->
            val path = Path().apply { moveTo(x, y) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, 65L)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val started = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(ActionResult(true, "Dokunuldu ($x, $y)"))
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(ActionResult(false, "Dokunma iptal edildi"))
                    }
                },
                null
            )
            if (!started && cont.isActive) {
                cont.resume(ActionResult(false, "Gesture başlatılamadı"))
            }
        }

    private suspend fun dispatchSwipe(
        sx: Float,
        sy: Float,
        ex: Float,
        ey: Float,
        durationMs: Long
    ): ActionResult = suspendCancellableCoroutine { cont ->
        val path = Path().apply {
            moveTo(sx, sy)
            lineTo(ex, ey)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(100L, 1200L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val started = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(ActionResult(true, "Kaydırıldı"))
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(ActionResult(false, "Kaydırma iptal edildi"))
                }
            },
            null
        )
        if (!started && cont.isActive) {
            cont.resume(ActionResult(false, "Kaydırma başlatılamadı"))
        }
    }

    private fun typeIntoFocused(text: String): ActionResult {
        val focused = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: return ActionResult(false, "Odaklanmış metin kutusu bulunamadı")
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return ActionResult(ok, if (ok) "Metin girildi" else "Metin girilemedi")
    }

    private fun openUrl(url: String): ActionResult {
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            ActionResult(true, "URL açıldı: $url")
        }.getOrElse {
            ActionResult(false, "URL açılamadı: ${it.message}")
        }
    }

    private fun collectNodes(node: AccessibilityNodeInfo?, out: MutableList<UiElement>, depth: Int) {
        if (node == null || depth > MAX_TREE_DEPTH || out.size >= MAX_RAW_NODES) return
        if (node.isVisibleToUser) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            out.add(
                UiElement(
                    id = out.size,
                    text = node.text?.toString().orEmpty(),
                    contentDesc = node.contentDescription?.toString().orEmpty(),
                    role = node.className?.toString().orEmpty(),
                    clickable = node.isClickable,
                    editable = node.isEditable,
                    scrollable = node.isScrollable,
                    bounds = UiBounds(rect.left, rect.top, rect.right, rect.bottom)
                )
            )
        }
        for (i in 0 until node.childCount) {
            collectNodes(node.getChild(i), out, depth + 1)
        }
    }

    companion object {
        private const val MIN_CAPTURE_INTERVAL_MS = 180L
        private const val MAX_TREE_DEPTH = 24
        private const val MAX_RAW_NODES = 180

        @Volatile
        var instance: AetherAccessibilityService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _latestScreen = MutableStateFlow<PrunedScreen?>(null)
        val latestScreen: StateFlow<PrunedScreen?> = _latestScreen.asStateFlow()

        fun latestSnapshot(): ScreenSnapshot? = _latestScreen.value?.snapshot
    }
}
