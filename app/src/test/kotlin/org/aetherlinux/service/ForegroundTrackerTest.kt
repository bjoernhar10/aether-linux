package org.aetherlinux.service

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** Der Dienst darf nicht gestoppt werden, bevor er startForeground() aufgerufen hat. */
@RunWith(RobolectricTestRunner::class)
class ForegroundTrackerTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val tracker = ForegroundTracker(app)

    @Test
    fun releaseBeforeServiceStartedDoesNotStopIt() {
        tracker.acquire("session-1")
        assertEquals(RuntimeService::class.java.name, shadowOf(app).nextStartedService.component?.className)
        tracker.release("session-1")
        assertNull("kein stopService vor startForeground", shadowOf(app).nextStoppedService)
        // Der Dienst startet danach, geht in den Vordergrund und beendet sich selbst.
        assertFalse(tracker.onServiceStarted())
    }

    @Test
    fun releaseAfterServiceStartedStopsIt() {
        tracker.acquire("desktop")
        assertTrue(tracker.onServiceStarted())
        tracker.acquire("session-2")
        tracker.release("desktop")
        assertNull(shadowOf(app).nextStoppedService)
        tracker.release("session-2")
        assertEquals(RuntimeService::class.java.name, shadowOf(app).nextStoppedService.component?.className)
        assertFalse(tracker.isActive())
    }
}
