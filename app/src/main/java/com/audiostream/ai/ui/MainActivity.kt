package com.audiostream.ai.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.audiostream.ai.AudioStreamApplication
import com.audiostream.ai.ui.feeds.FeedsViewModel
import com.audiostream.ai.ui.home.HomeViewModel
import com.audiostream.ai.ui.player.PlayerViewModel
import com.audiostream.ai.ui.settings.SettingsViewModel
import com.audiostream.ai.ui.theme.AudioStreamTheme

class MainActivity : ComponentActivity() {

    private lateinit var feedsViewModel: FeedsViewModel

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Permission result handled gracefully */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        val app = application as AudioStreamApplication
        val container = app.container

        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return when {
                    modelClass.isAssignableFrom(HomeViewModel::class.java) ->
                        HomeViewModel(container.database, container.repository, container.preferences) as T
                    modelClass.isAssignableFrom(FeedsViewModel::class.java) ->
                        FeedsViewModel(container.repository) as T
                    modelClass.isAssignableFrom(SettingsViewModel::class.java) ->
                        SettingsViewModel(
                            container.preferences,
                            container.whisperModelManager,
                            container.repository,
                            container.appUpdateManager
                        ) as T
                    modelClass.isAssignableFrom(PlayerViewModel::class.java) ->
                        PlayerViewModel(
                            applicationContext,
                            container.repository,
                            container.preferences,
                            container.playbackEventBus
                        ) as T
                    else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
                }
            }
        }

        val homeViewModel = ViewModelProvider(this, factory)[HomeViewModel::class.java]
        feedsViewModel = ViewModelProvider(this, factory)[FeedsViewModel::class.java]
        val settingsViewModel = ViewModelProvider(this, factory)[SettingsViewModel::class.java]
        val playerViewModel = ViewModelProvider(this, factory)[PlayerViewModel::class.java]

        handleShareIntent(intent)

        setContent {
            AudioStreamTheme {
                AudioStreamApp(
                    homeViewModel = homeViewModel,
                    feedsViewModel = feedsViewModel,
                    settingsViewModel = settingsViewModel,
                    playerViewModel = playerViewModel
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
        val url = ShareIntentParser.extractFirstUrl(sharedText) ?: return
        feedsViewModel.addSource(url)
        // Clear action so configuration changes don't re-import the same link
        intent.action = Intent.ACTION_MAIN
    }
}
