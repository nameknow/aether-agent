package com.aether.agent.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aether.agent.data.SecureVault
import com.aether.agent.service.AetherAccessibilityService
import com.aether.core.llm.LlmConfig
import com.aether.core.llm.LlmProvider
import com.aether.core.ui.model.AgentStepLog
import com.aether.core.ui.model.ChatMessage
import com.aether.core.ui.model.ChatRole
import com.aether.core.ui.model.StepStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class MainUiState(
    val messages: List<ChatMessage> = emptyList(),
    val input: String = "",
    val isRunning: Boolean = false,
    val llmConfig: LlmConfig = LlmConfig(),
    val hasActiveKey: Boolean = false,
    val showSettings: Boolean = false
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val vault = SecureVault(application)

    private val _uiState = MutableStateFlow(
        MainUiState(
            llmConfig = vault.loadConfig(),
            hasActiveKey = vault.hasApiKey(vault.loadConfig().provider)
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    val isAccessibilityConnected: StateFlow<Boolean> = AetherAccessibilityService.isConnected

    fun onInputChange(value: String) {
        _uiState.update { it.copy(input = value) }
    }

    fun openSettings() {
        _uiState.update { it.copy(showSettings = true) }
    }

    fun closeSettings() {
        _uiState.update { it.copy(showSettings = false) }
    }

    fun getKeyFor(provider: LlmProvider): String = vault.getApiKey(provider)

    fun saveSettings(config: LlmConfig, apiKey: String) {
        vault.saveConfig(config)
        vault.saveApiKey(config.provider, apiKey)
        _uiState.update {
            it.copy(
                llmConfig = config,
                hasActiveKey = vault.hasApiKey(config.provider)
            )
        }
    }

    fun newChat() {
        _uiState.update { it.copy(messages = emptyList(), isRunning = false) }
    }

    fun stopExecution() {
        _uiState.update { it.copy(isRunning = false) }
    }

    fun sendPrompt(overridePrompt: String? = null) {
        val text = (overridePrompt ?: _uiState.value.input).trim()
        if (text.isEmpty() || _uiState.value.isRunning) return

        val userMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            role = ChatRole.USER,
            content = text
        )

        _uiState.update {
            it.copy(
                messages = it.messages + userMsg,
                input = if (overridePrompt == null) "" else it.input,
                isRunning = true
            )
        }

        viewModelScope.launch {
            val start = System.currentTimeMillis()
            val service = AetherAccessibilityService.instance
            val pruned = service?.refreshSnapshot(force = true)
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)

            val steps = listOf(
                AgentStepLog(
                    stepNumber = 1,
                    title = if (pruned != null) "Canlı ekran ağacı okundu" else "Erişilebilirlik servisi bekleniyor",
                    detail = if (pruned != null) {
                        "${pruned.snapshot.packageName} • ${pruned.snapshot.elements.size} öğe (~${pruned.estimatedTokens} token) • ${pruned.deltaSummary}"
                    } else {
                        "Ayarlar > Erişilebilirlik Motoru'nu açarak <30ms canlı algıyı etkinleştirebilirsin."
                    },
                    status = if (pruned != null) StepStatus.DONE else StepStatus.RECOVERED,
                    durationMs = elapsed,
                    tokensUsed = 0
                )
            )

            val replyText = buildString {
                if (pruned != null) {
                    append("Faz 1 yerel algı motoru aktif. Anlık ekranda ")
                    append(pruned.snapshot.elements.size)
                    append(" etkileşimli/anlamlı öğe ")
                    append(elapsed)
                    append("ms içinde ayrıştırıldı (~")
                    append(pruned.estimatedTokens)
                    append(" token).\n\n")
                } else {
                    append("Görev alındı: \"$text\". ")
                }
                if (!_uiState.value.hasActiveKey) {
                    append("Sağ üstteki Ayarlar menüsünden BYOK anahtarını (Gemini/DeepSeek/OpenRouter) eklediğinde Faz 2 LLM ajan döngüsüyle otonom yürütmeye hazır olacaksın.")
                } else {
                    append("BYOK kasan hazır (${_uiState.value.llmConfig.provider.name} / ${_uiState.value.llmConfig.model}). Faz 2'de çoklu LLM döngüsü ve Akıllı Web Okuyucu bağlanacak.")
                }
            }

            val assistantMsg = ChatMessage(
                id = UUID.randomUUID().toString(),
                role = ChatRole.ASSISTANT,
                content = replyText,
                steps = steps,
                totalTokens = 0
            )

            _uiState.update {
                it.copy(
                    messages = it.messages + assistantMsg,
                    isRunning = false
                )
            }
        }
    }
}
