package org.aetherlinux.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import org.aetherlinux.AetherApplication
import org.aetherlinux.MainActivity
import org.aetherlinux.R
import org.aetherlinux.linux.ForegroundRequests

/**
 * Foreground Service (Typ `specialUse`, ADR-026): hält den App-Prozess am
 * Leben, solange Linux-Sitzungen laufen oder eine Installation arbeitet.
 * Ohne ihn beendet Android den Prozess samt PRoot im Hintergrund.
 * Der Dienst enthält keine Logik; er läuft genau so lange, wie
 * [ForegroundTracker] Anforderungen meldet.
 */
class RuntimeService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val tracker = (application as AetherApplication).container.foregroundTracker
        if (intent?.action == ACTION_STOP_ALL) {
            (application as AetherApplication).container.sessionManager.terminateAll()
            (application as AetherApplication).container.desktopManager.stop()
            (application as AetherApplication).container.instanceManager.stopAllAutostarts()
        }
        // Nach startForegroundService() muss startForeground() immer folgen – auch wenn die
        // Anforderung inzwischen freigegeben wurde. Ein Stopp davor beendet die App (AOSP ActiveServices).
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(this, tracker.description()),
                // Vor Android 14 gibt es den Typ nicht; ServiceCompat ignoriert ihn dort.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        } catch (e: IllegalStateException) {
            Log.w("AetherForeground", "startForeground nicht erlaubt", e)
        }
        if (!tracker.onServiceStarted()) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        (application as AetherApplication).container.foregroundTracker.onServiceStopped()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "runtime"
        const val NOTIFICATION_ID = 1
        const val ACTION_STOP_ALL = "org.aetherlinux.action.STOP_ALL"

        fun buildNotification(context: Context, text: String): Notification {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW),
            )
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val stop = PendingIntent.getService(
                context, 1, Intent(context, RuntimeService::class.java).setAction(ACTION_STOP_ALL), PendingIntent.FLAG_IMMUTABLE,
            )
            return NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_aether)
                .setContentTitle(context.getString(R.string.app_name))
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .addAction(0, context.getString(R.string.notification_stop_all), stop)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .build()
        }
    }
}

/**
 * Referenzgezählte Anforderungen. Erste Anforderung startet [RuntimeService]
 * (immer aus einer Nutzeraktion im Vordergrund), weitere aktualisieren nur die
 * Benachrichtigung, die letzte Freigabe stoppt den Dienst.
 */
class ForegroundTracker(private val context: Context) : ForegroundRequests {
    private val keys = LinkedHashSet<String>()

    /** Hat der Dienst startForeground() schon aufgerufen? Erst dann darf er von außen gestoppt werden. */
    private var serviceStarted = false

    @Synchronized override fun acquire(key: String) {
        val wasEmpty = keys.isEmpty()
        if (!keys.add(key)) return
        if (wasEmpty) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, RuntimeService::class.java))
            } catch (e: IllegalStateException) {
                // z. B. ForegroundServiceStartNotAllowedException im Hintergrund:
                // die Arbeit läuft weiter, kann aber von Android beendet werden.
                Log.w(TAG, "Foreground Service nicht startbar", e)
            }
        } else {
            updateNotification()
        }
    }

    @Synchronized override fun release(key: String) {
        if (!keys.remove(key)) return
        when {
            keys.isNotEmpty() -> updateNotification()
            // Noch nicht im Vordergrund: Der Dienst beendet sich nach startForeground() selbst.
            serviceStarted -> context.stopService(Intent(context, RuntimeService::class.java))
        }
    }

    /** Vom Dienst nach startForeground(); false = keine Anforderung mehr, der Dienst stoppt sich. */
    @Synchronized fun onServiceStarted(): Boolean {
        serviceStarted = keys.isNotEmpty()
        return serviceStarted
    }

    @Synchronized fun onServiceStopped() {
        serviceStarted = false
    }

    @Synchronized fun isActive(): Boolean = keys.isNotEmpty()

    @Synchronized fun description(): String {
        val sessions = keys.count { it.startsWith("session-") }
        val setup = keys.any { it.startsWith("setup-") }
        return buildList {
            if (sessions > 0) add(context.resources.getQuantityString(R.plurals.notification_sessions, sessions, sessions))
            if (keys.contains("desktop")) add(context.getString(R.string.notification_desktop))
            if (setup) add(context.getString(R.string.notification_setup))
            if (keys.any { it.startsWith("selftest-") }) add(context.getString(R.string.notification_selftest))
            if (keys.any { it.startsWith("backup-") }) add(context.getString(R.string.notification_backup))
            if (keys.any { it.startsWith("autostart-") }) add(context.getString(R.string.notification_autostart))
        }.joinToString(" · ")
    }

    private fun updateNotification() {
        // Ohne POST_NOTIFICATIONS-Erlaubnis wird nichts angezeigt; der Dienst läuft trotzdem.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        context.getSystemService(NotificationManager::class.java)
            .notify(RuntimeService.NOTIFICATION_ID, RuntimeService.buildNotification(context, description()))
    }

    private companion object {
        const val TAG = "AetherForeground"
    }
}
