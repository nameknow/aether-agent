package com.aether.agent.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aether.agent.data.LocalCrashLogger
import com.aether.agent.data.RoutineRepository
import com.aether.agent.data.SecureVault
import com.aether.agent.service.AetherAccessibilityService
import com.aether.agent.service.SkydiveHudService
import com.aether.core.action.ActionResult
import com.aether.core.action.AgentAction
import com.aether.core.agent.AetherAgentLoop
import com.aether.core.agent.DeviceController
import com.aether.core.agent.RoutineEngine
import com.aether.core.llm.ByokLlmClient
import com.aether.core.llm.LlmConfig
import com.aether.core.llm.LlmProvider
import com.aether.core.perception.PrunedScreen
import com.aether.core.plugins.BoardBounds
import com.aether.core.plugins.BoardSide
import com.aether.core.plugins.ChessBoardMapper
import com.aether.core.plugins.ChessCoachPlugin
import com.aether.core.plugins.StockfishUciEngine
import com.aether.core.ui.model.AgentStepLog
import com.aether.core.ui.model.ChatMessage
import com.aether.core.ui.model.ChatRole
import com.aether.core.ui.model.StepStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class PendingConfirmation(
    val action: AgentAction,
    val reason: String
)

data class MainUiState(
    val messages: List<ChatMessage> = emptyList(),
    val input: String = "",
    val isRunning: Boolean = false,
    val isListening: Boolean = false,
    val llmConfig: LlmConfig = LlmConfig(),
    val hasActiveKey: Boolean = false,
    val showSettings: Boolean = false,
    val pendingConfirmation: PendingConfirmation? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val vault = SecureVault(application)
    private val routineRepo = RoutineRepository(application)
    private val chessPlugin = ChessCoachPlugin()
    private val llmClient = ByokLlmClient()
    private var activeJob: Job? = null
    private var confirmationGate: CompletableDeferred<Boolean>? = null

    private val _uiState = MutableStateFlow(
        MainUiState(
            llmConfig = vault.loadConfig(),
            hasActiveKey = vault.hasApiKey(vault.loadConfig().provider)
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    val isAccessibilityConnected: StateFlow<Boolean> = AetherAccessibilityService.isConnected

    init {
        SkydiveHudService.onKillSwitchPressed = { stopExecution() }
    }

    fun onInputChange(value: String) {
        _uiState.update { it.copy(input = value) }
    }

    fun setListening(listening: Boolean) {
        _uiState.update { it.copy(isListening = listening) }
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

    fun resolveConfirmation(approved: Boolean) {
        confirmationGate?.complete(approved)
        confirmationGate = null
        _uiState.update { it.copy(pendingConfirmation = null) }
    }

    fun newChat() {
        stopExecution()
        _uiState.update { it.copy(messages = emptyList()) }
    }

    fun stopExecution() {
        activeJob?.cancel()
        activeJob = null
        confirmationGate?.complete(false)
        confirmationGate = null
        SkydiveHudService.stop(getApplication())
        _uiState.update { it.copy(isRunning = false, pendingConfirmation = null) }
    }

    fun sendPrompt(overridePrompt: String? = null) {
        val text = (overridePrompt ?: _uiState.value.input).trim()
        if (text.isEmpty() || _uiState.value.isRunning) return

        val userMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            role = ChatRole.USER,
            content = text
        )
        val assistantMsgId = UUID.randomUUID().toString()
        val placeholderAssistant = ChatMessage(
            id = assistantMsgId,
            role = ChatRole.ASSISTANT,
            content = "Çalışıyor...",
            steps = emptyList()
        )

        _uiState.update {
            it.copy(
                messages = it.messages + userMsg + placeholderAssistant,
                input = if (overridePrompt == null) "" else it.input,
                isRunning = true
            )
        }

        val controller = buildDeviceController()

        // 1. Check 0-Token Learned Routines first
        val matchedRoutine = RoutineEngine.findMatch(text, routineRepo.loadAll())
        if (matchedRoutine != null) {
            SkydiveHudService.startIfPermitted(getApplication())
            activeJob = viewModelScope.launch {
                val start = System.currentTimeMillis()
                try {
                    val res = RoutineEngine.replay(matchedRoutine, controller)
                    val step = AgentStepLog(
                        stepNumber = 1,
                        title = "0-Token Rutin: ${res.routineName}",
                        detail = res.message,
                        status = if (res.blockedByGuard) StepStatus.BLOCKED else StepStatus.DONE,
                        durationMs = System.currentTimeMillis() - start,
                        tokensUsed = 0
                    )
                    updateAssistantMessage(assistantMsgId, res.message, listOf(step), totalTokens = 0)
                } finally {
                    SkydiveHudService.stop(getApplication())
                    _uiState.update { it.copy(isRunning = false, pendingConfirmation = null) }
                }
            }
            return
        }

        // 2. Check 0-Token Local Stockfish 19 Chess Coach Plugin
        val currentPkg = AetherAccessibilityService.latestSnapshot()?.packageName.orEmpty()
        if (chessPlugin.canHandle(text, currentPkg)) {
            activeJob = viewModelScope.launch {
                handleLocalChessCoach(assistantMsgId)
            }
            return
        }

        // 3. Autonomous Anti-Hallucination BYOK Agent Loop
        val config = _uiState.value.llmConfig
        val apiKey = vault.getApiKey(config.provider)

        if (apiKey.isBlank()) {
            updateAssistantMessage(
                id = assistantMsgId,
                content = "Önce sağ üstteki Ayarlar menüsünden ${config.provider.name} BYOK API anahtarını eklemen gerekiyor. Anahtarın cihazında Android Keystore AES-256 ile saklanır.",
                steps = emptyList(),
                totalTokens = 0
            )
            _uiState.update { it.copy(isRunning = false) }
            return
        }

        SkydiveHudService.startIfPermitted(getApplication())
        val agentLoop = AetherAgentLoop(llm = llmClient, controller = controller)

        activeJob = viewModelScope.launch {
            val liveSteps = ArrayList<AgentStepLog>()
            try {
                val result = agentLoop.run(
                    goal = text,
                    config = config,
                    apiKey = apiKey
                ) { trace ->
                    val uiStep = AgentStepLog(
                        stepNumber = trace.stepNumber,
                        title = trace.title,
                        detail = trace.detail,
                        status = when {
                            trace.blocked -> StepStatus.BLOCKED
                            trace.recovered -> StepStatus.RECOVERED
                            else -> StepStatus.DONE
                        },
                        durationMs = trace.durationMs,
                        tokensUsed = trace.tokensUsed
                    )
                    liveSteps.add(uiStep)
                    updateAssistantMessage(
                        id = assistantMsgId,
                        content = "Adım ${trace.stepNumber}: ${trace.title}...",
                        steps = liveSteps.toList(),
                        totalTokens = liveSteps.sumOf { it.tokensUsed }
                    )
                }

                updateAssistantMessage(
                    id = assistantMsgId,
                    content = result.finalAnswer,
                    steps = liveSteps.toList(),
                    totalTokens = result.totalTokens
                )
            } catch (e: Exception) {
                LocalCrashLogger.logError(getApplication(), "AgentLoop", e)
                updateAssistantMessage(
                    id = assistantMsgId,
                    content = "Görev durduruldu: ${e.message ?: "İptal edildi"}",
                    steps = liveSteps.toList(),
                    totalTokens = liveSteps.sumOf { it.tokensUsed }
                )
            } finally {
                SkydiveHudService.stop(getApplication())
                _uiState.update { it.copy(isRunning = false, pendingConfirmation = null) }
            }
        }
    }

    private suspend fun handleLocalChessCoach(assistantMsgId: String) {
        val start = System.currentTimeMillis()
        val app = getApplication<Application>()
        val stockfishPath = "${app.applicationInfo.nativeLibraryDir}/libstockfish.so"
        val engine = StockfishUciEngine(stockfishPath)

        if (!engine.isAvailable()) {
            val step = AgentStepLog(
                stepNumber = 1,
                title = "Stockfish 19 yerel binary bekleniyor",
                detail = "CI şablonundaki ARM64 Stockfish paketleme adımı etkinleştirildiğinde 0 tokenla anında çalışır.",
                status = StepStatus.RECOVERED,
                durationMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
                tokensUsed = 0
            )
            updateAssistantMessage(
                id = assistantMsgId,
                content = "Satranç Koçu hazır, ancak `libstockfish.so` native ikilisi bu APK paketine henüz dahil edilmemiş. `docs/ci-workflow-template.yml` içindeki Stockfish indirme adımını açıp yeniden derlediğinde 0 tokenla anında hamle oku çizecek.",
                steps = listOf(step),
                totalTokens = 0
            )
            _uiState.update { it.copy(isRunning = false) }
            return
        }

        val startFen = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
        val result = engine.findBestMove(startFen, moveTimeMs = 250)
        val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)

        if (result != null) {
            SkydiveHudService.startIfPermitted(app)
            val dm = app.resources.displayMetrics
            val boardSize = dm.widthPixels
            val topY = (dm.heightPixels - boardSize) / 2
            val arrow = ChessBoardMapper.mapUciToPixels(
                result.bestMoveUci,
                BoardBounds(0, topY, boardSize, topY + boardSize),
                BoardSide.WHITE
            )
            if (arrow != null) {
                SkydiveHudService.instance?.showArrow(
                    arrow.fromX, arrow.fromY, arrow.toX, arrow.toY,
                    "Stockfish: ${result.bestMoveUci} (${result.evaluationLabel})"
                )
            }
            val step = AgentStepLog(
                stepNumber = 1,
                title = "Stockfish 19 (Derinlik ${result.depth})",
                detail = "Önerilen hamle: ${result.bestMoveUci} • Değerlendirme: ${result.evaluationLabel}",
                status = StepStatus.DONE,
                durationMs = elapsed,
                tokensUsed = 0
            )
            updateAssistantMessage(
                id = assistantMsgId,
                content = "En iyi hamle: **${result.bestMoveUci}** (${result.evaluationLabel}, 0 token, ${elapsed}ms). HUD açıksa ok doğrudan tahta üzerine çizildi.",
                steps = listOf(step),
                totalTokens = 0
            )
        } else {
            updateAssistantMessage(
                id = assistantMsgId,
                content = "Stockfish motoru yanıt veremedi.",
                steps = emptyList(),
                totalTokens = 0
            )
        }
        _uiState.update { it.copy(isRunning = false) }
    }

    private fun buildDeviceController() = object : DeviceController {
        override suspend fun captureScreen(): PrunedScreen? =
            AetherAccessibilityService.instance?.refreshSnapshot(force = true)

        override suspend fun execute(action: AgentAction): ActionResult {
            val svc = AetherAccessibilityService.instance
                ?: return ActionResult(false, "Erişilebilirlik servisi aktif değil")
            return svc.executeAction(action)
        }

        override fun showVisualTarget(x: Int, y: Int, statusText: String) {
            SkydiveHudService.instance?.highlightTap(x, y, statusText)
        }

        override fun updateHudStatus(statusText: String) {
            SkydiveHudService.instance?.showStatus(statusText)
        }

        override suspend fun requestUserConfirmation(action: AgentAction, reason: String): Boolean {
            val gate = CompletableDeferred<Boolean>()
            confirmationGate = gate
            _uiState.update { it.copy(pendingConfirmation = PendingConfirmation(action, reason)) }
            return gate.await()
        }
    }

    private fun updateAssistantMessage(
        id: String,
        content: String,
        steps: List<AgentStepLog>,
        totalTokens: Int
    ) {
        _uiState.update { state ->
            state.copy(
                messages = state.messages.map { msg ->
                    if (msg.id == id) msg.copy(content = content, steps = steps, totalTokens = totalTokens)
                    else msg
                }
            )
        }
    }
}
