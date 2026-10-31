package com.example.concentrato.presentation

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.wear.ambient.AmbientLifecycleObserver

class MainActivity : ComponentActivity() {

    private val viewModel: TimerViewModel by viewModels()
    private val ambientState = AmbientState()
    private val ambientObserver = AmbientLifecycleObserver(this, ambientState)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        lifecycle.addObserver(ambientObserver)
        if (savedInstanceState == null) handleCommand(intent)

        setContent {
            CompositionLocalProvider(LocalAmbient provides ambientState) {
                ConcentratoUi(viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleCommand(intent)
    }

    private fun handleCommand(intent: Intent?) {
        val command = intent?.getStringExtra(EXTRA_COMMAND) ?: return
        intent.removeExtra(EXTRA_COMMAND)
        viewModel.command(command)
    }

    companion object {
        const val EXTRA_COMMAND = "command"
        const val ACTION_OPEN = "open"
        const val ACTION_START = "start"
        const val ACTION_TOGGLE = "toggle"
        const val ACTION_RESUME = "resume"
    }
}
