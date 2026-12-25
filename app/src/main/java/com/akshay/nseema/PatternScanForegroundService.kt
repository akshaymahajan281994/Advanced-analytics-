package com.akshay.nseema

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/**
 * Owns the user-started pattern scan worker. The worker runs on this Service's
 * process rather than on an Activity-owned thread, so navigating away from the
 * dashboard does not cancel the scan. MainActivity persists checkpoints/results;
 * a later app launch resumes from that checkpoint after process/network loss.
 */
class PatternScanForegroundService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification(this, "Preparing chart-pattern scan…"))

        if (wakeLock?.isHeld != true) {
            val power = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MarketAnalyser:PatternScan").apply {
                setReferenceCounted(false)
                acquire(4L * 60L * 60L * 1000L)
            }
        }

        val task = synchronized(PENDING_LOCK) {
            pendingTask.also { pendingTask = null }
        }
        if (task == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        synchronized(PENDING_LOCK) { running = true }
        Thread({
            try {
                task.invoke()
            } catch (error: Throwable) {
                android.util.Log.e("PatternScanService", "Background scan worker failed", error)
            } finally {
                synchronized(PENDING_LOCK) { running = false }
                stopSelf(startId)
            }
        }, "MarketAnalyser-PatternScanService").start()

        return START_NOT_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Background pattern scan", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shows progress while chart patterns are scanned in the background"
                    setShowBadge(false)
                }
            )
        }
    }

    override fun onDestroy() {
        synchronized(PENDING_LOCK) { running = false }
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "pattern_scan_background"
        private const val NOTIFICATION_ID = 7402
        private val PENDING_LOCK = Any()
        @Volatile private var pendingTask: (() -> Unit)? = null
        @Volatile private var running: Boolean = false

        /** True only while this process currently owns an active scan thread. */
        fun isRunning(): Boolean = synchronized(PENDING_LOCK) { running }

        private fun buildNotification(context: Context, message: String): Notification {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(context, CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(context)
            }.setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("Market Analyser · Chart Patterns")
                .setContentText(message.take(240))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build()
        }

        fun start(context: Context, task: () -> Unit) {
            synchronized(PENDING_LOCK) { pendingTask = task }
            val intent = Intent(context, PatternScanForegroundService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }

        fun updateProgress(context: Context, message: String) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, buildNotification(context, message))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PatternScanForegroundService::class.java))
        }
    }
}
