package com.goingdark.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.goingdark.app.BuildConfig
import com.goingdark.app.GoingDarkApplication
import com.goingdark.app.data.PersistedState
import com.goingdark.app.domain.ActualState
import com.goingdark.app.domain.OfflineRepository
import com.goingdark.app.domain.OpResult
import com.goingdark.app.domain.UpdateInfo
import com.goingdark.app.domain.UpdateManager
import com.goingdark.app.domain.UpdateUiState
import com.goingdark.app.notification.OfflineNotifier
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ShizukuUiState(
    val installed: Boolean = false,
    val running: Boolean = false,
    val permissionGranted: Boolean? = null,
    val serviceConnected: Boolean = false,
) {
    val ready: Boolean get() = installed && running && permissionGranted == true
}

class GoingDarkViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as GoingDarkApplication
    private val repository = app.offlineRepository
    private val notifier = OfflineNotifier(application)

    val persisted: StateFlow<PersistedState> = app.stateStore.state
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PersistedState())

    val shizuku: StateFlow<ShizukuUiState> = combine(
        app.shizukuManager.installed,
        app.shizukuManager.running,
        app.shizukuManager.permissionGranted,
        app.shizukuManager.service,
    ) { installed, running, permission, service ->
        ShizukuUiState(
            installed = installed,
            running = running,
            permissionGranted = permission,
            serviceConnected = service != null,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ShizukuUiState())

    val actual = MutableStateFlow<ActualState?>(null)
    val busy = MutableStateFlow(false)
    val busyStep = MutableStateFlow<String?>(null)
    val lastResult = MutableStateFlow<OpResult?>(null)

    /** True while offline but Android will not let us post the fixed notice. */
    val notificationBlocked = MutableStateFlow(false)

    val updateState = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val canInstallPackages = MutableStateFlow(false)

    /** Result line for manual checks (shown on the debug screen). */
    val manualUpdateMessage = MutableStateFlow<String?>(null)

    private var refreshJob: Job? = null
    private var downloadJob: Job? = null
    private var downloaded: Pair<String, File>? = null

    @Volatile
    private var lastNotifiedOffline: Boolean? = null

    @Volatile
    private var lastNotifiedDesc: String? = null

    init {
        // Refresh actual state whenever the service (re)connects…
        viewModelScope.launch {
            app.shizukuManager.service.collect { svc ->
                if (svc != null) refreshActual() else actual.value = null
            }
        }
        // Keep the fixed offline notice in step with the persisted intent:
        // shown after a verified Go Offline, removed after a verified
        // Go Online (or a manual discard in Diagnostics).
        viewModelScope.launch {
            app.stateStore.state.collect { state ->
                syncNotification(state.intendedOffline, state.snapshot?.describe(), force = false)
            }
        }
        // Refresh whenever the background offline guard snaps Wi-Fi or data back off.
        viewModelScope.launch {
            app.offlineGuard.enforcementTick.collect { tick ->
                if (tick > 0L && !busy.value) refreshActual()
            }
        }
        // …and periodically while the ViewModel lives, so changes made in
        // system Settings are reflected without reopening the app.
        viewModelScope.launch {
            while (true) {
                if (!busy.value) refreshActual()
                delay(REFRESH_INTERVAL_MS)
            }
        }
        refreshActual()
        refreshCanInstall()
        autoCheckForUpdates()
    }


    fun refreshActual() {
        if (busy.value) return
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            actual.value = repository.readAndEnforceActual()
        }
    }

    fun refreshShizuku() {
        app.shizukuManager.refreshInstalled()
        app.shizukuManager.refreshRunning()
        refreshActual()
        refreshCanInstall()
        // Re-check the notice too: permission may have been granted in
        // system Settings, or the shade notice dismissed (Android 14+).
        viewModelScope.launch {
            val state = app.stateStore.state.first()
            syncNotification(state.intendedOffline, state.snapshot?.describe(), force = true)
        }
    }

    /** Live check used before Go Offline so the UI can ask first. */
    fun needsNotificationPermission(): Boolean = notifier.needsPermissionRequest()

    fun onNotificationPermissionResult(granted: Boolean) {
        viewModelScope.launch {
            app.stateStore.appendLog(
                if (granted) "Notifications permission granted" else "Notifications permission denied — offline notice cannot be shown",
            )
            val state = app.stateStore.state.first()
            syncNotification(state.intendedOffline, state.snapshot?.describe(), force = true)
        }
    }

    private fun syncNotification(offline: Boolean, snapshotDescription: String?, force: Boolean) {
        if (!offline) {
            if (lastNotifiedOffline != false || force) {
                notifier.hide()
                if (lastNotifiedOffline == true) {
                    viewModelScope.launch { app.stateStore.appendLog("Fixed offline notice removed") }
                }
            }
            lastNotifiedOffline = false
            lastNotifiedDesc = null
            notificationBlocked.value = false
            return
        }
        if (!force && lastNotifiedOffline == true && lastNotifiedDesc == snapshotDescription) return
        if (notifier.canPost()) {
            notifier.showOffline(snapshotDescription)
            notificationBlocked.value = false
            if (lastNotifiedOffline != true) {
                viewModelScope.launch { app.stateStore.appendLog("Fixed offline notice posted") }
            }
        } else {
            notificationBlocked.value = true
        }
        lastNotifiedOffline = true
        lastNotifiedDesc = snapshotDescription
    }

    fun requestPermission() {
        app.shizukuManager.requestPermission()
    }

    fun openShizukuApp() {
        app.shizukuManager.launchShizukuApp()
    }

    fun openShizukuDownload(playStore: Boolean) {
        app.shizukuManager.openShizukuDownload(playStore)
    }

    fun goOffline() {
        if (busy.value) return
        runOp { onStep -> repository.goOffline(onStep) }
    }

    fun goOnline() {
        if (busy.value) return
        runOp { onStep -> repository.goOnline(onStep) }
    }

    fun debugSetRadio(turnOn: Boolean) {
        if (busy.value) return
        runOp { onStep -> repository.debugSetRadio(turnOn, onStep) }
    }

    // ------------------------------------------------------------------
    // In-app updates
    // ------------------------------------------------------------------

    fun refreshCanInstall() {
        canInstallPackages.value = UpdateManager.canInstallPackages(getApplication())
    }

    private fun autoCheckForUpdates() {
        if (!UpdateManager.isConfigured()) return
        viewModelScope.launch {
            val persisted = app.stateStore.state.first()
            val now = System.currentTimeMillis()
            if (now - persisted.lastUpdateCheckAt < UPDATE_CHECK_INTERVAL_MS) return@launch
            app.stateStore.setLastUpdateCheckAt(now)
            updateState.value = UpdateUiState.Checking
            try {
                val info = UpdateManager.fetchLatest()
                if (info == null || !UpdateManager.isNewer(info)) {
                    updateState.value = UpdateUiState.Idle
                    return@launch
                }
                if (!info.mandatory && info.key == persisted.dismissedUpdateKey) {
                    updateState.value = UpdateUiState.Idle
                    return@launch
                }
                showAvailable(info)
            } catch (e: CancellationException) {
                updateState.value = UpdateUiState.Idle
                throw e
            } catch (e: Exception) {
                updateState.value = UpdateUiState.Idle
                app.stateStore.appendLog("Auto update check failed: ${e.javaClass.simpleName}: ${e.message ?: "see manifest URL"}")
            }
        }
    }

    fun checkForUpdatesManually() {
        if (updateState.value is UpdateUiState.Downloading) return
        if (!UpdateManager.isConfigured()) {
            manualUpdateMessage.value =
                "Update checks are not configured. Set UPDATE_MANIFEST_URL in app/build.gradle.kts."
            return
        }
        manualUpdateMessage.value = null
        updateState.value = UpdateUiState.Checking
        viewModelScope.launch {
            app.stateStore.setLastUpdateCheckAt(System.currentTimeMillis())
            try {
                val info = UpdateManager.fetchLatest()
                when {
                    info == null -> {
                        updateState.value = UpdateUiState.Idle
                        manualUpdateMessage.value = "Couldn’t read update information from the server."
                    }
                    !UpdateManager.isNewer(info) -> {
                        updateState.value = UpdateUiState.Idle
                        manualUpdateMessage.value = "You’re up to date (${BuildConfig.VERSION_NAME})."
                    }
                    else -> {
                        manualUpdateMessage.value = "Version ${info.versionName} is available."
                        showAvailable(info)
                    }
                }
            } catch (e: CancellationException) {
                updateState.value = UpdateUiState.Idle
                throw e
            } catch (e: Exception) {
                updateState.value = UpdateUiState.Idle
                val message = "Couldn’t check for updates: ${e.message ?: e.javaClass.simpleName}"
                manualUpdateMessage.value = message
                app.stateStore.appendLog(message)
            }
        }
    }

    private fun showAvailable(info: UpdateInfo) {
        val existing = downloaded
        updateState.value = if (existing != null && existing.first == info.key) {
            UpdateUiState.Downloaded(info, existing.second)
        } else {
            UpdateUiState.Available(info)
        }
    }

    fun startUpdateDownload() {
        val info = (updateState.value as? UpdateUiState.Available)?.info ?: return
        updateState.value = UpdateUiState.Downloading(info, 0)
        downloadJob = viewModelScope.launch {
            try {
                val file = UpdateManager.downloadApk(getApplication(), info) { percent ->
                    val current = updateState.value
                    if (current is UpdateUiState.Downloading) {
                        updateState.value = UpdateUiState.Downloading(info, percent)
                    }
                }
                downloaded = info.key to file
                refreshCanInstall()
                updateState.value = UpdateUiState.Downloaded(info, file)
                app.stateStore.appendLog("Update ${info.versionName} downloaded; ready to install")
            } catch (e: CancellationException) {
                updateState.value = UpdateUiState.Available(info)
                throw e
            } catch (e: Exception) {
                val message = "Download failed: ${e.message ?: e.javaClass.simpleName}"
                updateState.value = UpdateUiState.Failed(message, info)
                app.stateStore.appendLog(message)
            }
        }
    }

    fun cancelUpdateDownload() {
        downloadJob?.cancel()
    }

    fun installUpdate() {
        val state = updateState.value as? UpdateUiState.Downloaded ?: return
        val context = getApplication<android.app.Application>()
        if (!UpdateManager.canInstallPackages(context)) {
            try {
                context.startActivity(UpdateManager.installPermissionIntent(context))
            } catch (e: Exception) {
                manualUpdateMessage.value = "Couldn’t open install settings: ${e.message ?: "unknown error"}"
            }
            refreshCanInstall()
            return
        }
        try {
            context.startActivity(UpdateManager.installIntent(context, state.file))
        } catch (e: Exception) {
            updateState.value = UpdateUiState.Failed(
                "Couldn’t open the installer: ${e.message ?: e.javaClass.simpleName}",
                state.info,
            )
        }
    }

    fun dismissUpdate() {
        if (updateState.value is UpdateUiState.Failed) {
            updateState.value = UpdateUiState.Idle
            return
        }
        val info = when (val state = updateState.value) {
            is UpdateUiState.Available -> state.info
            is UpdateUiState.Downloaded -> state.info
            else -> null
        } ?: return
        if (info.mandatory) return
        viewModelScope.launch { app.stateStore.setDismissedUpdate(info.key) }
        updateState.value = UpdateUiState.Idle
    }

    fun retryUpdate() {
        val state = updateState.value as? UpdateUiState.Failed ?: return
        val info = state.info
        updateState.value = if (info != null) UpdateUiState.Available(info) else UpdateUiState.Idle
        if (info != null) startUpdateDownloadFromAvailable(info)
    }

    private fun startUpdateDownloadFromAvailable(info: UpdateInfo) {
        updateState.value = UpdateUiState.Available(info)
        startUpdateDownload()
    }

    fun discardSavedState() {
        viewModelScope.launch {
            repository.discardSnapshot()
            lastResult.value = OpResult(
                success = true,
                headline = "Saved settings discarded. Going Dark no longer considers this phone offline.",
            )
            refreshActual()
        }
    }

    fun clearLog() {
        viewModelScope.launch { app.stateStore.clearLog() }
    }

    fun dismissResult() {
        lastResult.value = null
    }

    private fun runOp(block: suspend ((String) -> Unit) -> OpResult) {
        refreshJob?.cancel()
        busy.value = true
        busyStep.value = "Working…"
        lastResult.value = null
        viewModelScope.launch {
            try {
                val result = block { step -> busyStep.value = step }
                lastResult.value = result
            } catch (e: Exception) {
                lastResult.value = OpResult(
                    success = false,
                    headline = "Unexpected error: ${e.javaClass.simpleName}: ${e.message ?: "see debug log"}",
                )
                app.stateStore.appendLog("Unhandled error: ${e.javaClass.name}: ${e.message}")
            } finally {
                try {
                    actual.value = repository.readActual()
                } finally {
                    busyStep.value = null
                    busy.value = false
                }
            }
        }
    }

    private companion object {
        const val REFRESH_INTERVAL_MS = 10_000L
        const val UPDATE_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L
    }
}
