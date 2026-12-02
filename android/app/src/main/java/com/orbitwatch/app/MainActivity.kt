package com.orbitwatch.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.orbitwatch.app.notifications.Notifications
import com.orbitwatch.app.ui.nav.AppNav
import com.orbitwatch.app.ui.theme.OrbitWatchTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    // Set when the user taps a pass notification; consumed by the navigation graph.
    private var pendingPassId by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingPassId = intent?.getStringExtra(Notifications.EXTRA_PASS_ID)
        setContent {
            OrbitWatchTheme {
                AppNav(pendingPassId = pendingPassId, onPendingPassConsumed = { pendingPassId = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingPassId = intent.getStringExtra(Notifications.EXTRA_PASS_ID)
    }
}
