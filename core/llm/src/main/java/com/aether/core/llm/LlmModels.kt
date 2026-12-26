package com.aether.core.llm

import kotlinx.serialization.Serializable

@Serializable
enum class LlmProvider {
    GEMINI,
    DEEPSEEK,
    OPENROUTER,
    ANTHROPIC
}

@Serializable
data class LlmConfig(
    val provider: LlmProvider = LlmProvider.GEMINI,
    val model: String = "gemini-2.5-flash",
    val baseUrl: String = ""
)
