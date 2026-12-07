package com.movie.tmdb.app.alerts

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.TaskStackBuilder
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.movie.tmdb.app.R
import com.movie.tmdb.app.TmdbApplication
import com.movie.tmdb.app.data.StreamingAlert
import com.movie.tmdb.app.ui.MainActivity
import com.movie.tmdb.app.ui.ViewActivity
import kotlinx.coroutines.CancellationException
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Once a day, checks where each "to watch" film streams in the user's country, keeps the
 * watchlist badges current, and notifies when a film becomes watchable on a (their) service.
 */
class StreamingCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as TmdbApplication).container
        val alerts = try {
            container.repository.checkStreaming()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Offline or TMDB hiccup: tomorrow's run catches up, nothing is lost meanwhile.
            return if (runAttemptCount < 2) Result.retry() else Result.success()
        }
        if (container.settings.alertsEnabled.value) {
            val region = container.settings.region.value
            alerts.forEach { notify(applicationContext, it, region) }
        }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "streaming-check"
        const val CHANNEL_ID = "streaming_alerts"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<StreamingCheckWorker>(1, TimeUnit.DAYS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun createChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.alerts_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = context.getString(R.string.alerts_channel_description) }
            context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }

        fun canNotify(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED

        private fun notify(context: Context, alert: StreamingAlert, region: String) {
            if (!canNotify(context)) return
            val services = alert.providers.mapNotNull { it.name }.joinToString(", ")
            val country = Locale("", region).displayCountry.ifBlank { region }

            val detail = Intent(context, ViewActivity::class.java)
                .putExtra(ViewActivity.EXTRA_MOVIE_ID, alert.movieId)
            val pendingIntent = TaskStackBuilder.create(context)
                .addNextIntent(Intent(context, MainActivity::class.java))
                .addNextIntent(detail)
                .getPendingIntent(
                    alert.movieId,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.alert_title, alert.title))
                .setContentText(context.getString(R.string.alert_text, services, country))
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .build()
            try {
                NotificationManagerCompat.from(context).notify(alert.movieId, notification)
            } catch (_: SecurityException) {
                // Permission revoked between the check above and now.
            }
        }
    }
}
