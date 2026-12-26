package com.aether.agent.runtime

import android.content.Context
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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

data class AetherRuntimeState(
    val messages: List<ChatMessage> = emptyList(),
    val isRunning: Boolean = false,
    val llmConfig: LlmConfig = LlmConfig(),
    val hasActiveKey: Boolean = false,
    val pendingConfirmation: PendingConfirmation? = null,
    val isOverlayActive: Boolean = false,
    val lastAssistantSummary: String = ""
)

/**
 * Shared singleton runtime bridging MainActivity and the Gemini-style FloatingAssistantService
 * so chat history, running agent jobs, and ActionGuard confirmations stay 100% synchronized.
 */
object AetherRuntime {

    private lateinit var appContext: Context
    private lateinit var vault: SecureVault
    private lateinit var routineRepo: RoutineRepository
    private val chessPlugin = ChessCoachPlugin()
    private val llmClient = ByokLlmClient()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var activeJob: Job? = null
    private var confirmationGate: CompletableDeferred<Boolean>? = null

    private val _state = MutableStateFlow(AetherRuntimeState())
    val state: StateFlow<AetherRuntimeState> = _state.asStateFlow()

    fun init(context: Context) {
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
        vault = SecureVault(appContext)
        routineRepo = RoutineRepository(appContext)
        val cfg = vault.loadConfig()
        _state.update {
            it.copy(
                llmConfig = cfg,
                hasActiveKey = vault.hasApiKey(cfg.provider)
            )
        }
        SkydiveHudService.onKillSwitchPressed = { stopExecution() }
    }

    fun setOverlayActive(active: Boolean) {
        _state.update { it.copy(isOverlayActive = active) }
    }

    fun getKeyFor(provider: LlmProvider): String = vault.getApiKey(provider)

    fun saveSettings(config: LlmConfig, apiKey: String) {
        vault.saveConfig(config)
        vault.saveApiKey(config.provider, apiKey)
        _state.update {
            it.copy(
                llmConfig = config,
                hasActiveKey = vault.hasApiKey(config.provider)
            )
        }
    }

    fun resolveConfirmation(approved: Boolean) {
        confirmationGate?.complete(approved)
        confirmationGate = null
        _state.update { it.copy(pendingConfirmation = null) }
    }

    fun newChat() {
        stopExecution()
        _state.update { it.copy(messages = emptyList(), lastAssistantSummary = "") }
    }

    fun stopExecution() {
        activeJob?.cancel()
        activeJob = null
        confirmationGate?.complete(false)
        confirmationGate = null
        SkydiveHudService.stop(appContext)
        _state.update { it.copy(isRunning = false, pendingConfirmation = null) }
    }

    fun sendPrompt(promptText: String) {
        val text = promptText.trim()
        if (text.isEmpty() || _state.value.isRunning) return

        val userMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            role = ChatRole.USER,
            content = text
        )
        val assistantMsgId = UUID.randomUUID().toString()
        val placeholder = ChatMessage(
            id = assistantMsgId,
            role = ChatRole.ASSISTANT,
            content = "Bir saniye..."
        )

        _state.update {
            it.copy(
                messages = it.messages + userMsg + placeholder,
                isRunning = true,
                lastAssistantSummary = "Bir saniye..."
            )
        }

        val controller = buildDeviceController()

