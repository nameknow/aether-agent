package com.aether.core.agent

import com.aether.core.action.AgentAction

sealed interface SafetyVerdict {
    data object Allowed : SafetyVerdict
    data class RequireConfirmation(val reason: String) : SafetyVerdict
}

/**
 * Deterministic safety brake (Human-in-the-Loop).
 * Blocks irreversible actions (sending messages, purchases, deletions) locally
 * before execution without relying on LLM obedience.
 */
object ActionGuard {

    private val HIGH_RISK_KEYWORDS = listOf(
        "gönder", "send", "satın al", "buy", "öde", "pay", "ödeme",
        "sil", "delete", "kaldır", "uninstall", "sipariş", "order",
        "onayla", "confirm", "transfer", "havale", "eft"
    )

    fun evaluate(action: AgentAction): SafetyVerdict {
        return when (action) {
            is AgentAction.Tap -> {
                val normalized = action.label.lowercase()
                val hit = HIGH_RISK_KEYWORDS.firstOrNull { normalized.contains(it) }
                if (hit != null) {
                    SafetyVerdict.RequireConfirmation(
                        "Geri dönüşsüz olabilecek eylem tespit edildi ('${action.label}'). Devam etmek için onayın gerekiyor."
                    )
                } else {
                    SafetyVerdict.Allowed
                }
            }
            is AgentAction.TypeText -> {
                if (action.submit) {
                    SafetyVerdict.RequireConfirmation(
                        "Metin yazıp doğrudan gönderme ('submit') eylemi için onayın gerekiyor."
                    )
                } else {
                    SafetyVerdict.Allowed
                }
            }
            else -> SafetyVerdict.Allowed
        }
    }
}

sealed interface NavigationVerdict {
    data object Clean : NavigationVerdict
    data class AutoRecoverBack(val reason: String) : NavigationVerdict
}

/**
 * Ad & Redirect Shield: detects when a tap inside a browser or target app
 * unexpectedly hijacks foreground focus into Play Store or an ad redirect package.
 */
object NavigationGuard {

    private val HIJACK_PACKAGES = setOf(
        "com.android.vending", // Play Store ad redirects
        "com.sec.android.app.samsungapps", // Galaxy Store redirects
        "com.xiaomi.mipicks" // GetApps redirects
    )

    fun checkTransition(
        expectedPackage: String,
        actualPackage: String,
        userAskedForStore: Boolean = false
    ): NavigationVerdict {
        if (expectedPackage.isBlank() || expectedPackage == actualPackage) {
            return NavigationVerdict.Clean
        }
        if (!userAskedForStore && actualPackage in HIJACK_PACKAGES) {
            return NavigationVerdict.AutoRecoverBack(
                "Reklam yönlendirmesi engellendi ($actualPackage). Önceki ekrana dönülüyor."
            )
        }
        return NavigationVerdict.Clean
    }
}
