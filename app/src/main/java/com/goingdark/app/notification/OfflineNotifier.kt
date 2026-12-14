package com.goingdark.app.notification

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.goingdark.app.MainActivity
import com.goingdark.app.R
import com.goingdark.app.domain.formatClockTime

/**
 * The fixed (ongoing) notification shown while Going Dark considers the
 * phone offline. It cannot be dismissed while it is posted
 * (setOngoing(true)); tapping it opens the app, and its action asks the
 * app to go back online.
 *
 * Android 13+ requires the POST_NOTIFICATIONS runtime permission before
 * anything can be posted. [canPost] is checked live every time.
 *
 * Note: since Android 14 the system lets users swipe away even ongoing
 * notifications (foreground-service notifications excepted). Going Dark
 * re-posts this notice whenever the app comes to the foreground while
 * offline, so a dismissed notice returns next time the app is opened.
 */
class OfflineNotifier(private val appContext: Context) {

    private val notificationManager: NotificationManager
        get() = appContext.getSystemService(NotificationManager::class.java)

    fun canPost(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED

    fun needsPermissionRequest(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !canPost()

    fun showOffline(snapshotDescription: String?, offlineUntilMillis: Long = 0L) {
        if (!canPost()) return
        ensureChannel()

        val openIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            appContext,
            REQUEST_OPEN,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val onlineIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_GO_ONLINE, true)
        }
        val onlinePendingIntent = PendingIntent.getActivity(
            appContext,
            REQUEST_GO_ONLINE,
            onlineIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val activeTimer = offlineUntilMillis > System.currentTimeMillis()
        val title = if (activeTimer) {
            "Going Dark · Offline until ${formatClockTime(offlineUntilMillis)}"
        } else {
            "Going Dark · Offline mode"
        }
        val savedText = snapshotDescription?.let {
            " Tap Go Online to restore exactly: $it."
        }.orEmpty()
        val bigText = "Wi-Fi and mobile data stay off until you go online. Emergency calls may not work." + savedText

        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_goingdark)
            .setContentTitle(title)
            .setContentText("Open Going Dark to check connections or restore settings")
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(contentPendingIntent)
            .addAction(R.drawable.ic_stat_goingdark, "Go Online", onlinePendingIntent)
            .build()

        try {
            notificationManager.notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            // Permission raced away between check and post; the ViewModel
            // surfaces the blocked state instead of crashing.
        }
    }

    fun hide() {
        notificationManager.cancel(NOTIFICATION_ID)
    }

    private fun ensureChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Offline status",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Fixed notice shown while Going Dark has the phone offline"
            setShowBadge(false)
        }
        if (notificationManager.getNotificationChannel(CHANNEL_ID) == null) {
            notificationManager.createNotificationChannel(channel)
        }
    }

    private companion object {
        const val CHANNEL_ID = "going_dark_offline"
        const val NOTIFICATION_ID = 1007
        const val REQUEST_OPEN = 0
        const val REQUEST_GO_ONLINE = 1
    }
}
