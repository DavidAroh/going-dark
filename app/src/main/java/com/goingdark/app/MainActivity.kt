package com.goingdark.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.goingdark.app.ui.GoingDarkApp
import com.goingdark.app.ui.GoingDarkViewModel

class MainActivity : ComponentActivity() {

    /**
     * Set when the app is opened from the offline notification's
     * "Go Online" action. Consumed once by the Compose layer.
     */
    var goOnlineRequested by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.getBooleanExtra(EXTRA_GO_ONLINE, false) == true) {
            intent.removeExtra(EXTRA_GO_ONLINE)
            goOnlineRequested = true
        }
        enableEdgeToEdge()
        setContent {
            GoingDarkRoot()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_GO_ONLINE, false)) {
            intent.removeExtra(EXTRA_GO_ONLINE)
            goOnlineRequested = true
        }
    }

    companion object {
        const val EXTRA_GO_ONLINE = "com.goingdark.app.extra.GO_ONLINE"
    }
}

@Composable
private fun GoingDarkRoot() {
    val viewModel: GoingDarkViewModel = viewModel()
    GoingDarkApp(viewModel = viewModel)
}
