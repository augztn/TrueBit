package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.TrueBitApplication
import com.example.domain.model.ScanProgressState
import com.example.domain.model.ScanSessionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Play-Policy compliant dataSync Foreground Service that keeps long lossless audio scans alive
 * when the screen locks or the user switches apps, with Pause/Resume actions and safe checkpointing.
 */
class ScanForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null
    private var lastNotificationUpdateMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as? TrueBitApplication
        val repo = app?.container?.audioScannerRepository

        when (intent?.action) {
            ACTION_PAUSE_SCAN -> {
                repo?.pauseScan()
                return START_NOT_STICKY
            }
            ACTION_RESUME_SCAN -> {
                promoteToForeground(repo?.scanProgress?.value ?: ScanProgressState(isScanning = true))
                repo?.resumeInterruptedScan()
                startObservingProgress()
                return START_STICKY
            }
            else -> {
                promoteToForeground(repo?.scanProgress?.value ?: ScanProgressState(isScanning = true))
                startObservingProgress()
                return START_STICKY
            }
        }
    }

    private fun startObservingProgress() {
        if (observerJob?.isActive == true) return
        val repo = (application as? TrueBitApplication)?.container?.audioScannerRepository ?: return

        observerJob = serviceScope.launch {
            repo.scanProgress.collectLatest { progress ->
                val now = System.currentTimeMillis()
                if (progress.isScanning) {
                    if (now - lastNotificationUpdateMs >= 350L || progress.processedCount == progress.totalCount) {
                        lastNotificationUpdateMs = now
                        val manager = getSystemService(NotificationManager::class.java)
                        manager?.notify(NOTIFICATION_ID, buildScanningNotification(progress))
                    }
                } else {
                    when (progress.sessionStatus) {
                        ScanSessionStatus.INTERRUPTED_USB_DISCONNECTED,
                        ScanSessionStatus.INTERRUPTED_APP_STOPPED,
                        ScanSessionStatus.PAUSED -> {
                            val manager = getSystemService(NotificationManager::class.java)
                            ServiceCompat.stopForeground(this@ScanForegroundService, ServiceCompat.STOP_FOREGROUND_DETACH)
                            manager?.notify(NOTIFICATION_ID, buildResumableNotification(progress))
                            stopSelf()
                        }
                        else -> {
                            ServiceCompat.stopForeground(this@ScanForegroundService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                            stopSelf()
                        }
                    }
                }
            }
        }
    }

    private fun promoteToForeground(progress: ScanProgressState) {
        val notification = buildScanningNotification(progress)
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
        }
    }

    private fun buildScanningNotification(progress: ScanProgressState): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ScanForegroundService::class.java).apply {
                action = ACTION_PAUSE_SCAN
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (progress.totalCount > 0) {
            "Scanning audio (${progress.processedCount}/${progress.totalCount})"
        } else {
            "Scanning audio library..."
        }
        val subtitle = progress.currentFileName.ifBlank { progress.currentStage }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent)
            .setProgress(
                progress.totalCount.coerceAtLeast(0),
                progress.processedCount.coerceAtLeast(0),
                progress.totalCount <= 0
            )
            .addAction(0, "Pause", pauseIntent)
            .build()
    }

    private fun buildResumableNotification(progress: ScanProgressState): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val resumeIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, ScanForegroundService::class.java).apply {
                action = ACTION_RESUME_SCAN
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = when (progress.sessionStatus) {
            ScanSessionStatus.INTERRUPTED_USB_DISCONNECTED -> "USB disconnected — Progress saved"
            ScanSessionStatus.PAUSED -> "Audio scan paused"
            else -> "Scan interrupted — Ready to continue"
        }
        val detail = "${progress.processedCount}/${progress.totalCount} saved · Tap Continue to resume"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(detail)
            .setOngoing(false)
            .setAutoCancel(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent)
            .addAction(0, "Continue", resumeIntent)
            .build()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Audio Library Scan",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows progress and resume controls for lossless audio scans"
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        observerJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "truebit_scan_channel"
        private const val NOTIFICATION_ID = 4102
        const val ACTION_START_OR_UPDATE = "com.example.action.START_SCAN_SERVICE"
        const val ACTION_PAUSE_SCAN = "com.example.action.PAUSE_SCAN"
        const val ACTION_RESUME_SCAN = "com.example.action.RESUME_SCAN"

        fun start(context: Context) {
            val intent = Intent(context, ScanForegroundService::class.java).apply {
                action = ACTION_START_OR_UPDATE
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }
    }
}
