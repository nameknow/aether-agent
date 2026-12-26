package com.aether.core.agent

import com.aether.core.action.ActionResult
import com.aether.core.action.AgentAction
import com.aether.core.llm.LlmConfig
import com.aether.core.llm.LlmGateway
import com.aether.core.llm.LlmMessage
import com.aether.core.perception.PrunedScreen
import com.aether.core.plugins.SmartWebReaderPlugin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

interface DeviceController {
    suspend fun captureScreen(): PrunedScreen?
    suspend fun execute(action: AgentAction): ActionResult
    fun showVisualTarget(x: Int, y: Int, statusText: String) {}
    fun updateHudStatus(statusText: String) {}
    suspend fun requestUserConfirmation(action: AgentAction, reason: String): Boolean
}

data class AgentStepTrace(
    val stepNumber: Int,
    val title: String,
    val detail: String,
    val recovered: Boolean = false,
    val blocked: Boolean = false,
    val durationMs: Long = 0L,
    val tokensUsed: Int = 0
)

data class AgentRunResult(
    val finalAnswer: String,
    val steps: List<AgentStepTrace>,
    val totalTokens: Int,
    val memory: WorkingMemory
)

/**
 * Anti-Hallucination Autonomous Agent Loop.
 * Combines Sliding Window + WorkingMemory + ActionGuard + NavigationGuard + Site-Scoped Tier-0 SmartWebReader.
 */
