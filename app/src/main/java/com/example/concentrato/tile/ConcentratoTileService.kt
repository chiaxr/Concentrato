package com.example.concentrato.tile

import android.content.ComponentName
import android.text.format.DateFormat
import androidx.wear.protolayout.ActionBuilders.launchAction
import androidx.wear.protolayout.ActionBuilders.stringExtra
import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.protolayout.material3.Typography
import androidx.wear.protolayout.material3.primaryLayout
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.material3.textEdgeButton
import androidx.wear.protolayout.modifiers.clickable
import androidx.wear.protolayout.types.layoutString
import androidx.wear.tiles.Material3TileService
import androidx.wear.tiles.RequestBuilders.TileRequest
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.tile
import androidx.wear.tiles.timeline
import androidx.wear.tiles.timelineEntry
import com.example.concentrato.ConcentratoApp
import com.example.concentrato.presentation.MainActivity
import com.example.concentrato.presentation.SettingField
import com.example.concentrato.timer.Mode
import com.example.concentrato.timer.TimerEngine
import com.example.concentrato.timer.formatClock
import java.util.Date

/**
 * Quick-access tile. It shows the current phase with a fixed end time ("until 14:32") rather than
 * a ticking countdown, so it only needs refreshing when the state changes. The button performs the
 * same switch as the app, so changing between focus and rest is one tap from the tile carousel.
 */
class ConcentratoTileService : Material3TileService() {

    override suspend fun MaterialScope.tileResponse(requestParams: TileRequest): Tile {
        val repository = (application as ConcentratoApp).repository
        repository.awaitLoaded()
        val state = repository.state.value
        val now = repository.now()
        val session = state.session
        val snap = session?.let { TimerEngine.snapshot(it, now) }
        val timeFormat = DateFormat.getTimeFormat(this@ConcentratoTileService)
        fun clockAt(t: Long?) = t?.let { timeFormat.format(Date(repository.clock.toWallClock(it))) } ?: ""

        val title: String
        val main: String
        val detail: String
        val button: String
        val command: String
        if (snap == null) {
            val c = state.settings.config
            title = "Concentrato"
            main = formatClock(c.focusMs)
            detail = "${formatClock(c.shortRestMs)} rest · ${SettingField.BLOCKS.format(c.blocksPerCycle)}"
            button = "Start"
            command = MainActivity.ACTION_START
        } else {
            val block = "${snap.blockNumber}/${snap.totalBlocks}"
            val focusLeft = formatClock(snap.focusLeftMs, roundUp = true)
            val restLeft = if (snap.restLeftMs >= 0) formatClock(snap.restLeftMs, roundUp = true)
            else "+${formatClock(-snap.restLeftMs)} over"
            when (snap.mode) {
                Mode.FOCUS -> {
                    title = "Focus $block"; main = "until ${clockAt(snap.endsAt)}"
                    detail = "Rest $restLeft"
                    // No rest left: the switch would do nothing, so the button opens the app.
                    if (TimerEngine.canToggle(session, now)) {
                        button = "Rest"; command = MainActivity.ACTION_TOGGLE
                    } else {
                        button = "Open"; command = MainActivity.ACTION_OPEN
                    }
                }
                Mode.REST -> {
                    title = if (snap.isLongRest && snap.focusLeftMs == 0L) "Long rest" else "Rest"
                    main = if (snap.restLeftMs > 0) "until ${clockAt(now + snap.restLeftMs)}" else restLeft
                    detail = if (snap.focusLeftMs > 0) "Focus $focusLeft left" else "Block $block"
                    button = "Focus"; command = MainActivity.ACTION_TOGGLE
                }
                Mode.REST_PROMPT -> {
                    title = "Focus done"; main = "Rest $restLeft?"
                    detail = if (snap.blockNumber < snap.totalBlocks) "Next block at ${clockAt(snap.endsAt)}"
                    else "Session ends at ${clockAt(snap.endsAt)}"
                    button = "Rest"; command = MainActivity.ACTION_TOGGLE
                }
                Mode.PAUSED -> {
                    title = "Paused"; main = focusLeft
                    detail = "Rest $restLeft"
                    button = "Resume"; command = MainActivity.ACTION_RESUME
                }
                else -> {
                    title = "Rest over"; main = "Block $block"
                    detail = "Ready when you are"
                    button = "Start"; command = MainActivity.ACTION_TOGGLE
                }
            }
        }

        val component = ComponentName(this@ConcentratoTileService, MainActivity::class.java)
        fun launch(cmd: String) = clickable(
            action = launchAction(component, mapOf(MainActivity.EXTRA_COMMAND to stringExtra(cmd))),
            id = cmd,
        )

        val layout = primaryLayout(
            titleSlot = { text(title.layoutString) },
            mainSlot = {
                androidx.wear.protolayout.LayoutElementBuilders.Column.Builder()
                    .addContent(text(main.layoutString, typography = Typography.DISPLAY_SMALL))
                    .addContent(text(detail.layoutString, typography = Typography.BODY_SMALL))
                    .build()
            },
            bottomSlot = { textEdgeButton(onClick = launch(command)) { text(button.layoutString) } },
            onClick = launch(MainActivity.ACTION_OPEN),
        )
        return tile(timeline = timeline(timelineEntry(layout)))
    }
}
