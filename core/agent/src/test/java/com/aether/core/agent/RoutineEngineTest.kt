package com.aether.core.agent

import com.aether.core.action.ActionResult
import com.aether.core.action.AgentAction
import com.aether.core.perception.PrunedScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutineEngineTest {

    @Test
    fun `matches trigger phrase and replays routine with 0 tokens`() = runBlocking {
        val routine = SavedRoutine(
            id = "r1",
            name = "Manga Listesi Aç",
            triggerPhrase = "sabah mangası",
            actions = listOf(
                AgentAction.OpenUrl("https://mangadex.org"),
                AgentAction.Swipe(500, 1400, 500, 600)
            )
        )

        val matched = RoutineEngine.findMatch("Lütfen sabah mangası aç", listOf(routine))
        assertNotNull(matched)

        val executed = ArrayList<AgentAction>()
        val controller = object : DeviceController {
            override suspend fun captureScreen(): PrunedScreen? = null
            override suspend fun execute(action: AgentAction): ActionResult {
                executed.add(action)
                return ActionResult(true)
            }
            override suspend fun requestUserConfirmation(action: AgentAction, reason: String) = true
        }

        val result = RoutineEngine.replay(matched!!, controller, stepDelayMs = 0L)
        assertEquals(2, result.completedSteps)
        assertEquals(2, executed.size)
        assertTrue(result.message.contains("0 token"))
    }

    @Test
    fun `enforces ActionGuard even during 0-token routine replay`() = runBlocking {
        val routine = SavedRoutine(
            id = "r2",
            name = "Hızlı Sipariş",
            triggerPhrase = "sipariş ver",
            actions = listOf(AgentAction.Tap(500, 1200, "Sipariş Onayla"))
        )
        val controller = object : DeviceController {
            override suspend fun captureScreen(): PrunedScreen? = null
            override suspend fun execute(action: AgentAction) = ActionResult(true)
            override suspend fun requestUserConfirmation(action: AgentAction, reason: String) = false
        }

        val result = RoutineEngine.replay(routine, controller, stepDelayMs = 0L)
        assertTrue(result.blockedByGuard)
        assertEquals(0, result.completedSteps)
    }
}
