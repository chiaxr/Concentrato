package com.example.concentrato.presentation

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import com.example.concentrato.presentation.theme.ConcentratoTheme
import com.example.concentrato.timer.Mode
import com.example.concentrato.timer.TimerEngine
import kotlinx.coroutines.delay

private object Routes {
    const val HOME = "home"
    const val SETTINGS = "settings"
    const val EDIT = "edit/{field}"
    const val TIME_LEFT = "time/{clock}"
}

@Composable
fun ConcentratoUi(viewModel: TimerViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ConcentratoTheme {
        AppScaffold {
            if (!state.loaded) return@AppScaffold
            NotificationPermissionRequest(sessionActive = state.session != null, onGranted = viewModel::reapplyEffects)

            // When a countdown reaches zero while the app is open, persist the transition (and
            // alert) right away instead of waiting for the alarm.
            val boundary = state.session?.let(TimerEngine::nextBoundary)
            LaunchedEffect(boundary) {
                if (boundary == null) return@LaunchedEffect
                delay((boundary - viewModel.now()).coerceAtLeast(0) + 20)
                viewModel.refresh()
            }

            val nav = rememberSwipeDismissableNavController()
            // Opening from the tile or a notification should land on the timer, not on whatever
            // screen was left open.
            LaunchedEffect(viewModel.homeRequests) {
                if (viewModel.homeRequests > 0) nav.popBackStack(Routes.HOME, inclusive = false)
            }
            SwipeDismissableNavHost(navController = nav, startDestination = Routes.HOME) {
                composable(Routes.HOME) {
                    HomeScreen(
                        state, viewModel,
                        onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                        onEditTime = { clock -> nav.navigate("time/${clock.name}") },
                    )
                }
                composable(Routes.SETTINGS) {
                    SettingsScreen(state, viewModel, onEdit = { field -> nav.navigate("edit/${field.name}") })
                }
                composable(Routes.EDIT) { entry ->
                    val field = entry.arguments?.getString("field")?.let { name ->
                        SettingField.entries.firstOrNull { it.name == name }
                    } ?: SettingField.FOCUS
                    SettingPickerScreen(state, viewModel, field, onDone = { nav.popBackStack() })
                }
                composable(Routes.TIME_LEFT) { entry ->
                    val clock = if (entry.arguments?.getString("clock") == Mode.REST.name) Mode.REST else Mode.FOCUS
                    // Popping to home, not one step: the screen can close itself (when the clock
                    // stops being editable) and be dismissed by the user in the same moment.
                    TimeLeftPickerScreen(state, viewModel, clock, onDone = { nav.popBackStack(Routes.HOME, inclusive = false) })
                }
            }

            // In ambient mode, draw a minimal low-power face over everything.
            val session = state.session
            if (LocalAmbient.current.isAmbient && session != null) {
                AmbientTimer(session, viewModel)
            }
        }
    }
}

/** Asks once per launch for notification permission when a session is running (API 33+). */
@Composable
private fun NotificationPermissionRequest(sessionActive: Boolean, onGranted: () -> Unit) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) onGranted()
    }
    LaunchedEffect(sessionActive) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (sessionActive && !granted && !asked) {
            asked = true
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
