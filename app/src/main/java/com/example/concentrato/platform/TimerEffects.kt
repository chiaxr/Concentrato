package com.example.concentrato.platform

import android.content.Context
import androidx.wear.tiles.TileService
import com.example.concentrato.data.AppState
import com.example.concentrato.data.SessionClock
import com.example.concentrato.data.SessionEffects
import com.example.concentrato.tile.ConcentratoTileService
import com.example.concentrato.timer.Mode
import com.example.concentrato.timer.TimerEngine
import com.example.concentrato.timer.TimerEvent

class TimerEffects(private val context: Context, private val clock: SessionClock) : SessionEffects {

    override fun onStateChanged(state: AppState, alertEvents: List<TimerEvent>, now: Long) {
        val session = state.session
        PhaseAlarms.schedule(context, clock, session?.let(TimerEngine::nextBoundary))
        Notifications.updateOngoing(context, clock, session, now)
        if (alertEvents.isNotEmpty()) {
            Notifications.postAlert(context, session, alertEvents, state.settings.alertVibrate, now)
        } else if (session?.mode in setOf(Mode.FOCUS, Mode.PAUSED, null) ||
            (session?.mode == Mode.REST && session.focusComplete)
        ) {
            // The user has moved on; a lingering "rest over" or "start rest?" alert would be stale.
            Notifications.cancelAlert(context)
        }
        TileService.getUpdater(context).requestUpdate(ConcentratoTileService::class.java)
    }
}
