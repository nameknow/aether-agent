package com.aether.agent.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.aether.agent.runtime.AetherRuntime
import com.aether.agent.runtime.PendingConfirmation
import com.aether.agent.service.AetherAccessibilityService
import com.aether.core.llm.LlmConfig
import com.aether.core.llm.LlmProvider
import com.aether.core.ui.model.ChatMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class MainUiState(
    val messages: List<ChatMessage> = emptyList(),
    val input: String = "",
    val isRunning: Boolean = false,
    val isListening: Boolean = false,
    val llmConfig: LlmConfig = LlmConfig(),
    val hasActiveKey: Boolean = false,
    val showSettings: Boolean = false,
    val pendingConfirmation: PendingConfirmation? = null,
    val isOverlayActive: Boolean = false
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    init {
        AetherRuntime.init(application)
    }

    private val _localState = MutableStateFlow(MainUiState())
    val runtimeState = AetherRuntime.state
    val localState: StateFlow<MainUiState> = _localState.asStateFlow()
    val isAccessibilityConnected: StateFlow<Boolean> = AetherAccessibilityService.isConnected

    fun onInputChange(value: String) {
        _localState.update { it.copy(input = value) }
    }

    fun setListening(listening: Boolean) {
        _localState.update { it.copy(isListening = listening) }
    }

    fun openSettings() {
        _localState.update { it.copy(showSettings = true) }
    }

    fun closeSettings() {
        _localState.update { it.copy(showSettings = false) }
    }

    fun getKeyFor(provider: LlmProvider): String = AetherRuntime.getKeyFor(provider)

    fun saveSettings(config: LlmConfig, apiKey: String) {
        AetherRuntime.saveSettings(config, apiKey)
    }

    fun resolveConfirmation(approved: Boolean) {
        AetherRuntime.resolveConfirmation(approved)
    }

    fun newChat() {
        AetherRuntime.newChat()
    }

    fun stopExecution() {
        AetherRuntime.stopExecution()
    }

    fun sendPrompt(overridePrompt: String? = null) {
        val text = (overridePrompt ?: _localState.value.input).trim()
        if (text.isEmpty()) return
        if (overridePrompt == null) {
            _localState.update { it.copy(input = "") }
        }
        AetherRuntime.sendPrompt(text)
    }
}
