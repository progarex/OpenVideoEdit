package org.libreframe.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ExportService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs by lazy { ExportJobs.get(applicationContext) }
    private var ownedJobId: String? = null
    private var latestStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Exports", NotificationManager.IMPORTANCE_LOW),
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        if (intent?.action == ACTION_CANCEL) {
            if (!jobs.cancel()) Log.i("ExportService", "Cancellation arrived after the export finished.")
            if (ownedJobId == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        val id = intent?.getStringExtra(EXTRA_JOB_ID)
        val record = jobs.record.value
        if (intent?.action != ACTION_START || id == null || record?.id != id || !record.state.active) {
            Log.w("ExportService", "Ignoring a stale or invalid export service request.")
            if (ownedJobId == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (ownedJobId == id) {
            Log.w("ExportService", "Ignoring duplicate export start for $id.")
            return START_NOT_STICKY
        }
        ownedJobId = id
        try {
            val type = if (Build.VERSION.SDK_INT >= 35 && record.approval.mode != ExportMode.SIDECAR) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            }
            startForeground(NOTIFICATION_ID, notification(this, record.approval.mode), type)
        } catch (error: Exception) {
            jobs.interrupted(id, "Foreground notification/start failed:\n${ExportFailureDiagnostics.describe(error)}")
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        scope.launch {
            try {
                jobs.execute(id)
            } catch (error: Exception) {
                Log.e("ExportService", "Export worker stopped unexpectedly.", error)
                jobs.interrupted(id, "Export worker stopped:\n${ExportFailureDiagnostics.describe(error)}")
            } finally {
                withContext(Dispatchers.Main) {
                    if (ownedJobId == id) {
                        ownedJobId = null
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelfResult(latestStartId)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        ownedJobId?.let { jobs.interrupted(it, "Android foreground-service time limit reached") }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        ownedJobId?.let { jobs.interrupted(it, "Export service stopped before completion") }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        internal fun notification(context: Context, mode: ExportMode = ExportMode.COPY): Notification {
            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val cancel = PendingIntent.getService(
                context, 1, Intent(context, ExportService::class.java).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_corto)
                .setColor(context.getColor(R.color.corto_coral))
                .setContentTitle(if (mode == ExportMode.SIDECAR) "Corto · Saving subtitle file"
                    else context.getString(R.string.corto_export_notification))
                .setContentText("${when (mode) {
                    ExportMode.COPY -> "Sample-copy export"
                    ExportMode.RENDER -> "Rendered export"
                    ExportMode.SIDECAR -> "Subtitle sidecar export"
                }} in progress. Tap Cancel to stop and check cleanup.")
                .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
                .setProgress(0, 0, true)
                .addAction(Notification.Action.Builder(null, "Cancel", cancel).build())
                .build()
        }
        const val ACTION_START = "org.libreframe.app.START_EXPORT"
        const val ACTION_CANCEL = "org.libreframe.app.CANCEL_EXPORT"
        const val EXTRA_JOB_ID = "exportJobId"
        private const val CHANNEL_ID = "video-exports"
        private const val NOTIFICATION_ID = 1001
    }
}
