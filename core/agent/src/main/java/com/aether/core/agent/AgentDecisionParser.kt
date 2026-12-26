package com.aether.core.agent

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class AgentDecision(
    val thought: String = "",
    val finding: String = "",
    val action: String, // tap, swipe, type, back, home, open_url, web_read, finish
    val x: Int = 0,
    val y: Int = 0,
    val endX: Int = 0,
    val endY: Int = 0,
    val label: String = "",
    val text: String = "",
    val submit: Boolean = false,
    val url: String = "",
    val answer: String = ""
)

object AgentDecisionParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parse(rawOutput: String): AgentDecision? {
        val candidate = extractFirstJsonObject(rawOutput) ?: return null
        return runCatching { json.decodeFromString(AgentDecision.serializer(), candidate) }.getOrNull()
    }

    private fun extractFirstJsonObject(raw: String): String? {
        val start = raw.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until raw.length) {
            val ch = raw[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && inString) {
                escaped = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (ch == '{') depth++
                else if (ch == '}') {
                    depth--
                    if (depth == 0) return raw.substring(start, i + 1)
                }
            }
        }
        return null
    }
}
