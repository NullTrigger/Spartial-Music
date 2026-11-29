/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.update

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.nodes.R
import app.nodes.core.data.GitHubReleaseChecker
import app.nodes.core.data.ReleaseUpdate
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Posts one notification per published APK version. The GitHub release check
 * runs from a persisted job twice a day and once when the app starts, so a
 * release is noticed without the user opening the About screen.
 */
@Singleton
class UpdateNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val releaseChecker: GitHubReleaseChecker,
) {
    private val mutex = Mutex()

    suspend fun notifyIfAvailable(): Boolean = mutex.withLock {
        // Do not spend a GitHub request when the result could not be shown.
        if (!canPostNotifications()) return@withLock false

        val release = try {
            releaseChecker.check()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A failed check is retried by the next scheduled run.
            return@withLock false
        }
        if (!release.updateAvailable) return@withLock false
        // A release without this flavour's APK is not actionable for this user.
        if (release.apkUrl == null) return@withLock false

        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        if (preferences.getString(KEY_NOTIFIED_VERSION, null) == release.latestVersion) {
            return@withLock false
        }
        if (!ensureChannel()) return@withLock false

        post(release, preferences)
    }

    @SuppressLint("MissingPermission")
    private fun post(release: ReleaseUpdate, preferences: SharedPreferences): Boolean {
        val target = release.apkUrl ?: release.releaseUrl
        val openRelease = Intent(Intent.ACTION_VIEW, Uri.parse(target))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val contentIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            openRelease,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = context.getString(R.string.update_notification_title, release.latestVersion)
        val body = context.getString(R.string.update_notification_body)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_update)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(context.getString(R.string.update_notification_big_text, release.latestVersion)),
            )
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        return runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
            // Recorded only after the notification was accepted, so a version
            // denied while notifications were blocked is offered again later.
            preferences.edit().putString(KEY_NOTIFIED_VERSION, release.latestVersion).apply()
            true
        }.getOrDefault(false)
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun ensureChannel(): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.update_notification_channel),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = context.getString(R.string.update_notification_channel_description)
                },
            )
            return true
        }
        // A blocked channel accepts notify() silently; leave the version unread
        // so it is offered if the user turns the channel back on.
        return existing.importance != NotificationManager.IMPORTANCE_NONE
    }

    private companion object {
        const val CHANNEL_ID = "app_updates"
        const val NOTIFICATION_ID = 0x5A17
        const val PREFERENCES = "update_notifications"
        const val KEY_NOTIFIED_VERSION = "notified_version"
    }
}
