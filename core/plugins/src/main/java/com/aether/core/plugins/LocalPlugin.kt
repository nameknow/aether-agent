package com.aether.core.plugins

/**
 * Contract for 0-token local specialist plugins (e.g., Stockfish 19 Chess Coach/Autoplay,
 * Direct Web/Manga Reader) that bypass slow screen-clicking loops whenever possible.
 */
interface LocalPlugin {
    val id: String
    val displayName: String
    fun canHandle(userIntent: String, foregroundPackage: String): Boolean
}
