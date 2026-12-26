package com.aether.agent.data

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 100% Free, local-first crash and error logger.
 * Rotates automatically at 128KB; zero cloud telemetry or paid SDKs.
 */
object LocalCrashLogger {

    private const val LOG_FILE = "aether_crash_log.txt"
    private const val MAX_BYTES = 128 * 1024L

    fun install(context: Context) {
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            logError(appContext, "FATAL[${thread.name}]", throwable)
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun logError(context: Context, tag: String, throwable: Throwable) {
        runCatching {
            val file = File(context.filesDir, LOG_FILE)
            if (file.exists() && file.length() > MAX_BYTES) {
                file.writeText("")
            }
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            file.appendText("[$stamp] $tag: ${throwable.stackTraceToString().take(1800)}\n---\n")
        }
    }
}
