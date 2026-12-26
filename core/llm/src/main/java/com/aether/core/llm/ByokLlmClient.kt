package com.aether.core.llm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class LlmMessage(
    val role: String, // "system", "user", "assistant"
    val content: String
)

data class LlmResponse(
    val text: String,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val totalTokens: Int = promptTokens + completionTokens
)

interface LlmGateway {
    suspend fun complete(
        config: LlmConfig,
        apiKey: String,
        systemPrompt: String,
        messages: List<LlmMessage>
    ): LlmResponse
}

/**
 * Zero-dependency BYOK multi-provider LLM client (Gemini, DeepSeek, OpenRouter, Anthropic).
 * Includes automatic backoff retry for transient 429/503 responses.
 */
class ByokLlmClient(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 45_000
) : LlmGateway {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun complete(
        config: LlmConfig,
        apiKey: String,
        systemPrompt: String,
        messages: List<LlmMessage>
    ): LlmResponse = withContext(Dispatchers.IO) {
        require(apiKey.isNotBlank()) { "BYOK API anahtarı boş. Ayarlardan anahtarını ekle." }

        var lastError: Throwable? = null
        val delays = longArrayOf(800L, 1800L)

        for (attempt in 0..2) {
            try {
                return@withContext when (config.provider) {
                    LlmProvider.GEMINI -> callGemini(config, apiKey, systemPrompt, messages)
                    LlmProvider.DEEPSEEK -> callOpenAiCompatible(
                        url = config.baseUrl.ifBlank { "https://api.deepseek.com/chat/completions" },
                        model = config.model.ifBlank { "deepseek-chat" },
                        apiKey = apiKey,
                        systemPrompt = systemPrompt,
                        messages = messages
                    )
                    LlmProvider.OPENROUTER -> callOpenAiCompatible(
                        url = config.baseUrl.ifBlank { "https://openrouter.ai/api/v1/chat/completions" },
                        model = config.model.ifBlank { "google/gemini-2.0-flash-exp:free" },
                        apiKey = apiKey,
                        systemPrompt = systemPrompt,
                        messages = messages,
                        extraHeaders = mapOf(
                            "HTTP-Referer" to "https://github.com/nameknow/aether-agent",
                            "X-Title" to "Aether Agent"
                        )
                    )
                    LlmProvider.ANTHROPIC -> callAnthropic(config, apiKey, systemPrompt, messages)
                }
            } catch (e: RetryableHttpException) {
                lastError = e
                if (attempt < delays.size) {
                    delay(delays[attempt])
                }
            }
        }
        throw lastError ?: IllegalStateException("LLM isteği başarısız oldu.")
    }

    private fun callGemini(
        config: LlmConfig,
        apiKey: String,
        systemPrompt: String,
        messages: List<LlmMessage>
    ): LlmResponse {
        val model = config.model.ifBlank { "gemini-2.5-flash" }
        val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"

        val body = buildJsonObject {
            if (systemPrompt.isNotBlank()) {
                put("systemInstruction", buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", systemPrompt) })
                    })
                })
            }
            put("contents", buildJsonArray {
                messages.forEach { msg ->
                    add(buildJsonObject {
                        put("role", if (msg.role == "assistant") "model" else "user")
                        put("parts", buildJsonArray {
                            add(buildJsonObject { put("text", msg.content) })
                        })
                    })
                }
            })
            put("generationConfig", buildJsonObject {
                put("temperature", 0.2)
                put("maxOutputTokens", 1024)
            })
        }

        val raw = postJson(endpoint, body.toString(), emptyMap())
        val root = json.parseToJsonElement(raw).jsonObject
        val text = root["candidates"]?.jsonArray
            ?.firstOrNull()?.jsonObject
            ?.get("content")?.jsonObject
            ?.get("parts")?.jsonArray
            ?.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }
            ?.joinToString("")
            .orEmpty()

        val usage = root["usageMetadata"]?.jsonObject
        val promptTok = usage?.get("promptTokenCount")?.jsonPrimitive?.intOrNull ?: 0
        val outTok = usage?.get("candidatesTokenCount")?.jsonPrimitive?.intOrNull ?: 0
        val totalTok = usage?.get("totalTokenCount")?.jsonPrimitive?.intOrNull ?: (promptTok + outTok)
        return LlmResponse(text = text, promptTokens = promptTok, completionTokens = outTok, totalTokens = totalTok)
    }

    private fun callOpenAiCompatible(
        url: String,
        model: String,
        apiKey: String,
        systemPrompt: String,
        messages: List<LlmMessage>,
        extraHeaders: Map<String, String> = emptyMap()
    ): LlmResponse {
        val body = buildJsonObject {
            put("model", model)
            put("temperature", 0.2)
            put("max_tokens", 1024)
            put("messages", buildJsonArray {
                if (systemPrompt.isNotBlank()) {
                    add(buildJsonObject {
                        put("role", "system")
                        put("content", systemPrompt)
                    })
                }
                messages.forEach { msg ->
                    add(buildJsonObject {
                        put("role", msg.role)
                        put("content", msg.content)
                    })
                }
            })
        }

        val headers = LinkedHashMap<String, String>().apply {
            put("Authorization", "Bearer $apiKey")
            putAll(extraHeaders)
        }
        val raw = postJson(url, body.toString(), headers)
        val root = json.parseToJsonElement(raw).jsonObject
        val text = root["choices"]?.jsonArray
            ?.firstOrNull()?.jsonObject
            ?.get("message")?.jsonObject
            ?.get("content")?.jsonPrimitive?.contentOrNull
            .orEmpty()
        val usage = root["usage"]?.jsonObject
        val promptTok = usage?.get("prompt_tokens")?.jsonPrimitive?.intOrNull ?: 0
        val outTok = usage?.get("completion_tokens")?.jsonPrimitive?.intOrNull ?: 0
        val totalTok = usage?.get("total_tokens")?.jsonPrimitive?.intOrNull ?: (promptTok + outTok)
        return LlmResponse(text = text, promptTokens = promptTok, completionTokens = outTok, totalTokens = totalTok)
    }

    private fun callAnthropic(
        config: LlmConfig,
        apiKey: String,
        systemPrompt: String,
        messages: List<LlmMessage>
    ): LlmResponse {
        val model = config.model.ifBlank { "claude-sonnet-4-20250514" }
        val body = buildJsonObject {
            put("model", model)
            put("max_tokens", 1024)
            if (systemPrompt.isNotBlank()) put("system", systemPrompt)
            put("messages", buildJsonArray {
                messages.forEach { msg ->
                    add(buildJsonObject {
                        put("role", if (msg.role == "assistant") "assistant" else "user")
                        put("content", msg.content)
                    })
                }
            })
        }
        val headers = mapOf(
            "x-api-key" to apiKey,
            "anthropic-version" to "2023-06-01"
        )
        val raw = postJson("https://api.anthropic.com/v1/messages", body.toString(), headers)
        val root = json.parseToJsonElement(raw).jsonObject
        val text = root["content"]?.jsonArray
            ?.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }
            ?.joinToString("")
            .orEmpty()
        val usage = root["usage"]?.jsonObject
        val inTok = usage?.get("input_tokens")?.jsonPrimitive?.intOrNull ?: 0
        val outTok = usage?.get("output_tokens")?.jsonPrimitive?.intOrNull ?: 0
        return LlmResponse(text = text, promptTokens = inTok, completionTokens = outTok, totalTokens = inTok + outTok)
    }

    private fun postJson(endpoint: String, payload: String, headers: Map<String, String>): String {
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val responseText = stream?.let {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { br -> br.readText() }
            }.orEmpty()

            if (code == 429 || code == 503 || code == 502) {
                throw RetryableHttpException("Geçici API hatası ($code): ${responseText.take(180)}")
            }
            if (code !in 200..299) {
                throw IllegalStateException("LLM API hatası ($code): ${responseText.take(220)}")
            }
            return responseText
        } finally {
            conn.disconnect()
        }
    }

    private class RetryableHttpException(message: String) : RuntimeException(message)
}
