package com.example.concentrato.presentation

import android.app.Application
import android.text.format.DateFormat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.concentrato.ConcentratoApp
import com.example.concentrato.data.AppSettings
import com.example.concentrato.data.AppState
import com.example.concentrato.data.TimerRepository
import com.example.concentrato.timer.Mode
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.Date

class TimerViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = (app as ConcentratoApp).repository
    private val timeFormat = DateFormat.getTimeFormat(app)

    val state: StateFlow<AppState> = repository.state

    fun now(): Long = repository.now()

    fun timeOfDay(timeline: Long): String = timeFormat.format(Date(repository.clock.toWallClock(timeline)))

    fun start() = act { startSession() }
    fun toggle() = act { toggle() }
    fun pause() = act { pause() }
    fun resume() = act { resume() }
    fun skip() = act { skip() }
    fun setTimeLeft(clock: Mode, leftMs: Long) = act { setTimeLeft(clock, leftMs) }
    fun endSession() = act { endSession() }
    fun refresh() = act { refresh() }
    fun reapplyEffects() = act { refresh(reapplyEffects = true) }
    fun updateSettings(transform: (AppSettings) -> AppSettings) = act { updateSettings(transform) }

    /** Bumped whenever the app is opened from the tile or a notification; the UI returns to the timer. */
    var homeRequests by mutableIntStateOf(0)
        private set

    /** Commands from the tile or notification intents. */
    fun command(command: String) {
        homeRequests++
        runCommand(command)
    }

    private fun runCommand(command: String) = when (command) {
        MainActivity.ACTION_START -> start()
        MainActivity.ACTION_TOGGLE -> toggle()
        MainActivity.ACTION_RESUME -> resume()
        else -> Unit
    }

    private fun act(block: suspend TimerRepository.() -> Unit) {
        viewModelScope.launch { repository.block() }
    }
}
