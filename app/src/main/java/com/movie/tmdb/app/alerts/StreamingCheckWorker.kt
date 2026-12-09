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
import com.movie.tmdb.app.data.ReminderAlert
import com.movie.tmdb.app.data.ReminderKind
import com.movie.tmdb.app.data.StreamingAlert
import com.movie.tmdb.app.model.MediaType
import com.movie.tmdb.app.ui.MainActivity
import com.movie.tmdb.app.ui.ViewActivity
import kotlinx.coroutines.CancellationException
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Once a day, checks where each "to watch" title streams in the user's country, keeps the
 * watchlist badges current, and notifies when one becomes watchable on a (their) service. Then
 * it fires the release reminders that came due, re-fetches saved titles whose info is getting
 * old (TMDB's terms cap caching at six months) and drops list pages nobody opened for a month.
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
        val region = container.settings.region.value
        if (container.settings.alertsEnabled.value) {
            alerts.forEach { notify(applicationContext, it, region) }
        }
        // Reminders were asked for title by title, so the streaming-alerts switch doesn't mute them.
        try {
            container.repository.checkReminders().forEach { notifyReminder(applicationContext, it, region) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Tomorrow's run catches up; a reminder stays armed until it has fired.
        }
        // TMDB's six-month cache limit: re-fetch saved films' info as it ages, drop old list pages.
        try {
            container.repository.refreshStaleData()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Tomorrow's run picks up where this one stopped.
        }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "streaming-check"
        const val CHANNEL_ID = "streaming_alerts"
        const val REMINDER_CHANNEL_ID = "release_reminders"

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
            val reminders = NotificationChannel(
                REMINDER_CHANNEL_ID,
                context.getString(R.string.reminders_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = context.getString(R.string.reminders_channel_description) }
            context.getSystemService(NotificationManager::class.java)?.createNotificationChannels(listOf(channel, reminders))
        }

        fun canNotify(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED

        private fun notify(context: Context, alert: StreamingAlert, region: String) {
            if (!canNotify(context)) return
            val services = alert.providers.mapNotNull { it.name }.joinToString(", ")
            val country = Locale("", region).displayCountry.ifBlank { region }

            val notificationId = "${alert.type.path}:${alert.movieId}".hashCode()
            val pendingIntent = openTitle(context, alert.type, alert.movieId, notificationId)

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.alert_title, alert.title))
                .setContentText(context.getString(R.string.alert_text, services, country))
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .build()
            try {
                NotificationManagerCompat.from(context).notify(notificationId, notification)
            } catch (_: SecurityException) {
                // Permission revoked between the check above and now.
            }
        }

        private fun notifyReminder(context: Context, alert: ReminderAlert, region: String) {
            if (!canNotify(context)) return
            val country = Locale("", region).displayCountry.ifBlank { region }
            val text = when (alert.release.kind) {
                ReminderKind.CINEMA -> context.getString(R.string.reminder_cinema, country)
                ReminderKind.DIGITAL -> context.getString(R.string.reminder_digital, country)
                ReminderKind.SEASON -> alert.release.season?.takeIf { it > 0 }
                    ?.let { context.getString(R.string.reminder_season, it) }
                    ?: context.getString(R.string.reminder_new_season)
            }
            val notificationId = "remind:${alert.key}".hashCode()
            val notification = NotificationCompat.Builder(context, REMINDER_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(alert.title)
                .setContentText(text)
                .setContentIntent(openTitle(context, MediaType.from(alert.type), alert.id, notificationId))
                .setAutoCancel(true)
                .build()
            try {
                NotificationManagerCompat.from(context).notify(notificationId, notification)
            } catch (_: SecurityException) {
                // Permission revoked between the check above and now.
            }
        }

        /** Opens the title's page on top of the main screen, so Back lands in the app. */
        private fun openTitle(context: Context, type: MediaType, id: Int, requestCode: Int): PendingIntent? =
            TaskStackBuilder.create(context)
                .addNextIntent(Intent(context, MainActivity::class.java))
                .addNextIntent(ViewActivity.intent(context, type, id))
                .getPendingIntent(requestCode, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}
