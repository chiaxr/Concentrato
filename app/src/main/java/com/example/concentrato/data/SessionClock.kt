package com.example.concentrato.data

import android.content.Context
import android.os.SystemClock
import android.provider.Settings

/**
 * Maps the device clocks onto a single "session timeline" in milliseconds.
 *
 * Within one boot the timeline advances with [SystemClock.elapsedRealtime], so wall-clock changes
 * (manual edits, time zone, network time sync) never stretch or shrink a running timer. The anchor
 * is persisted, so the mapping survives process death. After a reboot elapsedRealtime restarts, so
 * the timeline re-anchors to wall-clock time, never moving backwards past the last value we saw.
 *
 * Timeline values start out equal to wall-clock time, which makes them usable for history display.
 */
class SessionClock(private val context: Context) {

    data class Anchor(val bootCount: Int, val elapsedAtAnchor: Long, val timelineAtAnchor: Long)

    @Volatile
    var anchor: Anchor? = null
        private set

    /** Restores a persisted anchor; re-anchors if it belongs to a previous boot. */
    fun restore(saved: Anchor?, lastKnownTimeline: Long): Anchor {
        val boot = bootCount()
        val restored = if (saved != null && saved.bootCount == boot && saved.elapsedAtAnchor <= elapsed()) {
            saved
        } else {
            Anchor(boot, elapsed(), maxOf(System.currentTimeMillis(), lastKnownTimeline, saved?.timelineAtAnchor ?: 0))
        }
        anchor = restored
        return restored
    }

    fun now(): Long {
        val a = anchor ?: restore(null, 0)
        return a.timelineAtAnchor + (elapsed() - a.elapsedAtAnchor)
    }

    /** Converts a timeline instant to [SystemClock.elapsedRealtime] for alarms and ongoing chips. */
    fun toElapsedRealtime(timeline: Long): Long = elapsed() + (timeline - now())

    /** Converts a timeline instant to wall-clock time, e.g. for notification timestamps. */
    fun toWallClock(timeline: Long): Long = System.currentTimeMillis() + (timeline - now())

    private fun elapsed() = SystemClock.elapsedRealtime()

    private fun bootCount(): Int =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
}
