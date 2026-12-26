package com.aether.core.agent

/**
 * Anti-hallucination Working Memory (Scratchpad).
 * Keeps the agent grounded across multi-step scrolling/web tasks without
 * feeding bloated historical XML dumps into the LLM context window.
 */
data class WorkingMemory(
    val goal: String,
    val verifiedFindings: List<String> = emptyList(),
    val failedActionKeys: Set<String> = emptySet(),
    val recentScreenHashes: List<String> = emptyList(),
    val stepCount: Int = 0
) {
    fun recordFinding(fact: String): WorkingMemory {
        val trimmed = fact.trim()
        if (trimmed.isEmpty() || trimmed in verifiedFindings) return this
        return copy(verifiedFindings = verifiedFindings + trimmed)
    }

    fun blacklistAction(actionKey: String): WorkingMemory =
        copy(failedActionKeys = failedActionKeys + actionKey)

    fun isActionBlacklisted(actionKey: String): Boolean =
        actionKey in failedActionKeys

    fun recordScreen(screenHash: String): WorkingMemory {
        val updated = (recentScreenHashes + screenHash).takeLast(MAX_HASH_HISTORY)
        return copy(recentScreenHashes = updated, stepCount = stepCount + 1)
    }

    /**
     * Returns true if the last [threshold] consecutive screen hashes are identical,
     * indicating the agent is stuck in a loop or clicking a non-responsive target.
     */
    fun isStuckInLoop(threshold: Int = 3): Boolean {
        if (recentScreenHashes.size < threshold) return false
        val tail = recentScreenHashes.takeLast(threshold)
        return tail.all { it == tail.first() }
    }

    companion object {
        private const val MAX_HASH_HISTORY = 6
    }
}
