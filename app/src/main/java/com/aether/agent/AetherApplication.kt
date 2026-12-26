package com.aether.agent

import android.app.Application
import com.aether.agent.data.LocalCrashLogger

class AetherApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        LocalCrashLogger.install(this)
    }
}
