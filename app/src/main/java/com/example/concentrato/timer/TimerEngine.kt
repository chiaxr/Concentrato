package com.example.concentrato.timer

/**
 * State machine for a session of focus blocks. Each block has a focus clock and a rest budget, and
 * one switch moves between them:
 *
 * - Switching to rest mid-block freezes focus and spends rest budget. Past the budget, rest runs
 *   into overtime (negative rest left): an alert fires, then a reminder every
 *   [TimerConfig.restOverReminderMs] (if set) until the user switches back or pauses.
 * - When focus reaches zero, the rest left is offered (REST_PROMPT) rather than started. The switch
 *   starts it; with no answer within [TimerConfig.restPromptMs] the next block starts on its own
 *   and the rest is added to its budget (after the last block, the session completes instead).
 *   With the prompt set to zero, rest starts on its own instead. With no rest left the block
 *   simply ends.
 * - When the end-of-block rest runs out the block is done: READY for the next one, or COMPLETE
 *   after the last block of the cycle.
 * - Switching to focus during the end-of-block rest starts the next block straight away, and the
 *   rest left over is added to that block's rest budget.
 * - A second switch within [UNDO_WINDOW_MS] undoes the first: that time goes back to the mode the
 *   user came from.
 *
 * Every action first calls [advance] so that boundaries that passed while nobody was looking
 * (screen off, process dead) are resolved at the exact time they happened. Actions that do not
 * apply to the current mode return the advanced session unchanged. The session keeps its own
 * timeline of focus and rest for the controls page, and nothing is kept once it ends: there is no
 * history across sessions.
 */
object TimerEngine {

    fun start(config: TimerConfig, now: Long): Session =
        Session(id = now, config = config, mode = Mode.FOCUS, segmentStart = now)

    /** Resolves any boundary that has passed by [now]. */
    fun advance(session: Session, now: Long): Transition {
        var s = session
        val events = mutableListOf<TimerEvent>()
        while (true) {
            s = when (s.mode) {
                Mode.FOCUS -> {
                    val end = s.segmentStart + focusLeftAtSegmentStart(s)
                    if (now < end) break
                    focusDone(s, end, events)
                }
                Mode.REST_PROMPT -> {
                    val end = s.segmentStart + s.config.restPromptMs
                    if (now < end) break
                    skipRestToNextBlock(s, end, events, announce = true)
                }
                Mode.REST -> {
                    val budgetLeft = restLeftAtSegmentStart(s)
                    val end = s.segmentStart + budgetLeft
                    when {
                        s.focusComplete && now >= end -> finishBlock(s, maxOf(end, s.segmentStart), events)
                        !s.focusComplete -> {
                            val first = nextOverAlert(s) ?: break
                            if (now < overAlertAt(s, first)) break
                            // Reminders that passed while nobody was looking collapse into the latest.
                            val interval = s.config.restOverReminderMs
                            val latest = if (interval > 0) maxOf(first, (now - end) / interval) else first
                            val at = overAlertAt(s, latest)
                            val focusLeft = s.focusLengthMs - s.focusDoneMs
                            events += if (latest == 0L) {
                                TimerEvent.RestUsedUp(at, focusLeft)
                            } else {
                                TimerEvent.RestOverReminder(at, latest * interval, focusLeft)
                            }
                            s.copy(restOverAlerts = s.restOverAlerts + (latest - first + 1).toInt())
                        }
                        else -> break
                    }
                }
                else -> break
            }
        }
        return Transition(s, events)
    }

    /**
     * The one-button action: focus ⇄ rest. At the rest prompt it starts the rest; during the
     * end-of-block rest it starts the next block; while READY it starts the block; while PAUSED it
     * resumes.
     */
    fun toggle(session: Session, now: Long): Transition = act(session, now) { s, events ->
        when (s.mode) {
            Mode.FOCUS -> if (canToggle(s, now)) enter(closeSegment(s, now, allowUndo = true), Mode.REST, now) else s
            Mode.REST -> if (s.focusComplete) {
                val restLeft = restLeftAtSegmentStart(s) - (now - s.segmentStart)
                val finished = finishBlock(s, now, events, carryMs = restLeft.coerceAtLeast(0))
                if (finished.mode == Mode.READY) startBlock(finished, now) else finished
            } else {
                enter(closeSegment(s, now, allowUndo = true), Mode.FOCUS, now)
            }
            Mode.REST_PROMPT -> s.copy(mode = Mode.REST, segmentStart = now, previousMode = null, restOverAlerts = 0)
            Mode.READY -> startBlock(s, now)
            Mode.PAUSED -> resumeFromPause(s, now)
            Mode.COMPLETE -> s
        }
    }

