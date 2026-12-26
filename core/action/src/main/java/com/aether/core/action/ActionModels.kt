package com.aether.core.action

import kotlinx.serialization.Serializable

@Serializable
sealed interface AgentAction {
    @Serializable
    data class Tap(val x: Int, val y: Int, val label: String = "") : AgentAction

    @Serializable
    data class Swipe(
        val startX: Int,
        val startY: Int,
        val endX: Int,
        val endY: Int,
        val durationMs: Long = 280L
    ) : AgentAction

    @Serializable
    data class TypeText(val text: String, val submit: Boolean = false) : AgentAction

    @Serializable
    data object Back : AgentAction

    @Serializable
    data object Home : AgentAction

    @Serializable
    data class OpenUrl(val url: String) : AgentAction
}

@Serializable
data class ActionResult(
    val success: Boolean,
    val message: String = "",
    val redirectedToUnexpectedApp: Boolean = false
)
