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
 * Streams pruned UI trees in <30ms AND extracts the active browser URL
 * so site-scoped tasks ("bu sitede en popüler mangayı aç") work in 2 steps with 0 ad clicks.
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
        val pkg = root.packageName?.toString().orEmpty()
        // Ignore our own overlay/app window when capturing the underlying target app if possible
        val now = System.currentTimeMillis()
        if (!force && now - lastCapturedMs < MIN_CAPTURE_INTERVAL_MS) return _latestScreen.value
        lastCapturedMs = now

        val raw = ArrayList<UiElement>(64)
        val urlHolder = arrayOf("")
        collectNodes(root, raw, urlHolder, depth = 0)
        val detectedUrl = normalizeDetectedUrl(urlHolder[0])

        val pruned = DeltaUiPruner.prune(
            packageName = pkg,
            activityName = "",
            rawElements = raw,
            previous = _latestScreen.value?.snapshot,
            currentUrl = detectedUrl,
            timestampMs = now
        )
        _latestScreen.value = pruned
        if (pkg != packageName) {
            _lastExternalScreen.value = pruned
        }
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
            val safeUrl = if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            ActionResult(true, "URL açıldı: $safeUrl")
        }.getOrElse {
            ActionResult(false, "URL açılamadı: ${it.message}")
        }
    }

    private fun collectNodes(
        node: AccessibilityNodeInfo?,
        out: MutableList<UiElement>,
        urlHolder: Array<String>,
        depth: Int
    ) {
        if (node == null || depth > MAX_TREE_DEPTH || out.size >= MAX_RAW_NODES) return
        if (node.isVisibleToUser) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val text = node.text?.toString().orEmpty()
            val resId = node.viewIdResourceName.orEmpty().lowercase()

            if (urlHolder[0].isEmpty() && text.isNotBlank()) {
                val isUrlBar = URL_BAR_ID_HINTS.any { resId.contains(it) } ||
                    (rect.top < 360 && looksLikeDomainOrUrl(text))
                if (isUrlBar && looksLikeDomainOrUrl(text)) {
                    urlHolder[0] = text.trim()
                }
            }

            out.add(
                UiElement(
                    id = out.size,
                    text = text,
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
            collectNodes(node.getChild(i), out, urlHolder, depth + 1)
        }
    }

    private fun looksLikeDomainOrUrl(text: String): Boolean {
        val t = text.trim().lowercase()
        if (t.contains(" ") || t.length < 4) return false
        if (t.startsWith("http://") || t.startsWith("https://")) return true
        return DOMAIN_REGEX.matches(t)
    }

    private fun normalizeDetectedUrl(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return ""
        return if (t.startsWith("http://") || t.startsWith("https://")) t else "https://$t"
    }

    companion object {
        private const val MIN_CAPTURE_INTERVAL_MS = 180L
        private const val MAX_TREE_DEPTH = 24
        private const val MAX_RAW_NODES = 180
        private val URL_BAR_ID_HINTS = listOf("url_bar", "location_bar", "omnibox", "address_bar", "url_field")
        private val DOMAIN_REGEX = Regex("^[a-z0-9.-]+\\.[a-z]{2,}(/.*)?$")

        @Volatile
        var instance: AetherAccessibilityService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _latestScreen = MutableStateFlow<PrunedScreen?>(null)
        val latestScreen: StateFlow<PrunedScreen?> = _latestScreen.asStateFlow()

        private val _lastExternalScreen = MutableStateFlow<PrunedScreen?>(null)
        val lastExternalScreen: StateFlow<PrunedScreen?> = _lastExternalScreen.asStateFlow()

        fun latestSnapshot(): ScreenSnapshot? =
            (_lastExternalScreen.value ?: _latestScreen.value)?.snapshot
    }
}
