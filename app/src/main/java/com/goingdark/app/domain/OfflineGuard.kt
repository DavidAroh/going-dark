package com.goingdark.app.domain

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.goingdark.app.data.StateStore
import com.goingdark.app.shizuku.ShizukuManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Event-driven in-process companion to [OfflineService]'s shell-level guard.
 *
 * While Going Dark holds the phone in verified offline mode (`intendedOffline`),
 * listens for system `wifi_on`, `mobile_data*`, and `WIFI_STATE_CHANGED` events
 * so tapping Wi-Fi or Mobile data in Android Quick Settings is caught within
 * milliseconds and switched straight back off until the user goes online.
 */
class OfflineGuard(
    private val appContext: Context,
    private val store: StateStore,
    private val shizuku: ShizukuManager,
    private val repository: OfflineRepository,
    private val scope: CoroutineScope,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val _enforcementTick = MutableStateFlow(0L)
    val enforcementTick: StateFlow<Long> = _enforcementTick

    @Volatile
    private var watching = false
    private var enforceJob: Job? = null

    private val settingsObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            if (!watching) return
            val key = uri?.lastPathSegment
            val wifiChanged = key == null || key == Settings.Global.WIFI_ON
            val dataChanged = key == null || key.startsWith("mobile_data")
            if (!wifiChanged && !dataChanged) return

            val wifiVal = readGlobalInt(Settings.Global.WIFI_ON)
            val wifiOn = wifiVal == 1 || wifiVal == 2
            val dataOn = readGlobalInt("mobile_data") == 1
            if (wifiOn || dataOn) {
                triggerEnforce("Quick Settings toggle", forceWifiOff = wifiOn, forceDataOff = dataOn)
            }
        }
    }

    private val wifiReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!watching) return
            if (intent?.action != WifiManager.WIFI_STATE_CHANGED_ACTION) return
            val state = intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, WifiManager.WIFI_STATE_UNKNOWN)
            if (isWifiStateTurningOnOrOn(state)) {
                triggerEnforce("Wi-Fi enabling", forceWifiOff = true, forceDataOff = false)
            }
        }
    }

    fun start() {
        scope.launch {
            combine(
                store.state.map { it.intendedOffline }.distinctUntilChanged(),
                shizuku.service,
            ) { intendedOffline, svc ->
                intendedOffline to (svc != null)
            }.collect { (intendedOffline, serviceReady) ->
                if (intendedOffline) {
                    registerWatchers()
                    if (serviceReady) {
                        val wifiVal = readGlobalInt(Settings.Global.WIFI_ON)
                        triggerEnforce(
                            reason = "offline session active",
                            forceWifiOff = wifiVal == 1 || wifiVal == 2,
                            forceDataOff = readGlobalInt("mobile_data") == 1,
                        )
                    }
                } else {
                    unregisterWatchers()
                    if (serviceReady) {
                        repository.syncOfflineLockDisarmed()
                    }
                }
            }
        }
    }

    private fun triggerEnforce(reason: String, forceWifiOff: Boolean, forceDataOff: Boolean) {
        if (enforceJob?.isActive == true && !forceWifiOff && !forceDataOff) return
        enforceJob = scope.launch {
            repository.enforceOfflineNow(
                reason = reason,
                forceWifiOff = forceWifiOff,
                forceDataOff = forceDataOff,
            )
            _enforcementTick.value = _enforcementTick.value + 1L
        }
    }

    @Synchronized
    private fun registerWatchers() {
        if (watching) return
        watching = true
        try {
            appContext.contentResolver.registerContentObserver(
                Settings.Global.CONTENT_URI,
                true,
                settingsObserver,
            )
        } catch (_: Throwable) {
        }
        try {
            ContextCompat.registerReceiver(
                appContext,
                wifiReceiver,
                IntentFilter(WifiManager.WIFI_STATE_CHANGED_ACTION),
                ContextCompat.RECEIVER_EXPORTED,
            )
        } catch (_: Throwable) {
        }
    }

    @Synchronized
    private fun unregisterWatchers() {
        if (!watching) return
        watching = false
        try {
            appContext.contentResolver.unregisterContentObserver(settingsObserver)
        } catch (_: Throwable) {
        }
        try {
            appContext.unregisterReceiver(wifiReceiver)
        } catch (_: Throwable) {
        }
    }

    private fun readGlobalInt(key: String): Int = try {
        Settings.Global.getInt(appContext.contentResolver, key)
    } catch (_: Throwable) {
        0
    }
}
