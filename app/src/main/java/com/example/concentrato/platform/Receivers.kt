package com.example.concentrato.platform

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.concentrato.ConcentratoApp
import com.example.concentrato.data.SessionClock
import com.example.concentrato.data.TimerRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Runs [block] off the main thread while keeping the broadcast alive until it finishes. */
private fun BroadcastReceiver.runAsync(context: Context, block: suspend TimerRepository.() -> Unit) {
    val pending = goAsync()
    val repository = (context.applicationContext as ConcentratoApp).repository
    CoroutineScope(Dispatchers.Default).launch {
        try {
            repository.awaitLoaded()
            repository.block()
        } finally {
            pending.finish()
        }
    }
}

/** Wakes the app exactly when a focus or rest phase is due to end. */
object PhaseAlarms {
    fun schedule(context: Context, clock: SessionClock, at: Long?) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, PhaseAlarmReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (at == null) {
            alarms.cancel(intent)
            return
        }
        val trigger = clock.toElapsedRealtime(at)
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()
        if (canExact) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, intent)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, intent)
        }
    }
}

class PhaseAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = runAsync(context) { refresh() }
}

/**
 * After a reboot alarms are gone and elapsed time restarts; after a wall-clock change the
 * notification timestamps need re-posting. Refreshing re-derives all of it from persisted state.
 */
class SystemEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in HANDLED) return
        runAsync(context) { refresh(reapplyEffects = true) }
    }

    private companion object {
        val HANDLED = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
        )
    }
}

/** Handles the buttons on the ongoing notification and alerts. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = runAsync(context) {
        when (intent.action) {
            TOGGLE -> toggle()
            RESUME -> resume()
            SKIP -> skip()
        }
    }

    companion object {
        const val TOGGLE = "com.example.concentrato.TOGGLE"
        const val RESUME = "com.example.concentrato.RESUME"
        const val SKIP = "com.example.concentrato.SKIP"

        fun pendingIntent(context: Context, command: String): PendingIntent = PendingIntent.getBroadcast(
            context,
            command.hashCode(),
            Intent(context, ActionReceiver::class.java).setAction(command),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