class AetherAgentLoop(
    private val llm: LlmGateway,
    private val controller: DeviceController,
    private val webReader: SmartWebReaderPlugin = SmartWebReaderPlugin(),
    private val maxSteps: Int = 10,
    private val postActionDelayMs: Long = 450L
) {

    suspend fun run(
        goal: String,
        config: LlmConfig,
        apiKey: String,
        onStepUpdate: (AgentStepTrace) -> Unit = {}
    ): AgentRunResult {
        var memory = WorkingMemory(goal = goal)
        val traces = ArrayList<AgentStepTrace>()
        var totalTokens = 0
        var lastWebContext = ""
        val userAskedForStore = goal.lowercase().let { it.contains("play store") || it.contains("uygulama indir") }

        for (step in 1..maxSteps) {
            currentCoroutineContext().ensureActive()
            val stepStart = System.currentTimeMillis()
            controller.updateHudStatus("Adım $step: Ekran analiz ediliyor...")

            val screen = controller.captureScreen()
            if (screen != null) {
                memory = memory.recordScreen(screen.snapshot.screenHash)
            }

            if (memory.isStuckInLoop(threshold = 3)) {
                val trace = AgentStepTrace(
                    stepNumber = step,
                    title = "Döngü koruması devreye girdi",
                    detail = "Aynı ekran 3 kez değişmeden kaldı; token israfını önlemek için görev durduruldu.",
                    recovered = true,
                    durationMs = System.currentTimeMillis() - stepStart
                )
                traces.add(trace)
                onStepUpdate(trace)
                val summary = if (memory.verifiedFindings.isNotEmpty()) {
                    "Ekran ilerlemediği için durdum. Şimdiye kadar bulduklarım:\n- " +
                        memory.verifiedFindings.joinToString("\n- ")
                } else {
                    "Aynı ekranda 3 adım boyunca değişiklik olmadığı için güvenlik amacıyla durdum."
                }
                return AgentRunResult(summary, traces, totalTokens, memory)
            }

            val prompt = buildStepPrompt(memory, screen, lastWebContext)
            val response = try {
                llm.complete(config, apiKey, SYSTEM_PROMPT, listOf(LlmMessage("user", prompt)))
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val errTrace = AgentStepTrace(
                    stepNumber = step,
                    title = "LLM bağlantı hatası",
                    detail = e.message.orEmpty(),
                    blocked = true,
                    durationMs = System.currentTimeMillis() - stepStart
                )
                traces.add(errTrace)
                onStepUpdate(errTrace)
                return AgentRunResult("API çağrısı başarısız: ${e.message}", traces, totalTokens, memory)
            }

            totalTokens += response.totalTokens
            val decision = AgentDecisionParser.parse(response.text)
            if (decision == null) {
                val fallback = response.text.trim().ifBlank { "Model geçerli bir aksiyon üretmedi." }
                val trace = AgentStepTrace(
                    stepNumber = step,
                    title = "Doğrudan yanıt",
                    detail = fallback.take(120),
                    durationMs = System.currentTimeMillis() - stepStart,
                    tokensUsed = response.totalTokens
                )
                traces.add(trace)
                onStepUpdate(trace)
                return AgentRunResult(fallback, traces, totalTokens, memory)
            }

            if (decision.finding.isNotBlank()) {
                memory = memory.recordFinding(decision.finding)
            }

            when (decision.action.lowercase()) {
                "finish" -> {
                    val answer = decision.answer.ifBlank {
                        memory.verifiedFindings.joinToString("\n").ifBlank { "Görev tamamlandı." }
                    }
                    val trace = AgentStepTrace(
                        stepNumber = step,
                        title = "Görev tamamlandı",
                        detail = decision.thought.take(120),
                        durationMs = System.currentTimeMillis() - stepStart,
                        tokensUsed = response.totalTokens
                    )
                    traces.add(trace)
                    onStepUpdate(trace)
                    return AgentRunResult(answer, traces, totalTokens, memory)
                }

                "web_read" -> {
                    val currentUrl = screen?.snapshot?.currentUrl.orEmpty()
                    val target = decision.url.ifBlank { decision.text.ifBlank { currentUrl.ifBlank { goal } } }
                    controller.updateHudStatus("Akıllı Web Okuyucu: ${target.take(28)}")
                    val webResult = runCatching {
                        webReader.readUrlOrSearch(queryOrUrl = target, siteScopeUrl = currentUrl)
                    }.getOrNull()
                    lastWebContext = if (webResult != null) {
                        buildString {
                            append("WEB_TITLE: ").append(webResult.title).append("\n")
                            append("SOURCE_URL: ").append(webResult.sourceUrl).append("\n")
                            append("LINKS:\n")
                            webResult.links.take(15).forEachIndexed { idx, item ->
                                append("${idx + 1}. ${item.title} -> ${item.url}\n")
                            }
                            append("TEXT_EXCERPT:\n").append(webResult.cleanText.take(1600))
                        }
                    } else {
                        "WEB_READ_FAILED: $target"
                    }
                    val trace = AgentStepTrace(
                        stepNumber = step,
                        title = if (webResult?.usedSearchFallback == true) "Akıllı Web Okuyucu (Site Aramalı)" else "Akıllı Web Okuyucu (0 tıklama)",
                        detail = webResult?.title?.ifBlank { target } ?: "Okunamadı: $target",
                        durationMs = System.currentTimeMillis() - stepStart,
                        tokensUsed = response.totalTokens
                    )
                    traces.add(trace)
                    onStepUpdate(trace)
                }

                else -> {
                    val action = toAgentAction(decision)
                    if (action == null) {
                        val trace = AgentStepTrace(
                            stepNumber = step,
                            title = "Bilinmeyen aksiyon atlandı",
                            detail = decision.action,
                            recovered = true,
                            durationMs = System.currentTimeMillis() - stepStart,
                            tokensUsed = response.totalTokens
                        )
                        traces.add(trace)
                        onStepUpdate(trace)
                        continue
                    }

                    val actionKey = actionKey(action)
                    if (memory.isActionBlacklisted(actionKey)) {
                        val trace = AgentStepTrace(
                            stepNumber = step,
                            title = "Kara listedeki tıklama engellendi",
                            detail = "$actionKey daha önce reklam/hata verdi; alternatif deneniyor.",
                            recovered = true,
                            durationMs = System.currentTimeMillis() - stepStart,
                            tokensUsed = response.totalTokens
                        )
                        traces.add(trace)
                        onStepUpdate(trace)
                        continue
                    }

                    val safety = ActionGuard.evaluate(action)
                    if (safety is SafetyVerdict.RequireConfirmation) {
                        controller.updateHudStatus("Onay bekleniyor: ${decision.label}")
                        val approved = controller.requestUserConfirmation(action, safety.reason)
                        if (!approved) {
                            val trace = AgentStepTrace(
                                stepNumber = step,
                                title = "Güvenlik freni — kullanıcı iptal etti",
                                detail = safety.reason,
                                blocked = true,
                                durationMs = System.currentTimeMillis() - stepStart,
                                tokensUsed = response.totalTokens
                            )
                            traces.add(trace)
                            onStepUpdate(trace)
                            return AgentRunResult(
                                "Güvenlik freni nedeniyle '${decision.label.ifBlank { decision.action }}' eylemi iptal edildi.",
                                traces,
                                totalTokens,
                                memory
                            )
                        }
                    }

                    if (action is AgentAction.Tap) {
                        controller.showVisualTarget(action.x, action.y, decision.thought.ifBlank { "Tıklanıyor..." })
                    } else {
                        controller.updateHudStatus(decision.thought.ifBlank { "Çalışıyor..." })
                    }

                    val expectedPkg = screen?.snapshot?.packageName.orEmpty()
                    val result = controller.execute(action)
                    if (postActionDelayMs > 0L) delay(postActionDelayMs)

                    // If user asked to open a direct link via open_url, finish cleanly right after opening!
                    if (action is AgentAction.OpenUrl && result.success && decision.answer.isNotBlank()) {
                        val trace = AgentStepTrace(
                            stepNumber = step,
                            title = "Doğrudan link açıldı",
                            detail = action.url,
                            durationMs = System.currentTimeMillis() - stepStart,
                            tokensUsed = response.totalTokens
                        )
                        traces.add(trace)
                        onStepUpdate(trace)
                        return AgentRunResult(decision.answer, traces, totalTokens, memory)
                    }

                    val afterScreen = controller.captureScreen()
                    val navCheck = NavigationGuard.checkTransition(
                        expectedPackage = expectedPkg,
                        actualPackage = afterScreen?.snapshot?.packageName.orEmpty(),
                        userAskedForStore = userAskedForStore
                    )

                    if (navCheck is NavigationVerdict.AutoRecoverBack) {
                        memory = memory.blacklistAction(actionKey)
                        controller.execute(AgentAction.Back)
                        val trace = AgentStepTrace(
                            stepNumber = step,
                            title = "Reklam yönlendirmesi engellendi",
                            detail = navCheck.reason,
                            recovered = true,
                            durationMs = System.currentTimeMillis() - stepStart,
                            tokensUsed = response.totalTokens
                        )
                        traces.add(trace)
                        onStepUpdate(trace)
                    } else {
                        if (!result.success) {
                            memory = memory.blacklistAction(actionKey)
                        }
                        val trace = AgentStepTrace(
                            stepNumber = step,
                            title = actionTitle(action),
                            detail = decision.thought.ifBlank { result.message }.take(120),
                            recovered = !result.success,
                            durationMs = System.currentTimeMillis() - stepStart,
                            tokensUsed = response.totalTokens
                        )
                        traces.add(trace)
                        onStepUpdate(trace)
                    }
                }
            }
        }

        val fallbackAnswer = if (memory.verifiedFindings.isNotEmpty()) {
            "Maksimum adım sınırına ulaştım. Doğrulanan bulgular:\n- " +
                memory.verifiedFindings.joinToString("\n- ")
        } else {
            "Maksimum adım sınırına ($maxSteps) ulaştım."
        }
        return AgentRunResult(fallbackAnswer, traces, totalTokens, memory)
    }

    private fun buildStepPrompt(
        memory: WorkingMemory,
        screen: PrunedScreen?,
        webContext: String
    ): String = buildString {
        append("HEDEF: ").append(memory.goal).append("\n")
        if (memory.verifiedFindings.isNotEmpty()) {
            append("DOĞRULANAN BULGULAR:\n")
            memory.verifiedFindings.forEach { append("- ").append(it).append("\n") }
        }
        if (memory.failedActionKeys.isNotEmpty()) {
            append("BAŞARISIZ/KARA LİSTE AKSİYONLAR (TEKRAR DENEME): ")
            append(memory.failedActionKeys.joinToString(", ")).append("\n")
        }
        if (webContext.isNotBlank()) {
            append("\n--- AKILLI WEB OKUYUCU ÇIKTISI ---\n")
            append(webContext).append("\n")
        }
        if (screen != null) {
            append("\n--- GÜNCEL EKRAN (").append(screen.deltaSummary).append(") ---\n")
            append(screen.compactPrompt)
        } else {
            append("\nEKRAN: Erişilebilirlik görüntüsü yok (bilgi araması için web_read kullanabilirsin).")
        }
    }

    private fun toAgentAction(d: AgentDecision): AgentAction? = when (d.action.lowercase()) {
        "tap" -> AgentAction.Tap(d.x, d.y, d.label)
        "swipe" -> AgentAction.Swipe(d.x, d.y, d.endX, d.endY)
        "type" -> AgentAction.TypeText(d.text, d.submit)
        "back" -> AgentAction.Back
        "home" -> AgentAction.Home
        "open_url" -> if (d.url.isNotBlank()) AgentAction.OpenUrl(d.url) else null
        else -> null
    }

    private fun actionKey(action: AgentAction): String = when (action) {
        is AgentAction.Tap -> "tap:${action.x / 20},${action.y / 20}"
        is AgentAction.OpenUrl -> "url:${action.url}"
        else -> action.toString().take(40)
    }

    private fun actionTitle(action: AgentAction): String = when (action) {
        is AgentAction.Tap -> "Tıklandı: ${action.label.ifBlank { "(${action.x},${action.y})" }}"
        is AgentAction.Swipe -> "Ekran kaydırıldı"
        is AgentAction.TypeText -> "Metin yazıldı"
        AgentAction.Back -> "Geri dönüldü"
        AgentAction.Home -> "Ana ekrana geçildi"
        is AgentAction.OpenUrl -> "Bağlantı açıldı"
    }

    companion object {
        private val SYSTEM_PROMPT = """
            Sen Aether Android ekran ajanısın. Yalnızca TEK bir geçerli JSON nesnesi döndür; başka metin yazma.
            Kurallar:
            1. Kullanıcı "bu sitede en popüler mangayı aç" gibi web/site görevi verdiyse ve CURRENT_URL varsa, reklamlara tıklamak yerine ÖNCE {"action":"web_read","url":"CURRENT_URL veya site içi arama"} ile sayfayı/siteyi tara.
            2. web_read çıktısında aranan sayfanın/manganın doğrudan linkini bulduğunda ve kullanıcı "aç" dediyse hemen {"action":"open_url","url":"https://...","answer":"En popüler manga olan X açıldı."} döndür — böylece 0 reklam tıklamasıyla tek adımda açılır.
            3. Ekranda önemli bir bilgi gördüğünde mutlaka "finding" alanına kaydet.
            4. Kara listedeki aksiyonları asla tekrarlama.
            5. Görev bittiğinde {"action":"finish","answer":"net Türkçe özet"} döndür.

            JSON Şeması:
            {"thought":"kısa neden","finding":"opsiyonel doğrulanmış bilgi","action":"tap|swipe|type|back|home|open_url|web_read|finish","x":0,"y":0,"endX":0,"endY":0,"label":"buton adı","text":"","submit":false,"url":"","answer":""}
        """.trimIndent()
    }
}