    /** Whether [toggle] does anything. Switching from focus to rest needs rest budget left. */
    fun canToggle(session: Session, now: Long): Boolean {
        val s = advance(session, now).session
        if (s.mode != Mode.FOCUS) return s.mode != Mode.COMPLETE
        return restLeftAtSegmentStart(s) > 0
    }

    fun pause(session: Session, now: Long): Transition = act(session, now) { s, _ ->
        if (s.mode != Mode.FOCUS && s.mode != Mode.REST) return@act s
        closeSegment(s, now, allowUndo = false).copy(
            mode = Mode.PAUSED,
            pausedFrom = s.mode,
            previousMode = null,
            segmentStart = now,
        )
    }

    fun resume(session: Session, now: Long): Transition = act(session, now) { s, _ ->
        if (s.mode != Mode.PAUSED) s else resumeFromPause(s, now)
    }

    /**
     * Skips the rest of the current focus (going to rest) or the rest of the block's rest. At the
     * rest prompt it does what the prompt does when it runs out: the next block starts now and
     * keeps the rest.
     */
    fun skip(session: Session, now: Long): Transition = act(session, now) { s, events ->
        val running = if (s.mode == Mode.PAUSED) s.copy(mode = s.pausedFrom ?: Mode.FOCUS, segmentStart = now) else s
        when (running.mode) {
            Mode.FOCUS, Mode.REST -> if (running.focusComplete) {
                finishBlock(running, now, events)
            } else {
                val closed = closeSegment(running, now, allowUndo = false)
                    .copy(focusDoneMs = running.focusLengthMs, pausedFrom = null)
                val resting = enter(closed, Mode.REST, now).copy(previousMode = null)
                if (restLeftAtSegmentStart(resting) <= 0) finishBlock(resting, now, events) else resting
            }
            Mode.REST_PROMPT -> skipRestToNextBlock(running, now, events, announce = false)
            else -> s
        }
    }

    /**
     * Sets the time left on [clock] (FOCUS or REST) to [leftMs] by lengthening or shortening the
     * current block's focus or rest budget. Only the clock the timer shows can be edited: focus or
     * rest while running or paused, and rest at the rest prompt. The time already spent stays as
     * it was. An edit that lands on a boundary (e.g. rest set to nothing left at the prompt)
     * resolves it straight away.
     */
    fun setTimeLeft(session: Session, now: Long, clock: Mode, leftMs: Long): Transition = act(session, now) { s, _ ->
        if (leftMs < 0 || clock != editableClock(s, now)) return@act s
        // Restart a running segment at now, so the overtime alerts count from the new budget.
        val base = if (s.mode == Mode.FOCUS || s.mode == Mode.REST) {
            closeSegment(s, now, allowUndo = false).copy(segmentStart = now, previousMode = null, restOverAlerts = 0)
        } else {
            s
        }
        if (clock == Mode.FOCUS) {
            base.copy(focusExtraMs = base.focusExtraMs + leftMs - focusLeftAtSegmentStart(base))
        } else {
            base.copy(restExtraMs = base.restExtraMs + leftMs - restLeftAtSegmentStart(base))
        }
    }

    /** The clock [setTimeLeft] can change at [now] (FOCUS or REST), or null if neither. */
    fun editableClock(session: Session, now: Long): Mode? {
        val s = advance(session, now).session
        return when (s.mode) {
            Mode.FOCUS, Mode.REST -> s.mode
            Mode.REST_PROMPT -> Mode.REST
            Mode.PAUSED -> s.pausedFrom
            else -> null
        }
    }