        // 1. 0-Token Learned Routines
        val matchedRoutine = RoutineEngine.findMatch(text, routineRepo.loadAll())
        if (matchedRoutine != null) {
            SkydiveHudService.startIfPermitted(appContext)
            activeJob = scope.launch {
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
                    updateAssistant(assistantMsgId, res.message, listOf(step), 0)
                } finally {
                    SkydiveHudService.stop(appContext)
                    _state.update { it.copy(isRunning = false, pendingConfirmation = null) }
                }
            }
            return
        }

        // 2. 0-Token Chess Coach / Autoplay Plugin (Stockfish 19 + Built-In Fallback)
        val currentPkg = AetherAccessibilityService.latestSnapshot()?.packageName.orEmpty()
        if (chessPlugin.canHandle(text, currentPkg)) {
            activeJob = scope.launch {
                handleChess(assistantMsgId, text)
            }
            return
        }

        // 3. Autonomous Anti-Hallucination BYOK Agent Loop
        val config = _state.value.llmConfig
        val apiKey = vault.getApiKey(config.provider)
        if (apiKey.isBlank()) {
            updateAssistant(
                assistantMsgId,
                "Önce Ayarlar'dan ${config.provider.name} BYOK API anahtarını eklemen gerekiyor.",
                emptyList(),
                0
            )
            _state.update { it.copy(isRunning = false) }
            return
        }

        SkydiveHudService.startIfPermitted(appContext)
        val agentLoop = AetherAgentLoop(llm = llmClient, controller = controller)

        activeJob = scope.launch {
            val liveSteps = ArrayList<AgentStepLog>()
            try {
                val result = agentLoop.run(goal = text, config = config, apiKey = apiKey) { trace ->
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
                    updateAssistant(
                        assistantMsgId,
                        "Adım ${trace.stepNumber}: ${trace.title}...",
                        liveSteps.toList(),
                        liveSteps.sumOf { it.tokensUsed }
                    )
                }
                updateAssistant(assistantMsgId, result.finalAnswer, liveSteps.toList(), result.totalTokens)
            } catch (e: Exception) {
                LocalCrashLogger.logError(appContext, "AetherRuntime", e)
                updateAssistant(
                    assistantMsgId,
                    "Görev durduruldu: ${e.message ?: "İptal edildi"}",
                    liveSteps.toList(),
                    liveSteps.sumOf { it.tokensUsed }
                )
            } finally {
                SkydiveHudService.stop(appContext)
                _state.update { it.copy(isRunning = false, pendingConfirmation = null) }
            }
        }
    }

    private suspend fun handleChess(assistantMsgId: String, userText: String) {
        val start = System.currentTimeMillis()
        val stockfishPath = "${appContext.applicationInfo.nativeLibraryDir}/libstockfish.so"
        val engine = StockfishUciEngine(stockfishPath)
        val side = if (userText.lowercase().contains("siyah")) BoardSide.BLACK else BoardSide.WHITE
        val autoplay = userText.lowercase().let { it.contains("oyna") || it.contains("hamle yap") }

        val startFen = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
        val result = engine.findBestMove(startFen, moveTimeMs = 250)
        val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)

        SkydiveHudService.startIfPermitted(appContext)
        val dm = appContext.resources.displayMetrics
        val boardSize = dm.widthPixels
        val topY = (dm.heightPixels - boardSize) / 2
        val arrow = ChessBoardMapper.mapUciToPixels(
            result.bestMoveUci,
            BoardBounds(0, topY, boardSize, topY + boardSize),
            side
        )

        if (arrow != null) {
            SkydiveHudService.instance?.showArrow(
                arrow.fromX, arrow.fromY, arrow.toX, arrow.toY,
                "${result.engineName}: ${result.bestMoveUci} (${result.evaluationLabel})"
            )
            if (autoplay) {
                val svc = AetherAccessibilityService.instance
                svc?.executeAction(AgentAction.Tap(arrow.fromX.toInt(), arrow.fromY.toInt(), "Taş seç"))
                svc?.executeAction(AgentAction.Tap(arrow.toX.toInt(), arrow.toY.toInt(), "Hamle yap"))
            }
        }

        val step = AgentStepLog(
            stepNumber = 1,
            title = "${result.engineName} (Derinlik ${result.depth})",
            detail = "Hamle: ${result.bestMoveUci} • Skor: ${result.evaluationLabel} • ${if (autoplay) "Otomatik oynandı" else "HUD oku çizildi"}",
            status = StepStatus.DONE,
            durationMs = elapsed,
            tokensUsed = 0
        )
        val reply = "En iyi hamle: ${result.bestMoveUci} (${result.evaluationLabel}, ${result.engineName}, 0 token, ${elapsed}ms). ${if (autoplay) "Hamle tahtada uygulandı." else "Ok ekran üzerine çizildi."}"
        updateAssistant(assistantMsgId, reply, listOf(step), 0)
        _state.update { it.copy(isRunning = false) }
    }

    private fun buildDeviceController() = object : DeviceController {
        override suspend fun captureScreen(): PrunedScreen? {
            val svc = AetherAccessibilityService.instance ?: return null
            val fresh = svc.refreshSnapshot(force = true)
            // If our own overlay/app is momentarily in focus, return the underlying target app snapshot
            return if (fresh?.snapshot?.packageName == appContext.packageName) {
                AetherAccessibilityService.lastExternalScreen.value ?: fresh
            } else {
                fresh
            }
        }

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
            _state.update { it.copy(pendingConfirmation = PendingConfirmation(action, reason)) }
            return gate.await()
        }
    }

    private fun updateAssistant(
        id: String,
        content: String,
        steps: List<AgentStepLog>,
        totalTokens: Int
    ) {
        _state.update { current ->
            current.copy(
                messages = current.messages.map { msg ->
                    if (msg.id == id) msg.copy(content = content, steps = steps, totalTokens = totalTokens)
                    else msg
                },
                lastAssistantSummary = content
            )
        }
    }
}
