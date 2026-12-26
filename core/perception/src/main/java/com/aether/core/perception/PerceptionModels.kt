package com.aether.core.perception

import kotlinx.serialization.Serializable

@Serializable
data class UiBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
}

@Serializable
data class UiElement(
    val id: Int,
    val text: String = "",
    val contentDesc: String = "",
    val role: String = "",
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val bounds: UiBounds
)

@Serializable
data class ScreenSnapshot(
    val packageName: String,
    val activityName: String = "",
    val currentUrl: String = "",
    val screenHash: String,
    val elements: List<UiElement>,
    val timestampMs: Long
)
