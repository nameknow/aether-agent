package com.aether.core.agent

import com.aether.core.action.AgentAction
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable

@Serializable
data class SavedRoutine(
    val id: String,
    val name: String,
    val triggerPhrase: String,
    val actions: List<AgentAction>,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class RoutineReplayResult(
    val routineName: String,
    val completedSteps: Int,
    val blockedByGuard: Boolean = false,
    val message: String
)

/**
 * 0-Token Learned Routine Replay Engine.
 * Replays recurring approved workflows deterministically in <2s with 0 LLM calls,
 * while still enforcing ActionGuard on every replayed action.
 */
object RoutineEngine {

    fun findMatch(userPrompt: String, routines: List<SavedRoutine>): SavedRoutine? {
        val normalized = normalize(userPrompt)
        if (normalized.isEmpty()) return null
        return routines.firstOrNull { routine ->
            val trigger = normalize(routine.triggerPhrase)
            trigger.isNotEmpty() && (normalized == trigger || normalized.contains(trigger))
        }
    }

    suspend fun replay(
        routine: SavedRoutine,
        controller: DeviceController,
        stepDelayMs: Long = 350L
    ): RoutineReplayResult {
        var completed = 0
        for ((index, action) in routine.actions.withIndex()) {
            val safety = ActionGuard.evaluate(action)
            if (safety is SafetyVerdict.RequireConfirmation) {
                val approved = controller.requestUserConfirmation(action, safety.reason)
                if (!approved) {
                    return RoutineReplayResult(
                        routineName = routine.name,
                        completedSteps = completed,
                        blockedByGuard = true,
                        message = "Rutin '${routine.name}' ${index + 1}. adımda güvenlik freniyle durduruldu."
                    )
                }
            }

            controller.updateHudStatus("Rutin (${routine.name}): Adım ${index + 1}/${routine.actions.size}")
            val res = controller.execute(action)
            if (!res.success) {
                return RoutineReplayResult(
                    routineName = routine.name,
                    completedSteps = completed,
                    message = "Rutin '${routine.name}' ${index + 1}. adımda durdu: ${res.message}"
                )
            }
            completed++
            if (stepDelayMs > 0L) delay(stepDelayMs)
        }
        return RoutineReplayResult(
            routineName = routine.name,
            completedSteps = completed,
            message = "Rutin '${routine.name}' 0 token harcayarak $completed adımda tamamlandı."
        )
    }

    private fun normalize(text: String): String =
        text.lowercase().replace(Regex("[^a-z0-9çğıöşü\\s]"), "").replace(Regex("\\s+"), " ").trim()
}