    /** Next time at which the state changes on its own, for scheduling an alarm. */
    fun nextBoundary(session: Session): Long? = when (session.mode) {
        Mode.FOCUS -> session.segmentStart + focusLeftAtSegmentStart(session)
        Mode.REST_PROMPT -> session.segmentStart + session.config.restPromptMs
        Mode.REST -> if (session.focusComplete) {
            session.segmentStart + maxOf(0, restLeftAtSegmentStart(session))
        } else {
            nextOverAlert(session)?.let { overAlertAt(session, it) }
        }
        else -> null
    }

    fun snapshot(session: Session, now: Long): TimerSnapshot {
        val s = advance(session, now).session
        val running = now - s.segmentStart
        val focusLeft = (focusLeftAtSegmentStart(s) - if (s.mode == Mode.FOCUS) running else 0).coerceAtLeast(0)
        val restLeft = restLeftAtSegmentStart(s) - if (s.mode == Mode.REST) running else 0
        val block = s.block.coerceAtMost(s.config.blocksPerCycle - 1)
        return TimerSnapshot(
            mode = s.mode,
            pausedFrom = s.pausedFrom,
            blockNumber = block + 1,
            totalBlocks = s.config.blocksPerCycle,
            focusTotalMs = s.focusLengthMs,
            focusLeftMs = focusLeft,
            restTotalMs = if (s.mode == Mode.COMPLETE) s.config.restBudgetMs(block) else s.restBudgetMs,
            restLeftMs = restLeft,
            isLongRest = s.config.isLongRest(block),
            // Overtime reminders are alarms, not an end time to show.
            endsAt = if (s.mode == Mode.REST && !s.focusComplete && restLeft <= 0) null else nextBoundary(s),
        )
    }

    /** The session's focus and rest so far, including the running segment up to [now]. */
    fun timeline(session: Session, now: Long): List<Spell> {
        val s = advance(session, now).session
        return if (s.mode == Mode.FOCUS || s.mode == Mode.REST) logged(s, s.mode, now).timeline else s.timeline
    }

    // --- internals ---

    private inline fun act(
        session: Session,
        now: Long,
        block: (Session, MutableList<TimerEvent>) -> Session,
    ): Transition {
        val advanced = advance(session, now)
        val events = advanced.events.toMutableList()
        val changed = block(advanced.session, events)
        // A switch can land exactly on a boundary (e.g. an undo that completes focus).
        val settled = advance(changed, now)
        return Transition(settled.session, events + settled.events)
    }

    private fun focusLeftAtSegmentStart(s: Session) = (s.focusLengthMs - s.focusDoneMs).coerceAtLeast(0)

    private fun restLeftAtSegmentStart(s: Session) = s.restBudgetMs - s.restUsedMs

    /**
     * Index of the next overtime alert in a mid-block rest: 0 is "rest used up" when the budget
     * runs out, k is the reminder k × [TimerConfig.restOverReminderMs] later. Alerts whose time had
     * already passed when this segment started (it resumed from a pause in overtime) are skipped.
     * Null when no alert is coming: reminders are off and "rest used up" has fired or passed.
     */
    private fun nextOverAlert(s: Session): Long? {
        val interval = s.config.restOverReminderMs
        val overAtStart = -restLeftAtSegmentStart(s)
        val skipped = when {
            overAtStart < 0 -> 0
            interval <= 0 -> 1
            else -> overAtStart / interval + 1
        }
        val index = skipped + s.restOverAlerts
        return if (index > 0 && interval <= 0) null else index
    }

    private fun overAlertAt(s: Session, index: Long) =
        s.segmentStart + restLeftAtSegmentStart(s) + index * s.config.restOverReminderMs

    /** Adds the running segment's time to its clock, or to the previous one if it was a mis-tap. */
    private fun closeSegment(s: Session, at: Long, allowUndo: Boolean): Session {
        val duration = (at - s.segmentStart).coerceAtLeast(0)
        val undo = allowUndo && duration < UNDO_WINDOW_MS &&
            (s.previousMode == Mode.FOCUS || s.previousMode == Mode.REST)
        val mode = if (undo) s.previousMode else s.mode
        val logged = logged(s, mode, at)
        return when (mode) {
            Mode.FOCUS -> logged.copy(focusDoneMs = s.focusDoneMs + duration)
            Mode.REST -> logged.copy(restUsedMs = s.restUsedMs + duration)
            else -> s
        }
    }

