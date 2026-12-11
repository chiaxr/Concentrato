package com.example.concentrato.platform

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.wear.ongoing.OngoingActivity
import androidx.wear.ongoing.Status
import com.example.concentrato.R
import com.example.concentrato.data.SessionClock
import com.example.concentrato.presentation.MainActivity
import com.example.concentrato.timer.Mode
import com.example.concentrato.timer.Session
import com.example.concentrato.timer.TimerEngine
import com.example.concentrato.timer.TimerEvent
import com.example.concentrato.timer.formatClock
import com.example.concentrato.timer.formatDuration

/**
 * The ongoing notification (shown as an Ongoing Activity chip on the watch face and in recents)
 * and the alerts at focus and rest boundaries. Countdowns use chronometers and ongoing-activity
 * timer parts, which the system renders itself, so nothing here needs to wake up every second.
 */
object Notifications {
    private const val CHANNEL_ONGOING = "timer_ongoing"
    private const val CHANNEL_ALERTS = "phase_alerts"
    private const val CHANNEL_ALERTS_SILENT = "phase_alerts_silent"
    private const val ID_ONGOING = 1
    private const val ID_ALERT = 2

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_ONGOING, "Running timer", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shows the running focus or rest clock"
                    setShowBadge(false)
                },
                NotificationChannel(CHANNEL_ALERTS, "Phase alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Vibrates when focus or rest ends"
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 250, 150, 250, 150, 400)
                },
                NotificationChannel(CHANNEL_ALERTS_SILENT, "Phase alerts (silent)", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Used when alert vibration is turned off in the app"
                    enableVibration(false)
                    setSound(null, null)
                },
            )
        )
    }

    fun updateOngoing(context: Context, clock: SessionClock, session: Session?, now: Long) {
        val manager = NotificationManagerCompat.from(context)
        if (session == null || session.mode == Mode.COMPLETE) {
            manager.cancel(ID_ONGOING)
            return
        }
        if (!manager.areNotificationsEnabled()) return

        val snap = TimerEngine.snapshot(session, now)
        val block = "${snap.blockNumber}/${snap.totalBlocks}"
        val focusLeft = formatClock(snap.focusLeftMs, roundUp = true)
        val openApp = openAppIntent(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_ONGOING)
            .setSmallIcon(R.drawable.ic_timer)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openApp)

        val status: Status
        when (snap.mode) {
            Mode.FOCUS -> {
                val end = snap.endsAt ?: now
                builder.setContentTitle("Focus $block")
                    .setContentText("Rest ${restText(snap.restLeftMs)}")
                    .countdownTo(clock.toWallClock(end))
                    .addAction(action(context, R.drawable.ic_swap, "Switch to rest", ActionReceiver.TOGGLE))
                status = Status.Builder()
                    .addTemplate("Focus #t#")
                    .addPart("t", Status.TimerPart(clock.toElapsedRealtime(end)))
                    .build()
            }
            Mode.REST -> {
                builder.setContentTitle(if (snap.focusLeftMs > 0) "Resting · focus $focusLeft left" else "Rest")
                    .addAction(action(context, R.drawable.ic_swap, "Switch to focus", ActionReceiver.TOGGLE))
                if (snap.restLeftMs > 0) {
                    val end = now + snap.restLeftMs
                    builder.setContentText("Rest left").countdownTo(clock.toWallClock(end))
                    status = Status.Builder()
                        .addTemplate("Rest #t#")
                        .addPart("t", Status.TimerPart(clock.toElapsedRealtime(end)))
                        .build()
                } else {
                    // Overtime: count up from the moment the rest budget ran out.
                    val overSince = now + snap.restLeftMs
                    builder.setContentText("Over the rest budget")
                        .setUsesChronometer(true)
                        .setWhen(clock.toWallClock(overSince))
                        .setShowWhen(true)
                    status = Status.Builder()
                        .addTemplate("Rest over #t#")
                        .addPart("t", Status.StopwatchPart(clock.toElapsedRealtime(overSince)))
                        .build()
                }
            }
            Mode.REST_PROMPT -> {
                val end = snap.endsAt ?: now
                val rest = formatClock(snap.restLeftMs, roundUp = true)
                builder.setContentTitle("Focus done · start $rest ${restName(snap.isLongRest)}?")
                    .setContentText(if (snap.blockNumber < snap.totalBlocks) "Next block starts in" else "Session ends in")
                    .countdownTo(clock.toWallClock(end))
                    .addAction(action(context, R.drawable.ic_swap, "Start rest", ActionReceiver.TOGGLE))
                    .addAction(action(context, R.drawable.ic_skip, skipRestLabel(snap.blockNumber, snap.totalBlocks), ActionReceiver.SKIP))
                status = Status.Builder()
                    .addTemplate("Rest? #t#")
                    .addPart("t", Status.TimerPart(clock.toElapsedRealtime(end)))
                    .build()
            }
            Mode.PAUSED -> {
                builder.setContentTitle("Paused · block $block")
                    .setContentText("Focus $focusLeft · rest ${restText(snap.restLeftMs)}")
                    .addAction(action(context, R.drawable.ic_play, "Resume", ActionReceiver.RESUME))
                status = Status.Builder().addTemplate("Paused · focus $focusLeft").build()
            }
            Mode.READY -> {
                builder.setContentTitle("Ready for block $block")
                    .setContentText("Start when you're ready")
                    .addAction(action(context, R.drawable.ic_play, "Start focus", ActionReceiver.TOGGLE))
                status = Status.Builder().addTemplate("Ready · block $block").build()
            }
            Mode.COMPLETE -> return
        }

        OngoingActivity.Builder(context, ID_ONGOING, builder)
            .setStaticIcon(R.drawable.ic_timer)
            .setTouchIntent(openApp)
            .setStatus(status)
            .build()
            .apply(context)
        notifySafely(manager, ID_ONGOING, builder)
    }

    /** One alert for the latest boundary reached. Stale events (e.g. after a reboot) stay silent. */
    fun postAlert(context: Context, session: Session?, events: List<TimerEvent>, vibrate: Boolean, now: Long) {
        val event = events.lastOrNull() ?: return
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val stale = now - event.at > STALE_AFTER_MS
        // The next block starting on its own follows a prompt the user let pass, so it stays quiet.
        val quiet = stale || event is TimerEvent.NextBlockStarted
        val channel = if (vibrate && !quiet) CHANNEL_ALERTS else CHANNEL_ALERTS_SILENT
        val total = session?.config?.blocksPerCycle ?: 0

        val (title, text) = when (event) {
            is TimerEvent.FocusDone -> if (session?.mode == Mode.REST_PROMPT) {
                val rest = "${formatClock(event.restLeftMs, roundUp = true)} ${restName(session.config.isLongRest(session.block))}"
                val then = if (session.block + 1 < total) "next block starts" else "session ends"
                "Focus done" to "Start $rest? Otherwise the $then in ${session.config.restPromptMs / 1000} s"
            } else {
                // The prompt is off, so rest has already started.
                "Focus done" to "Rest ${formatClock(event.restLeftMs, roundUp = true)}"
            }
            is TimerEvent.RestUsedUp ->
                "Rest time used up" to "${formatClock(event.focusLeftMs, roundUp = true)} focus left in this block"
            is TimerEvent.RestOverReminder ->
                "${formatDuration(event.overMs)} over your rest" to
                    "Switch back: ${formatClock(event.focusLeftMs, roundUp = true)} focus left in this block"
            is TimerEvent.BlockDone -> "Rest over" to "Ready for block ${event.nextBlock + 1}/$total"
            is TimerEvent.NextBlockStarted -> "Block ${event.block + 1}/$total started" to
                "${formatClock(event.restCarriedMs, roundUp = true)} rest saved for later"
            is TimerEvent.SessionCompleted -> "All blocks done" to "Start again whenever you're ready"
        }
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_timer)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
        if (event is TimerEvent.FocusDone && session?.mode == Mode.REST_PROMPT) {
            builder.setTimeoutAfter(session.config.restPromptMs)
        }
        when (session?.mode) {
            Mode.REST_PROMPT -> builder
                .addAction(action(context, R.drawable.ic_swap, "Start rest", ActionReceiver.TOGGLE))
                .addAction(action(context, R.drawable.ic_skip, skipRestLabel(session.block + 1, total), ActionReceiver.SKIP))
            Mode.READY -> builder.addAction(action(context, R.drawable.ic_play, "Start focus", ActionReceiver.TOGGLE))
            Mode.REST -> if (event is TimerEvent.RestUsedUp || event is TimerEvent.RestOverReminder) {
                builder.addAction(action(context, R.drawable.ic_swap, "Switch to focus", ActionReceiver.TOGGLE))
            }
            else -> Unit
        }
        notifySafely(manager, ID_ALERT, builder)
    }

    fun cancelAlert(context: Context) = NotificationManagerCompat.from(context).cancel(ID_ALERT)

    private fun restName(long: Boolean) = if (long) "long rest" else "rest"

    /** At the rest prompt, declining rest starts the next block, or ends the session after the last. */
    private fun skipRestLabel(blockNumber: Int, totalBlocks: Int) =
        if (blockNumber < totalBlocks) "Keep focusing" else "End session"

    private fun restText(restLeftMs: Long) =
        if (restLeftMs >= 0) formatClock(restLeftMs, roundUp = true) else "+${formatClock(-restLeftMs)} over"

    private fun NotificationCompat.Builder.countdownTo(wallClockEnd: Long) = this
        .setUsesChronometer(true)
        .setChronometerCountDown(true)
        .setWhen(wallClockEnd)
        .setShowWhen(true)

    private fun openAppIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_COMMAND, MainActivity.ACTION_OPEN),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun action(context: Context, icon: Int, title: String, command: String) =
        NotificationCompat.Action.Builder(icon, title, ActionReceiver.pendingIntent(context, command)).build()

    private fun notifySafely(manager: NotificationManagerCompat, id: Int, builder: NotificationCompat.Builder) {
        try {
            manager.notify(id, builder.build())
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS revoked between the check and the call; the in-app timer still works.
        }
    }

    private const val STALE_AFTER_MS = 2 * 60_000L
}
