package com.goingdark.app.tile

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.goingdark.app.GoingDarkApplication
import com.goingdark.app.MainActivity
import com.goingdark.app.R
import com.goingdark.app.data.PersistedState
import com.goingdark.app.domain.formatClockTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Quick Settings tile for checking reachability and toggling Going Dark
 * directly from the system shade.
 *
 * - First-ever offline activation opens Going Dark with the confirmation
 *   sheet ready so the user sees the emergency-calls warning and grants
 *   notification access.
 * - Subsequent taps toggle Offline <-> Online in place (after device unlock).
 * - Long-pressing the tile opens Going Dark via QS_TILE_PREFERENCES.
 */
class GoingDarkTileService : TileService() {

    private var listenScope: CoroutineScope? = null

    private val app: GoingDarkApplication
        get() = applicationContext as GoingDarkApplication

    override fun onStartListening() {
        super.onStartListening()
        listenScope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        listenScope = scope

        app.shizukuManager.refreshInstalled()
        app.shizukuManager.refreshRunning()

        scope.launch {
            combine(
                app.stateStore.state,
                app.shizukuManager.installed,
                app.shizukuManager.running,
                app.shizukuManager.permissionGranted,
                app.offlineRepository.operationRunning,
            ) { persisted, installed, running, permission, busy ->
                TileSnapshot(
                    persisted = persisted,
                    shizukuReady = installed && running && permission == true,
                    busy = busy,
                )
            }.collect { snap ->
                renderTile(snap)
            }
        }
    }

    override fun onStopListening() {
        listenScope?.cancel()
        listenScope = null
        super.onStopListening()
    }

    override fun onDestroy() {
        listenScope?.cancel()
        listenScope = null
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        val action = Runnable { handleUnlockedTap() }
        if (isLocked) {
            unlockAndRun(action)
        } else {
            action.run()
        }
    }

    private fun handleUnlockedTap() {
        if (app.offlineRepository.operationRunning.value) return

        app.shizukuManager.refreshInstalled()
        app.shizukuManager.refreshRunning()
        val shizukuReady = app.shizukuManager.installed.value &&
            app.shizukuManager.running.value &&
            app.shizukuManager.permissionGranted.value == true

        if (!shizukuReady) {
            openAppAndCollapse(promptGoOffline = false)
            return
        }

        app.launchBackgroundTask {
            val persisted = app.stateStore.state.first()
            if (persisted.intendedOffline || persisted.recoveryPending) {
                updateTileBusy(active = false, subtitle = "Restoring…")
                val result = app.runTileGoOnline()
                if (!result.success) {
                    openAppAndCollapse(promptGoOffline = false)
                }
            } else {
                val needsFirstPrompt = !persisted.offlineWarningAcknowledged ||
                    app.offlineNotifier.needsPermissionRequest()
                if (needsFirstPrompt) {
                    openAppAndCollapse(promptGoOffline = true)
                } else {
                    updateTileBusy(active = true, subtitle = "Switching…")
                    val result = app.runTileGoOffline()
                    if (!result.success) {
                        openAppAndCollapse(promptGoOffline = false)
                    }
                }
            }
        }
    }

    private fun renderTile(snap: TileSnapshot) {
        val tile = qsTile ?: return
        tile.label = getString(R.string.app_name)

        when {
            snap.busy -> {
                val goingOnline = snap.persisted.intendedOffline || snap.persisted.recoveryPending
                tile.state = if (goingOnline) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
                tile.icon = Icon.createWithResource(
                    this,
                    if (goingOnline) R.drawable.ic_qs_goingdark else R.drawable.ic_qs_goingdark_active,
                )
                tile.subtitle = if (goingOnline) "Restoring…" else "Switching…"
            }
            !snap.shizukuReady -> {
                tile.state = Tile.STATE_INACTIVE
                tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_goingdark)
                tile.subtitle = if (snap.persisted.intendedOffline || snap.persisted.snapshot != null) {
                    "Reconnect Shizuku"
                } else {
                    "Setup needed"
                }
            }
            snap.persisted.intendedOffline -> {
                tile.state = Tile.STATE_ACTIVE
                tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_goingdark_active)
                val until = snap.persisted.offlineUntilMillis
                tile.subtitle = if (until > System.currentTimeMillis()) {
                    "Until ${formatClockTime(until)}"
                } else {
                    "Offline"
                }
            }
            snap.persisted.recoveryPending -> {
                tile.state = Tile.STATE_INACTIVE
                tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_goingdark)
                tile.subtitle = "Tap to restore"
            }
            else -> {
                tile.state = Tile.STATE_INACTIVE
                tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_goingdark)
                tile.subtitle = "Online"
            }
        }
        tile.updateTile()
    }

    private fun updateTileBusy(active: Boolean, subtitle: String) {
        val tile = qsTile ?: return
        tile.label = getString(R.string.app_name)
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon = Icon.createWithResource(
            this,
            if (active) R.drawable.ic_qs_goingdark_active else R.drawable.ic_qs_goingdark,
        )
        tile.subtitle = subtitle
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openAppAndCollapse(promptGoOffline: Boolean) {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (promptGoOffline) {
                putExtra(MainActivity.EXTRA_PROMPT_GO_OFFLINE, true)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val requestCode = if (promptGoOffline) 3011 else 3010
            val pendingIntent = PendingIntent.getActivity(
                this,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private data class TileSnapshot(
        val persisted: PersistedState,
        val shizukuReady: Boolean,
        val busy: Boolean,
    )

    companion object {
        fun requestSync(context: Context) {
            try {
                requestListeningState(
                    context,
                    ComponentName(context, GoingDarkTileService::class.java),
                )
            } catch (_: Throwable) {
            }
        }
    }
}
