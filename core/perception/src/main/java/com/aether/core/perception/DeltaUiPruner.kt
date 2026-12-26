package com.aether.core.perception

import java.security.MessageDigest

data class PrunedScreen(
    val snapshot: ScreenSnapshot,
    val compactPrompt: String,
    val deltaSummary: String,
    val estimatedTokens: Int
)

/**
 * Strips invisible, zero-area, duplicate, and ad-wrapper UI nodes before sending
 * screen state to the LLM, keeping prompt size compact (<500 tokens), preserving
 * active browser URLs, and producing a deterministic screenHash for anti-loop detection.
 */
object DeltaUiPruner {

    private val AD_KEYWORDS = listOf(
        "sponsored", "reklam", "adchoices", "doubleclick", "googlesyndication"
    )

    fun prune(
        packageName: String,
        activityName: String,
        rawElements: List<UiElement>,
        previous: ScreenSnapshot? = null,
        currentUrl: String = "",
        timestampMs: Long = System.currentTimeMillis(),
        maxElements: Int = 60
    ): PrunedScreen {
        val seenKeys = LinkedHashSet<String>()
        val filtered = ArrayList<UiElement>(maxElements)

        for (el in rawElements) {
            if (filtered.size >= maxElements) break
            if (!isVisibleAndMeaningful(el)) continue
            if (isLikelyAd(el)) continue

            val dedupKey = "${el.text.trim()}|${el.contentDesc.trim()}|${el.bounds.centerX / 16},${el.bounds.centerY / 16}"
            if (!seenKeys.add(dedupKey)) continue

            filtered.add(el.copy(id = filtered.size + 1))
        }

        val screenHash = computeScreenHash(packageName, currentUrl, filtered)
        val snapshot = ScreenSnapshot(
            packageName = packageName,
            activityName = activityName,
            currentUrl = currentUrl,
            screenHash = screenHash,
            elements = filtered,
            timestampMs = timestampMs
        )

        val compactPrompt = buildCompactPrompt(snapshot)
        val deltaSummary = buildDeltaSummary(previous, snapshot)
        val estimatedTokens = (compactPrompt.length / 4).coerceAtLeast(1)

        return PrunedScreen(
            snapshot = snapshot,
            compactPrompt = compactPrompt,
            deltaSummary = deltaSummary,
            estimatedTokens = estimatedTokens
        )
    }

    private fun isVisibleAndMeaningful(el: UiElement): Boolean {
        val width = el.bounds.right - el.bounds.left
        val height = el.bounds.bottom - el.bounds.top
        if (width <= 2 || height <= 2) return false
        val hasLabel = el.text.isNotBlank() || el.contentDesc.isNotBlank()
        val isInteractive = el.clickable || el.editable || el.scrollable
        return hasLabel || isInteractive
    }

    private fun isLikelyAd(el: UiElement): Boolean {
        val combined = "${el.text} ${el.contentDesc}".lowercase()
        return AD_KEYWORDS.any { combined.contains(it) }
    }

    private fun computeScreenHash(packageName: String, currentUrl: String, elements: List<UiElement>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(packageName.toByteArray())
        digest.update(currentUrl.toByteArray())
        for (el in elements.take(30)) {
            val sig = "|${el.text.take(32)}:${el.contentDesc.take(24)}:${el.clickable}:${el.bounds.centerX / 32},${el.bounds.centerY / 32}"
            digest.update(sig.toByteArray())
        }
        return digest.digest().take(8).joinToString("") { "%02x".format(it) }
    }

    private fun buildCompactPrompt(snapshot: ScreenSnapshot): String {
        val sb = StringBuilder()
        sb.append("APP: ").append(snapshot.packageName)
        if (snapshot.activityName.isNotBlank()) {
            sb.append(" (").append(snapshot.activityName.substringAfterLast('.')).append(")")
        }
        sb.append(" [hash=").append(snapshot.screenHash).append("]\n")
        if (snapshot.currentUrl.isNotBlank()) {
            sb.append("CURRENT_URL: ").append(snapshot.currentUrl).append("\n")
        }
        for (el in snapshot.elements) {
            val label = when {
                el.text.isNotBlank() -> el.text.replace("\n", " ").take(64)
                el.contentDesc.isNotBlank() -> el.contentDesc.replace("\n", " ").take(64)
                else -> el.role.substringAfterLast('.').ifBlank { "Node" }
            }
            val flags = buildString {
                if (el.clickable) append("C")
                if (el.editable) append("E")
                if (el.scrollable) append("S")
            }
            sb.append("[")
                .append(el.id)
                .append("] ")
                .append(label)
                .append(" (")
                .append(el.bounds.centerX)
                .append(",")
                .append(el.bounds.centerY)
                .append(")")
            if (flags.isNotEmpty()) sb.append(" ").append(flags)
            sb.append("\n")
        }
        return sb.toString().trimEnd()
    }

    private fun buildDeltaSummary(previous: ScreenSnapshot?, current: ScreenSnapshot): String {
        if (previous == null) return "INITIAL_SCREEN (${current.elements.size} öğe)"
        if (previous.packageName != current.packageName) {
            return "APP_CHANGED: ${previous.packageName} -> ${current.packageName}"
        }
        if (previous.currentUrl != current.currentUrl && current.currentUrl.isNotBlank()) {
            return "URL_CHANGED: ${current.currentUrl}"
        }
        if (previous.screenHash == current.screenHash) {
            return "NO_CHANGE"
        }
        val prevLabels = previous.elements.map { it.text.ifBlank { it.contentDesc } }.filter { it.isNotBlank() }.toSet()
        val currLabels = current.elements.map { it.text.ifBlank { it.contentDesc } }.filter { it.isNotBlank() }.toSet()
        val added = (currLabels - prevLabels).take(5)
        val removed = (prevLabels - currLabels).take(5)
        return buildString {
            append("CHANGED (+${added.size}/-${removed.size})")
            if (added.isNotEmpty()) append(" Yeni: ${added.joinToString(", ")}")
        }
    }
}
