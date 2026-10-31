package com.example.concentrato.presentation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.ambient.AmbientLifecycleObserver
import kotlinx.coroutines.delay

/** Ambient (always-on, low-power) state, fed by [AmbientLifecycleObserver] in [MainActivity]. */
@Stable
class AmbientState : AmbientLifecycleObserver.AmbientLifecycleCallback {
    var isAmbient by mutableStateOf(false)
        private set

    /** Bumped roughly once a minute by the system while ambient. */
    var updateCount by mutableIntStateOf(0)
        private set

    override fun onEnterAmbient(ambientDetails: AmbientLifecycleObserver.AmbientDetails) {
        isAmbient = true
    }

    override fun onUpdateAmbient() {
        updateCount++
    }

    override fun onExitAmbient() {
        isAmbient = false
    }
}

val LocalAmbient = staticCompositionLocalOf { AmbientState() }

/**
 * The current timeline time for rendering. While interactive and visible it ticks once a second,
 * aligned to [anchor] so the displayed seconds flip exactly on time. In ambient mode it only
 * updates when the system delivers an ambient update, and it never ticks while the app is hidden.
 */
@Composable
fun rememberTimelineNow(clock: () -> Long, anchor: Long, ticking: Boolean): Long {
    val ambient = LocalAmbient.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var now by remember { mutableLongStateOf(clock()) }
    LaunchedEffect(anchor, ticking, ambient.isAmbient, ambient.updateCount) {
        now = clock()
        if (!ticking || ambient.isAmbient) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = clock()
                val intoSecond = Math.floorMod(now - anchor, 1000L)
                delay(1000L - intoSecond)
            }
        }
    }
    return now
}
