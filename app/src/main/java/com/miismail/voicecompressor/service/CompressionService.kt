package com.miismail.voicecompressor.service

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
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.miismail.voicecompressor.R
import com.miismail.voicecompressor.core.Naming
import com.miismail.voicecompressor.core.Sizes
import com.miismail.voicecompressor.encoder.Compressor
import com.miismail.voicecompressor.encoder.SourceFile
import com.miismail.voicecompressor.encoder.UnsupportedSourceException
import com.miismail.voicecompressor.storage.OutputStore
import com.miismail.voicecompressor.ui.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Runs one compression as a foreground service so it survives the user leaving the app.
 * Encodes to a temp file in the cache, applies the skip rule, then publishes to Music.
 */
class CompressionService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var lastNotifiedPercent = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                job?.cancel()
                if (job == null) stopSelf()
            }
            ACTION_START -> {
                val source = pending
                pending = null
                if (job?.isActive == true) return START_NOT_STICKY // one file at a time
                if (source == null) {
                    // Started via startForegroundService, so startForeground is mandatory
                    // even when there is nothing to do; otherwise Android crashes the app.
                    goForeground(null)
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return START_NOT_STICKY
                }
                goForeground(source)
                job = scope.launch { run(source) }
            }
            else -> stopSelf()
        }
        // If the process dies, don't restart: the source URI grant is gone with it.
        return START_NOT_STICKY
    }

    private fun goForeground(source: SourceFile?) {
        createChannels()
        val type = when {
            Build.VERSION.SDK_INT >= 35 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            else -> 0
        }
        ServiceCompat.startForeground(this, NOTIF_PROGRESS, progressNotification(source, null), type)
    }

    private suspend fun run(source: SourceFile) {
        CompressionRepository.set(CompressionState.Running(source, 0f))
        val temp = File(cacheDir, "encode.mp3.part")
        var result: CompressionState
        try {
            temp.delete()
            Compressor.compress(this, source.uri, source.tags, temp) { p ->
                CompressionRepository.set(CompressionState.Running(source, p))
                updateProgress(source, p)
            }
            val outBytes = temp.length()
            result = if (Sizes.shouldSkip(source.sizeBytes, outBytes)) {
                CompressionState.Skipped(source, outBytes)
            } else {
                // Don't let a late cancel leave a saved file reported as "cancelled".
                val saved = withContext(NonCancellable) {
                    OutputStore.publish(this@CompressionService, temp, Naming.outputFileName(source.displayName))
                }
                CompressionState.Done(source, saved, outBytes)
            }
        } catch (e: CancellationException) {
            result = CompressionState.Cancelled(source)
        } catch (e: UnsupportedSourceException) {
            result = CompressionState.Failed(source, e.message ?: "Unsupported file.")
        } catch (e: SecurityException) {
            Log.w(TAG, "permission lost", e)
            result = CompressionState.Failed(source, "Lost permission to read the file. Pick it again.")
        } catch (e: Exception) {
            Log.e(TAG, "compression failed", e)
            result = CompressionState.Failed(source, e.message ?: e.javaClass.simpleName)
        } finally {
            temp.delete()
        }
        CompressionRepository.set(result)
        finish(result)
    }

    private fun finish(result: CompressionState) {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (!CompressionRepository.uiVisible && result !is CompressionState.Cancelled) {
            postResultNotification(result)
        }
        job = null
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15 limit for long-running foreground work. Give up cleanly.
        job?.cancel()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    // ---- Notifications ----

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, getString(R.string.channel_progress), NotificationManager.IMPORTANCE_LOW),
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_RESULT, getString(R.string.channel_result), NotificationManager.IMPORTANCE_DEFAULT),
        )
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun progressNotification(source: SourceFile?, progress: Float?): Notification {
        val cancel = PendingIntent.getService(
            this, 1,
            Intent(this, CompressionService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val b = NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notif_compressing))
            .setContentText(source?.displayName)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent())
            .addAction(0, getString(R.string.cancel), cancel)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (progress == null) b.setProgress(0, 0, true) else b.setProgress(100, (progress * 100).toInt(), false)
        return b.build()
    }

    private fun updateProgress(source: SourceFile, progress: Float?) {
        val pct = progress?.let { (it * 100).toInt() } ?: -1
        if (pct == lastNotifiedPercent) return
        lastNotifiedPercent = pct
        notifySafely(NOTIF_PROGRESS, progressNotification(source, progress))
    }

    private fun postResultNotification(result: CompressionState) {
        val (title, text) = when (result) {
            is CompressionState.Done -> {
                val pct = Sizes.percentSaved(result.source.sizeBytes, result.outputBytes)
                getString(R.string.notif_done) to (result.saved.displayName + (pct?.let { " · saved $it%" } ?: ""))
            }
            is CompressionState.Skipped -> getString(R.string.notif_skipped) to result.source.displayName
            is CompressionState.Failed -> getString(R.string.notif_failed) to result.message
            else -> return
        }
        notifySafely(
            NOTIF_RESULT,
            NotificationCompat.Builder(this, CHANNEL_RESULT)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setAutoCancel(true)
                .setContentIntent(openAppIntent())
                .build(),
        )
    }

    private fun notifySafely(id: Int, n: Notification) {
        // POST_NOTIFICATIONS may be denied on Android 13+; the work continues regardless.
        if (NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            try {
                NotificationManagerCompat.from(this).notify(id, n)
            } catch (_: SecurityException) {
            }
        }
    }

    companion object {
        private const val TAG = "CompressionService"
        private const val ACTION_START = "com.miismail.voicecompressor.START"
        private const val ACTION_CANCEL = "com.miismail.voicecompressor.CANCEL"
        private const val CHANNEL_PROGRESS = "progress"
        private const val CHANNEL_RESULT = "result"
        private const val NOTIF_PROGRESS = 1
        private const val NOTIF_RESULT = 2

        /** Handed over in-process; the URI read grant travels on the start intent. */
        @Volatile private var pending: SourceFile? = null

        fun start(context: Context, source: SourceFile) {
            pending = source
            CompressionRepository.set(CompressionState.Running(source, 0f))
            NotificationManagerCompat.from(context).cancel(NOTIF_RESULT)
            val intent = Intent(context, CompressionService::class.java)
                .setAction(ACTION_START)
                .setData(source.uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancel(context: Context) {
            context.startService(Intent(context, CompressionService::class.java).setAction(ACTION_CANCEL))
        }
    }
}
