package com.goingdark.app

import android.app.Application
import com.goingdark.app.data.StateStore
import com.goingdark.app.shizuku.ShizukuManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class GoingDarkApplication : Application() {

    lateinit var stateStore: StateStore
        private set

    lateinit var shizukuManager: ShizukuManager
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        stateStore = StateStore(applicationContext)
        shizukuManager = ShizukuManager(applicationContext) { message ->
            appScope.launch { stateStore.appendLog(message) }
        }
        shizukuManager.init()
        appScope.launch { stateStore.appendLog("Going Dark started") }
    }
}
