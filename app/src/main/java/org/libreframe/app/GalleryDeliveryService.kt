package org.libreframe.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GalleryDeliveryService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs by lazy { GalleryDeliveryJobs.get(applicationContext) }
    private var ownedOperationId: String? = null
    private var latestStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Exports", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        val id = intent?.getStringExtra(EXTRA_OPERATION_ID)
        if (intent?.action == ACTION_CANCEL) {
            if (id != null) jobs.cancel(id)
            if (ownedOperationId == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        val record = jobs.record.value
        if (intent?.action != ACTION_START || id == null || record?.operationId != id || !record.state.active) {
            if (ownedOperationId == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (ownedOperationId != null) return START_NOT_STICKY
        ownedOperationId = id
        try {
            startForeground(NOTIFICATION_ID, notification(id), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (error: Exception) {
            jobs.interrupted(id, "Foreground start failed: ${error.message}")
            ownedOperationId = null
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        scope.launch {
            try {
                jobs.execute(id)
            } catch (error: Exception) {
                Log.e("GalleryDeliveryService", "Gallery worker stopped.", error)
                jobs.interrupted(id, "Gallery worker stopped: ${error.message}")
            } finally {
                withContext(Dispatchers.Main) {
                    if (ownedOperationId == id) {
                        ownedOperationId = null
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelfResult(latestStartId)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        ownedOperationId?.let { jobs.interrupted(it, "Android foreground-service time limit reached") }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        ownedOperationId?.let { jobs.interrupted(it, "Gallery service stopped before completion") }
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(id: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val cancel = PendingIntent.getService(this, 73,
            Intent(this, GalleryDeliveryService::class.java).setAction(ACTION_CANCEL)
                .putExtra(EXTRA_OPERATION_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CHANNEL_ID).setSmallIcon(R.drawable.ic_stat_corto)
            .setColor(getColor(R.color.corto_coral)).setContentTitle(getString(R.string.gallery_service_title))
            .setContentText(getString(R.string.gallery_service_status)).setContentIntent(open)
            .setOngoing(true).setOnlyAlertOnce(true).setProgress(0, 0, true)
            .addAction(Notification.Action.Builder(null, getString(R.string.gallery_service_cancel), cancel).build()).build()
    }

    companion object {
        const val ACTION_START = "org.libreframe.app.START_GALLERY_DELIVERY"
        const val ACTION_CANCEL = "org.libreframe.app.CANCEL_GALLERY_DELIVERY"
        const val EXTRA_OPERATION_ID = "galleryOperationId"
        private const val CHANNEL_ID = "video-exports"
        private const val NOTIFICATION_ID = 1073
    }
}
