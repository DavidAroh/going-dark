package com.goingdark.app

import android.app.Application
import com.goingdark.app.data.StateStore
import com.goingdark.app.domain.OfflineGuard
import com.goingdark.app.domain.OfflineRepository
import com.goingdark.app.domain.OfflineTimerScheduler
import com.goingdark.app.domain.OpResult
import com.goingdark.app.notification.OfflineNotifier
import com.goingdark.app.shizuku.ShizukuManager
import com.goingdark.app.tile.GoingDarkTileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class GoingDarkApplication : Application() {

    lateinit var stateStore: StateStore
        private set

    lateinit var shizukuManager: ShizukuManager
        private set

    lateinit var offlineRepository: OfflineRepository
        private set

    lateinit var offlineGuard: OfflineGuard
        private set

    lateinit var offlineTimer: OfflineTimerScheduler
        private set

    lateinit var offlineNotifier: OfflineNotifier
        private set

    /** True while offline when Android blocks posting the ongoing notice. */
    val notificationBlocked = MutableStateFlow(false)

    /** Latest background operation failure (e.g. from the Quick Settings tile) for Home to display. */
    val backgroundOpResult = MutableStateFlow<OpResult?>(null)

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var lastNotifiedOffline: Boolean? = null

    @Volatile
    private var lastNotifiedDesc: String? = null

    @Volatile
    private var lastNotifiedUntil: Long? = null

    override fun onCreate() {
        super.onCreate()
        stateStore = StateStore(applicationContext)
        offlineNotifier = OfflineNotifier(applicationContext)
        shizukuManager = ShizukuManager(applicationContext) { message ->
            appScope.launch { stateStore.appendLog(message) }
        }
        offlineRepository = OfflineRepository(applicationContext, stateStore, shizukuManager)
        offlineGuard = OfflineGuard(
            appContext = applicationContext,
            store = stateStore,
            shizuku = shizukuManager,
            repository = offlineRepository,
            scope = appScope,
        )
        offlineTimer = OfflineTimerScheduler(
            appContext = applicationContext,
            store = stateStore,
            shizuku = shizukuManager,
            repository = offlineRepository,
            scope = appScope,
        )
        shizukuManager.init()
        offlineGuard.start()
        offlineTimer.start()
        startStatusSync()
        appScope.launch { stateStore.appendLog("Going Dark started") }
    }

    fun launchBackgroundTask(block: suspend () -> Unit) {
        appScope.launch { block() }
    }

    suspend fun refreshNotificationSync(force: Boolean) {
        val state = stateStore.state.first()
        syncNotification(
            offline = state.intendedOffline,
            snapshotDescription = state.snapshot?.describe(),
            offlineUntilMillis = state.offlineUntilMillis,
            force = force,
        )
    }

    suspend fun runTileGoOffline(): OpResult {
        shizukuManager.ensureBound()
        val result = offlineRepository.goOffline()
        if (!result.success) backgroundOpResult.value = result else backgroundOpResult.value = null
        GoingDarkTileService.requestSync(applicationContext)
        return result
    }

    suspend fun runTileGoOnline(): OpResult {
        shizukuManager.ensureBound()
        val result = offlineRepository.goOnline()
        if (!result.success) backgroundOpResult.value = result else backgroundOpResult.value = null
        GoingDarkTileService.requestSync(applicationContext)
        return result
    }

    private fun startStatusSync() {
        appScope.launch {
            stateStore.state.collect { state ->
                syncNotification(
                    offline = state.intendedOffline,
                    snapshotDescription = state.snapshot?.describe(),
                    offlineUntilMillis = state.offlineUntilMillis,
                    force = false,
                )
            }
        }
        appScope.launch {
            combine(
                stateStore.state,
                shizukuManager.installed,
                shizukuManager.running,
                shizukuManager.permissionGranted,
                offlineRepository.operationRunning,
            ) { persisted, installed, running, permission, busy ->
                listOf(
                    persisted.intendedOffline,
                    persisted.recoveryPending,
                    persisted.offlineUntilMillis,
                    installed,
                    running,
                    permission,
                    busy,
                )
            }.distinctUntilChanged().collect {
                GoingDarkTileService.requestSync(applicationContext)
            }
        }
    }

    private fun syncNotification(
        offline: Boolean,
        snapshotDescription: String?,
        offlineUntilMillis: Long,
        force: Boolean,
    ) {
        if (!offline) {
            if (lastNotifiedOffline != false || force) {
                offlineNotifier.hide()
                if (lastNotifiedOffline == true) {
                    appScope.launch { stateStore.appendLog("Fixed offline notice removed") }
                }
            }
            lastNotifiedOffline = false
            lastNotifiedDesc = null
            lastNotifiedUntil = null
            notificationBlocked.value = false
            return
        }
        if (!force &&
            lastNotifiedOffline == true &&
            lastNotifiedDesc == snapshotDescription &&
            lastNotifiedUntil == offlineUntilMillis
        ) {
            return
        }
        if (offlineNotifier.canPost()) {
            offlineNotifier.showOffline(snapshotDescription, offlineUntilMillis)
            notificationBlocked.value = false
            if (lastNotifiedOffline != true) {
                appScope.launch { stateStore.appendLog("Fixed offline notice posted") }
            }
        } else {
            notificationBlocked.value = true
        }
        lastNotifiedOffline = true
        lastNotifiedDesc = snapshotDescription
        lastNotifiedUntil = offlineUntilMillis
    }
}
