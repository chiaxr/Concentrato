package com.example.concentrato.timer

/*
 * Pure-Kotlin timer model. Nothing in this package touches Android APIs, so the rules can be unit
 * tested on the JVM. All timestamps are milliseconds on the app's session timeline (see
 * SessionClock), which behaves like a monotonic clock that is roughly aligned to wall-clock time.
 */

const val MINUTE_MS = 60_000L

/** Switching back within this long after a switch treats the first switch as a mis-tap. */
const val UNDO_WINDOW_MS = 5_000L

/** Durations for a session. A copy is frozen into each session when it starts. */
data class TimerConfig(
    val focusMs: Long = 25 * MINUTE_MS,
    val shortRestMs: Long = 5 * MINUTE_MS,
    val longRestMs: Long = 15 * MINUTE_MS,
    val blocksPerCycle: Int = 4,
    /**
     * How long the "start rest?" prompt at the end of focus waits before the next block starts.
     * Zero turns the prompt off: rest starts on its own when focus is done.
     */
    val restPromptMs: Long = 30_000L,
    /**
     * After a mid-block rest runs past its budget, a reminder to switch back fires this often.
     * Zero turns the reminders off: only the one "rest used up" alert fires.
     */
    val restOverReminderMs: Long = MINUTE_MS,
) {
    fun isLongRest(block: Int) = block + 1 >= blocksPerCycle

    /** The rest budget of [block] (0-based): the long rest for the last block of the cycle. */
    fun restBudgetMs(block: Int) = if (isLongRest(block)) longRestMs else shortRestMs

    companion object {
        val Classic = TimerConfig()
    }
}

enum class Mode {
    /** The focus clock is running. */
    FOCUS,

    /** The rest clock is running: either a break mid-block or the rest after focus is done. */
    REST,

    /**
     * Focus is done and the block's rest is offered. The user starts it; with no answer within
     * [TimerConfig.restPromptMs] the next block starts and the rest is saved for it. Not counted
     * as either.
     */
    REST_PROMPT,

    /** Both clocks are frozen. Pausing is never counted as rest. */
    PAUSED,

    /** The previous block is finished; waiting for the user to start the next one. */
    READY,

    /** Every block in the cycle is done. The app clears the session when it gets here. */
    COMPLETE,
}

/**
 * Full persisted state of a session. Each block has two clocks: focus (fixed length) and rest (a
 * budget). Display values are derived from this plus "now" by [TimerEngine.snapshot]; nothing here
 * is decremented by a ticking loop.
 */
data class Session(
    val id: Long,
    val config: TimerConfig,
    val mode: Mode,
    /** 0-based index of the current block, or of the next one while [Mode.READY]. */
    val block: Int = 0,
    /** Focus time in the current block, excluding the running segment. */
    val focusDoneMs: Long = 0,
    /** Rest time in the current block, excluding the running segment. */
    val restUsedMs: Long = 0,
    /**
     * Unused rest carried into the current block, on top of its own budget. Set when the user
     * switches back to focus during the previous block's end-of-block rest, or lets its rest
     * prompt run out.
     */
    val restCarryMs: Long = 0,
    /**
     * Focus added to the current block (negative: taken away) by editing its clock, on top of
     * [TimerConfig.focusMs].
     */
    val focusExtraMs: Long = 0,
    /** Rest added to the current block's budget (negative: taken away) by editing its clock. */
    val restExtraMs: Long = 0,
    /** Start of the current segment (running focus or rest, pause, rest prompt, or ready). */
    val segmentStart: Long,
    /** Mode of the segment before this one, used to undo a mis-tapped switch. */
    val previousMode: Mode? = null,
    /** While paused: the mode to go back to. */
    val pausedFrom: Mode? = null,
    /**
     * Overtime alerts fired in the current rest segment: the "rest used up" alert, then a reminder
     * every [TimerConfig.restOverReminderMs]. Alerts due before the segment started are not counted.
     */
    val restOverAlerts: Int = 0,
    /** Focus and rest time so far in this session, in order, excluding the running segment. */
    val timeline: List<Spell> = emptyList(),
) {
    /** The current block's focus length, including any time added or taken away by editing. */
    val focusLengthMs get() = config.focusMs + focusExtraMs

    val focusComplete get() = focusDoneMs >= focusLengthMs

    /**
     * The current block's rest budget, including any rest carried over from the block before and
     * any added or taken away by editing.
     */
    val restBudgetMs get() = config.restBudgetMs(block) + restCarryMs + restExtraMs
}

/** A stretch of focus or rest in [block] (0-based). Pauses and waits between blocks are left out. */
data class Spell(val mode: Mode, val durationMs: Long, val block: Int)

sealed interface TimerEvent {
    val at: Long

    /** Focus reached zero; rest is offered (or started, with the prompt off) with [restLeftMs] of budget. */
    data class FocusDone(override val at: Long, val restLeftMs: Long) : TimerEvent

    /** The rest budget ran out during a mid-block break; [focusLeftMs] of focus remain. */
    data class RestUsedUp(override val at: Long, val focusLeftMs: Long) : TimerEvent

    /** A mid-block break is still going, [overMs] past its budget; [focusLeftMs] of focus remain. */
    data class RestOverReminder(override val at: Long, val overMs: Long, val focusLeftMs: Long) : TimerEvent

    /** A block finished; [nextBlock] (0-based) is ready to start. */
    data class BlockDone(override val at: Long, val nextBlock: Int) : TimerEvent

    /**
     * The rest prompt went unanswered, so [block] (0-based) started straight away with
     * [restCarriedMs] of unused rest added to its budget.
     */
    data class NextBlockStarted(override val at: Long, val block: Int, val restCarriedMs: Long) : TimerEvent

    data class SessionCompleted(override val at: Long) : TimerEvent
}

data class Transition(val session: Session, val events: List<TimerEvent> = emptyList())

/** Everything the UI needs to draw the current state. */
data class TimerSnapshot(
    val mode: Mode,
    /** While paused, the mode that was running. */
    val pausedFrom: Mode?,
    /** 1-based block number for display. */
    val blockNumber: Int,
    val totalBlocks: Int,
    val focusTotalMs: Long,
    val focusLeftMs: Long,
    val restTotalMs: Long,
    /** Negative when a mid-block break has run past the rest budget. */
    val restLeftMs: Long,
    val isLongRest: Boolean,
    /** When the running clock next reaches a boundary, if one is coming. */
    val endsAt: Long?,
)
