package com.goingdark.app.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.IBinder
import com.goingdark.app.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import rikka.shizuku.Shizuku

/**
 * Owns all Shizuku client state: whether the manager app is installed,
 * whether its binder is alive, whether permission was granted, and the
 * bound [IOfflineService]. Listeners are registered once from
 * GoingDarkApplication and live for the whole process.
 *
 * API names verified against dev.rikka.shizuku:api:13.1.5 and the
 * Shizuku-API demo: addBinderReceivedListenerSticky,
 * addBinderDeadListener, addRequestPermissionResultListener.
 */
class ShizukuManager(
    private val appContext: Context,
    private val log: (String) -> Unit,
) {
    val installed = MutableStateFlow(false)
    val running = MutableStateFlow(false)

    /** null = unknown (binder not received yet), true/false = permission state. */
    val permissionGranted = MutableStateFlow<Boolean?>(null)
    val service = MutableStateFlow<IOfflineService?>(null)

    @Volatile
    private var bound = false

    private val binderReceivedListener = object : Shizuku.OnBinderReceivedListener {
        override fun onBinderReceived() {
            running.value = true
            bound = false
            service.value = null
            log("Shizuku binder received (server version ${safeVersion()})")
            refreshPermission()
            if (permissionGranted.value == true) ensureBound()
        }
    }

    private val binderDeadListener = object : Shizuku.OnBinderDeadListener {
        override fun onBinderDead() {
            running.value = false
            bound = false
            service.value = null
            permissionGranted.value = null
            log("Shizuku binder dead — server stopped or restarting. Saved Going Dark state is kept; restart Shizuku to reconnect.")
        }
    }

    private val permissionResultListener = object : Shizuku.OnRequestPermissionResultListener {
        override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
            if (requestCode != REQUEST_CODE) return
            val granted = grantResult == PackageManager.PERMISSION_GRANTED
            permissionGranted.value = granted
            log(if (granted) "Shizuku permission granted" else "Shizuku permission denied by user")
            if (granted) ensureBound()
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder == null || !binder.pingBinder()) {
                bound = false
                log("OfflineService connected with a dead binder; will retry on next refresh")
                return
            }
            try {
                val connected = IOfflineService.Stub.asInterface(binder)
                service.value = connected
                bound = true
                val pid = try {
                    connected.pid
                } catch (e: Exception) {
                    -1
                }
                log("OfflineService connected (pid=$pid)")
            } catch (e: Exception) {
                bound = false
                service.value = null
                log("OfflineService binder cast failed: ${describe(e)}")
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service.value = null
            bound = false
            log("OfflineService disconnected${name?.let { " (${it.className})" } ?: ""}")
        }
    }

    fun init() {
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionResultListener)
        refreshInstalled()
        refreshRunning()
    }

    fun refreshInstalled() {
        installed.value = try {
            appContext.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        } catch (e: Exception) {
            false
        }
    }

    fun refreshRunning() {
        val alive = try {
            Shizuku.pingBinder()
        } catch (e: Exception) {
            false
        }
        running.value = alive
        if (alive) {
            refreshPermission()
            if (permissionGranted.value == true) ensureBound()
        } else {
            service.value = null
            bound = false
        }
    }

    fun refreshPermission() {
        permissionGranted.value = try {
            if (!Shizuku.pingBinder()) {
                null
            } else {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }
        } catch (e: Exception) {
            null
        }
    }

    fun requestPermission() {
        try {
            refreshRunning()
            if (!running.value) {
                log("Cannot request Shizuku permission: server is not running")
                return
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                permissionGranted.value = true
                ensureBound()
                return
            }
            Shizuku.requestPermission(REQUEST_CODE)
            log("Requested Shizuku permission")
        } catch (e: Exception) {
            log("requestPermission failed: ${describe(e)}")
        }
    }

    @Synchronized
    fun ensureBound() {
        if (bound && service.value != null) return
        if (!running.value) return
        val granted = try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (e: Exception) {
            false
        }
        permissionGranted.value = granted
        if (!granted) return
        if (service.value != null) {
            bound = true
            return
        }
        val args = Shizuku.UserServiceArgs(
            ComponentName(appContext.packageName, OfflineService::class.java.name),
        )
            .daemon(false)
            .processNameSuffix("offline_service")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
        try {
            Shizuku.bindUserService(args, serviceConnection)
            bound = true
            log("Binding OfflineService…")
        } catch (e: Exception) {
            bound = false
            log("bindUserService failed: ${describe(e)}")
        }
    }

    /** Called by the repository when a binder call dies mid-flight. */
    fun onServiceCallDied() {
        service.value = null
        bound = false
        refreshRunning()
    }

    fun launchShizukuApp(): Boolean {
        val intent = appContext.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
        if (intent == null) return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            appContext.startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
    }

    fun openShizukuDownload(playStore: Boolean) {
        val url = if (playStore) {
            "https://play.google.com/store/apps/details?id=$SHIZUKU_PACKAGE"
        } else {
            "https://github.com/RikkaApps/Shizuku/releases"
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            appContext.startActivity(intent)
        } catch (e: Exception) {
            log("Could not open Shizuku download page: ${describe(e)}")
        }
    }

    private fun safeVersion(): Int = try {
        Shizuku.getVersion()
    } catch (e: Exception) {
        -1
    }

    private fun describe(e: Throwable): String =
        "${e.javaClass.simpleName}: ${e.message?.take(300).orEmpty()}"

    companion object {
        const val REQUEST_CODE = 1001
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    }
}
