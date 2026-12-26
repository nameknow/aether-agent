package com.aether.agent.data

import android.content.Context
import com.aether.core.agent.SavedRoutine
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

class RoutineRepository(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    fun loadAll(): List<SavedRoutine> {
        val raw = prefs.getString(KEY_ROUTINES, null) ?: return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(SavedRoutine.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    fun save(routine: SavedRoutine) {
        val updated = loadAll().filterNot { it.id == routine.id } + routine
        val encoded = json.encodeToString(ListSerializer(SavedRoutine.serializer()), updated)
        prefs.edit().putString(KEY_ROUTINES, encoded).apply()
    }

    companion object {
        private const val PREFS_NAME = "aether_routines"
        private const val KEY_ROUTINES = "saved_routines_json"
    }
}
