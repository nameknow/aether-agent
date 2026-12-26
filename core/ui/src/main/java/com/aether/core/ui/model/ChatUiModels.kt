package com.aether.core.ui.model

enum class ChatRole {
    USER,
    ASSISTANT,
    SYSTEM
}

enum class StepStatus {
    RUNNING,
    DONE,
    RECOVERED,
    BLOCKED
}

data class AgentStepLog(
    val stepNumber: Int,
    val title: String,
    val detail: String = "",
    val status: StepStatus = StepStatus.DONE,
    val durationMs: Long = 0L,
    val tokensUsed: Int = 0
)

data class ChatMessage(
    val id: String,
    val role: ChatRole,
    val content: String,
    val steps: List<AgentStepLog> = emptyList(),
    val timestampMs: Long = System.currentTimeMillis(),
    val totalTokens: Int = 0
)
