package org.aetherlinux

import android.app.Application
import org.aetherlinux.di.AppContainer
import org.aetherlinux.di.DefaultAppContainer

class AetherApplication : Application() {
    /** Manuelle Dependency Injection (ADR-012). */
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = DefaultAppContainer(this).also { it.crashLog.installAsDefaultHandler() }
    }
}
