package org.aetherlinux

import android.app.ActivityManager
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Foreground-Service-Vertrag auf dem Gerät: Wird eine Anforderung sofort wieder
 * freigegeben (Sitzung endet direkt), muss der Dienst trotzdem startForeground()
 * aufrufen und sich danach selbst beenden – sonst beendet Android die App.
 * Läuft dieser Test durch, ohne dass der Prozess abstürzt, ist der Vertrag erfüllt.
 */
@RunWith(AndroidJUnit4::class)
class ForegroundLifecycleInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tracker = (context.applicationContext as AetherApplication).container.foregroundTracker

    @Suppress("DEPRECATION") // getRunningServices liefert weiterhin die eigenen Dienste
    private fun serviceRunning(): Boolean =
        context.getSystemService(ActivityManager::class.java).getRunningServices(50)
            .any { it.service.className == "org.aetherlinux.service.RuntimeService" && it.foreground }

    @Test
    fun immediateReleaseDoesNotCrashAndStopsService() {
        repeat(5) { i ->
            tracker.acquire("lifecycle-test-$i")
            tracker.release("lifecycle-test-$i")
        }
        // Zeit für onStartCommand → startForeground → stopSelf.
        Thread.sleep(3_000)
        assertFalse("Dienst läuft ohne Anforderung weiter", serviceRunning())
        assertFalse(tracker.isActive())
    }
}
