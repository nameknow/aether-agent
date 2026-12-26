package com.aether.core.agent

import com.aether.core.action.ActionResult
import com.aether.core.action.AgentAction
import com.aether.core.llm.LlmConfig
import com.aether.core.llm.LlmGateway
import com.aether.core.llm.LlmMessage
import com.aether.core.llm.LlmResponse
import com.aether.core.perception.DeltaUiPruner
import com.aether.core.perception.PrunedScreen
import com.aether.core.perception.UiBounds
import com.aether.core.perception.UiElement
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AetherAgentLoopTest {

    @Test
    fun `auto-recovers from Play Store ad hijack and blacklists bad tap`() = runBlocking {
        val responses = ArrayDeque(
            listOf(
                LlmResponse("""{"thought":"Mangaya tıkla","action":"tap","x":300,"y":600,"label":"Popüler"}""", totalTokens = 120),
                LlmResponse("""{"thought":"Tamamlandı","finding":"One Piece #1","action":"finish","answer":"En popüler manga: One Piece"}""", totalTokens = 90)
            )
        )
        val fakeLlm = object : LlmGateway {
            override suspend fun complete(config: LlmConfig, apiKey: String, systemPrompt: String, messages: List<LlmMessage>) =
                responses.removeFirst()
        }

        val chromeScreen = DeltaUiPruner.prune(
            "com.android.chrome", "", listOf(UiElement(1, "Popüler", clickable = true, bounds = UiBounds(200, 500, 400, 700)))
        )
        val playStoreHijack = DeltaUiPruner.prune(
            "com.android.vending", "", listOf(UiElement(1, "Yükle", clickable = true, bounds = UiBounds(200, 500, 400, 700)))
        )

        val screens = ArrayDeque(listOf(chromeScreen, playStoreHijack, chromeScreen))
        val executed = ArrayList<AgentAction>()
        val controller = object : DeviceController {
            override suspend fun captureScreen(): PrunedScreen? = screens.removeFirstOrNull() ?: chromeScreen
            override suspend fun execute(action: AgentAction): ActionResult {
                executed.add(action)
                return ActionResult(true, "ok")
            }
            override suspend fun requestUserConfirmation(action: AgentAction, reason: String) = true
        }

        val loop = AetherAgentLoop(fakeLlm, controller, postActionDelayMs = 0L)
        val result = loop.run("En popüler mangayı bul", LlmConfig(), "test-key")

        assertTrue(executed.contains(AgentAction.Back))
        assertTrue(result.memory.isActionBlacklisted("tap:15,30"))
        assertEquals("En popüler manga: One Piece", result.finalAnswer)
        assertEquals(210, result.totalTokens)
    }

    @Test
    fun `blocks high-risk purchase tap when user rejects confirmation`() = runBlocking {
        val fakeLlm = object : LlmGateway {
            override suspend fun complete(config: LlmConfig, apiKey: String, systemPrompt: String, messages: List<LlmMessage>) =
                LlmResponse("""{"thought":"Satın al","action":"tap","x":500,"y":1200,"label":"Şimdi Satın Al"}""", totalTokens = 80)
        }
        val screen = DeltaUiPruner.prune(
            "com.shop.app", "", listOf(UiElement(1, "Şimdi Satın Al", clickable = true, bounds = UiBounds(400, 1150, 600, 1250)))
        )
        var executedCount = 0
        val controller = object : DeviceController {
            override suspend fun captureScreen(): PrunedScreen = screen
            override suspend fun execute(action: AgentAction): ActionResult {
                executedCount++
                return ActionResult(true)
            }
            override suspend fun requestUserConfirmation(action: AgentAction, reason: String) = false
        }

        val loop = AetherAgentLoop(fakeLlm, controller, postActionDelayMs = 0L)
        val result = loop.run("Ürünü incele", LlmConfig(), "test-key")

        assertEquals(0, executedCount)
        assertTrue(result.steps.last().blocked)
        assertTrue(result.finalAnswer.contains("iptal edildi"))
    }
}
