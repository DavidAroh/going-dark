package com.goingdark.app.domain

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.goingdark.app.GoingDarkApplication
import com.goingdark.app.data.StateStore
import com.goingdark.app.shizuku.ShizukuManager
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class OfflineDuration(val minutes: Int, val chipLabel: String) {
    UNTIL_SWITCHED(0, "Until switched"),
    MIN_30(30, "30 min"),
    HOUR_1(60, "1 hr"),
    HOUR_2(120, "2 hr"),
    HOUR_8(480, "8 hr");

    val durationMillis: Long get() = minutes * 60_000L
}

fun computeOfflineDeadline(nowMillis: Long, duration: OfflineDuration): Long =
    if (duration.minutes <= 0) 0L else nowMillis + duration.durationMillis

fun isOfflineTimerExpired(
    intendedOffline: Boolean,
    offlineUntilMillis: Long,
    nowMillis: Long,
): Boolean = intendedOffline && offlineUntilMillis in 1..nowMillis

fun formatRemainingDuration(offlineUntilMillis: Long, nowMillis: Long): String? {
    if (offlineUntilMillis <= 0L) return null
    val remainingMs = offlineUntilMillis - nowMillis
    if (remainingMs <= 0L) return "Restoring…"
    val totalMinutes = ((remainingMs + 59_999L) / 60_000L).toInt()
    if (totalMinutes <= 1) return "1 min left"
    val hours = totalMinutes / 60
    val mins = totalMinutes % 60
    return when {
        hours <= 0 -> "$totalMinutes min left"
        mins == 0 -> if (hours == 1) "1 hr left" else "$hours hr left"
        else -> "$hours hr $mins min left"
    }
}

fun formatClockTime(epochMillis: Long): String =
    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(epochMillis))

/**
 * Coordinates the optional "Go dark for…" auto-restore timer using both an
 * exact Doze-safe [AlarmManager] wakeup and an in-process coroutine watcher.
 */
class OfflineTimerScheduler(
    private val appContext: Context,
    private val store: StateStore,
    private val shizuku: ShizukuManager,
    private val repository: OfflineRepository,
    private val scope: CoroutineScope,
) {
    private val alarmManager: AlarmManager?
        get() = appContext.getSystemService(AlarmManager::class.java)

    private val restoring = AtomicBoolean(false)
    private var countdownJob: Job? = null

    fun start() {
        scope.launch {
            combine(
                store.state
                    .map { it.intendedOffline to it.offlineUntilMillis }
                    .distinctUntilChanged(),
                shizuku.service.map { it != null }.distinctUntilChanged(),
            ) { (intendedOffline, untilMillis), serviceReady ->
                Triple(intendedOffline, untilMillis, serviceReady)
            }.collect { (intendedOffline, untilMillis, serviceReady) ->
                countdownJob?.cancel()
                countdownJob = null

                if (!intendedOffline || untilMillis <= 0L) {
                    cancelSystemAlarm()
                    return@collect
                }

                val now = System.currentTimeMillis()
                if (untilMillis <= now) {
                    cancelSystemAlarm()
                    if (serviceReady) {
                        scope.launch { triggerExpiredRestore("scheduled deadline reached") }
                    }
                    return@collect
                }

                scheduleSystemAlarm(untilMillis)
                countdownJob = scope.launch {
                    val waitMs = (untilMillis - System.currentTimeMillis()).coerceAtLeast(0L)
                    if (waitMs > 0L) delay(waitMs)
                    if (shizuku.service.value != null) {
                        triggerExpiredRestore("timer completed")
                    }
                }
            }
        }
    }

    suspend fun onAlarmFired() {
        val state = store.state.first()
        if (!isOfflineTimerExpired(state.intendedOffline, state.offlineUntilMillis, System.currentTimeMillis())) {
            return
        }
        shizuku.refreshRunning()
        var waited = 0L
        while (shizuku.service.value == null && waited < 3_500L) {
            delay(250L)
            waited += 250L
        }
        if (shizuku.service.value != null) {
            triggerExpiredRestore("alarm wakeup")
        } else {
            store.appendLog("Auto-restore timer reached while Shizuku was disconnected; will restore once Shizuku reconnects")
        }
    }

    suspend fun cancelTimer() {
        cancelSystemAlarm()
        store.setOfflineUntil(0L)
        store.appendLog("Auto-restore timer cancelled; staying offline until switched back")
    }

    private suspend fun triggerExpiredRestore(source: String) {
        if (!restoring.compareAndSet(false, true)) return
        try {
            val state = store.state.first()
            if (!isOfflineTimerExpired(state.intendedOffline, state.offlineUntilMillis, System.currentTimeMillis())) {
                return
            }
            cancelSystemAlarm()
            store.appendLog("Auto-restore ($source): time is up, restoring saved settings")
            repository.goOnline()
        } finally {
            restoring.set(false)
        }
    }

    private fun scheduleSystemAlarm(triggerAtMillis: Long) {
        val am = alarmManager ?: return
        val pi = alarmPendingIntent(create = true) ?: return
        try {
            val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
            if (canExact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            }
        } catch (_: SecurityException) {
            try {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            } catch (_: Throwable) {
            }
        }
    }

    private fun cancelSystemAlarm() {
        val am = alarmManager ?: return
        val pi = alarmPendingIntent(create = false) ?: return
        try {
            am.cancel(pi)
            pi.cancel()
        } catch (_: Throwable) {
        }
    }

    private fun alarmPendingIntent(create: Boolean): PendingIntent? {
        val intent = Intent(appContext, AutoRestoreReceiver::class.java).apply {
            action = AutoRestoreReceiver.ACTION_AUTO_RESTORE
        }
        val flags = PendingIntent.FLAG_IMMUTABLE or
            if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE
        return PendingIntent.getBroadcast(appContext, REQUEST_AUTO_RESTORE, intent, flags)
    }

    private companion object {
        const val REQUEST_AUTO_RESTORE = 2004
    }
}

class AutoRestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_AUTO_RESTORE) return
        val app = context.applicationContext as? GoingDarkApplication ?: return
        val pending = goAsync()
        app.launchBackgroundTask {
            try {
                withTimeoutOrNull(25_000L) {
                    app.offlineTimer.onAlarmFired()
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_AUTO_RESTORE = "com.goingdark.app.action.AUTO_RESTORE"
    }
}