    /**
     * Adds the running segment, up to [at], to the timeline as [mode] time. A spell of the same mode
     * and block as the last one extends it, which also folds a mis-tapped switch back into the spell
     * before.
     */
    private fun logged(s: Session, mode: Mode?, at: Long): Session {
        val duration = at - s.segmentStart
        if (duration <= 0 || (mode != Mode.FOCUS && mode != Mode.REST)) return s
        val last = s.timeline.lastOrNull()
        val timeline = if (last?.mode == mode && last.block == s.block) {
            s.timeline.dropLast(1) + last.copy(durationMs = last.durationMs + duration)
        } else {
            s.timeline + Spell(mode, duration, s.block)
        }
        return s.copy(timeline = timeline)
    }

    private fun enter(s: Session, mode: Mode, at: Long) =
        s.copy(mode = mode, previousMode = s.mode, segmentStart = at, restOverAlerts = 0)

    private fun resumeFromPause(s: Session, now: Long) = s.copy(
        mode = s.pausedFrom ?: Mode.FOCUS,
        pausedFrom = null,
        previousMode = null,
        segmentStart = now,
        restOverAlerts = 0,
    )

    private fun startBlock(s: Session, at: Long) = s.copy(
        mode = Mode.FOCUS,
        focusDoneMs = 0,
        restUsedMs = 0,
        segmentStart = at,
        previousMode = null,
        pausedFrom = null,
        restOverAlerts = 0,
    )

    private fun focusDone(s: Session, at: Long, events: MutableList<TimerEvent>): Session {
        val prompting = logged(s, Mode.FOCUS, at).copy(
            mode = if (s.config.restPromptMs > 0) Mode.REST_PROMPT else Mode.REST,
            focusDoneMs = s.focusLengthMs,
            segmentStart = at,
            previousMode = null,
            restOverAlerts = 0,
        )
        val budgetLeft = restLeftAtSegmentStart(prompting)
        events += TimerEvent.FocusDone(at, budgetLeft.coerceAtLeast(0))
        // Rest already spent mid-block: the block is done as soon as focus is.
        return if (budgetLeft <= 0) finishBlock(prompting, at, events) else prompting
    }

    /**
     * Leaves the rest prompt without resting: the next block starts at [at] with the rest left
     * added to its budget, or the session completes after the last block. With [announce] (the
     * prompt ran out on its own) a [TimerEvent.NextBlockStarted] is reported.
     */
    private fun skipRestToNextBlock(
        s: Session,
        at: Long,
        events: MutableList<TimerEvent>,
        announce: Boolean,
    ): Session {
        val carry = restLeftAtSegmentStart(s).coerceAtLeast(0)
        val finished = finishBlock(s, at, events, carryMs = carry, announceReady = false)
        if (finished.mode != Mode.READY) return finished
        if (announce) events += TimerEvent.NextBlockStarted(at, finished.block, carry)
        return startBlock(finished, at)
    }

    /**
     * Ends the current block. [carryMs] of unused rest is added to the next block's budget. With
     * [announceReady] off, the caller starts the next block itself and no BlockDone is reported.
     */
    private fun finishBlock(
        session: Session,
        at: Long,
        events: MutableList<TimerEvent>,
        carryMs: Long = 0,
        announceReady: Boolean = true,
    ): Session {
        val s = logged(session, session.mode, at)
        val next = s.block + 1
        return if (next >= s.config.blocksPerCycle) {
            events += TimerEvent.SessionCompleted(at)
            s.copy(mode = Mode.COMPLETE, block = next, segmentStart = at, previousMode = null, pausedFrom = null)
        } else {
            if (announceReady) events += TimerEvent.BlockDone(at, next)
            s.copy(
                mode = Mode.READY,
                block = next,
                focusDoneMs = 0,
                restUsedMs = 0,
                restCarryMs = carryMs,
                focusExtraMs = 0,
                restExtraMs = 0,
                segmentStart = at,
                previousMode = null,
                pausedFrom = null,
                restOverAlerts = 0,
            )
        }
    }
}
