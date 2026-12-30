package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ai.configureAppCheck
import com.example.background.OmniCriaTaskCoordinator
import com.example.ui.OmniCriaStudioScreen
import com.example.ui.OmniCriaViewModel
import com.example.ui.theme.OmniCriaTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure App Check with launch intent before any UI, ViewModels, or Firebase operations.
        configureAppCheck(this, intent)

        // STEP 2: Initialize background task coordinator & notification channels.
        OmniCriaTaskCoordinator.init(applicationContext)

        // STEP 3: Enable full edge-to-edge rendering.
        enableEdgeToEdge()

        setContent {
            OmniCriaTheme(darkTheme = isSystemInDarkTheme()) {
                val viewModel: OmniCriaViewModel = viewModel()
                OmniCriaStudioScreen(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        configureAppCheck(this, intent)
    }

    override fun onStart() {
        super.onStart()
        OmniCriaTaskCoordinator.setAppInForeground(true)
    }

    override fun onStop() {
        OmniCriaTaskCoordinator.setAppInForeground(false)
        super.onStop()
    }
}
