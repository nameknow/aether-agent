package com.aether.agent

import android.app.Application
import com.aether.agent.data.LocalCrashLogger
import com.aether.agent.runtime.AetherRuntime

class AetherApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        LocalCrashLogger.install(this)
        AetherRuntime.init(this)
    }
}
