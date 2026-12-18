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
        // Kopfhörer abgezogen / Bluetooth getrennt: Linux-Ton stumm schalten, statt ihn über den Lautsprecher auszugeben.
        androidx.core.content.ContextCompat.registerReceiver(
            this,
            object : android.content.BroadcastReceiver() {
                override fun onReceive(context: android.content.Context, intent: android.content.Intent) {
                    container.desktopManager.setAudioMuted(true)
                }
            },
            android.content.IntentFilter(android.media.AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }
}
