package com.aether.core.agent

import com.aether.core.action.AgentAction
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardsTest {

    @Test
    fun `action guard blocks purchase and send taps but allows safe taps`() {
        val safeTap = ActionGuard.evaluate(AgentAction.Tap(100, 200, "Popüler Mangalar"))
        val buyTap = ActionGuard.evaluate(AgentAction.Tap(500, 900, "Şimdi Satın Al"))
        val sendTap = ActionGuard.evaluate(AgentAction.Tap(900, 1800, "Gönder"))

        assertTrue(safeTap is SafetyVerdict.Allowed)
        assertTrue(buyTap is SafetyVerdict.RequireConfirmation)
        assertTrue(sendTap is SafetyVerdict.RequireConfirmation)
    }

    @Test
    fun `navigation guard triggers auto-back on Play Store ad hijack`() {
        val verdict = NavigationGuard.checkTransition(
            expectedPackage = "com.android.chrome",
            actualPackage = "com.android.vending",
            userAskedForStore = false
        )
        assertTrue(verdict is NavigationVerdict.AutoRecoverBack)
    }

    @Test
    fun `navigation guard allows Play Store when explicitly requested`() {
        val verdict = NavigationGuard.checkTransition(
            expectedPackage = "com.android.chrome",
            actualPackage = "com.android.vending",
            userAskedForStore = true
        )
        assertTrue(verdict is NavigationVerdict.Clean)
    }
}
