package com.example.concentrato.timer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimerEngineTest {

    private val config = TimerConfig(
        focusMs = 25 * MINUTE_MS,
        shortRestMs = 5 * MINUTE_MS,
        longRestMs = 15 * MINUTE_MS,
        blocksPerCycle = 4,
    )
    private val t0 = 1_000_000L
    private fun at(minutes: Double) = t0 + (minutes * MINUTE_MS).toLong()
    private val Int.min get() = this * MINUTE_MS
    private val Int.sec get() = this * 1_000L

    @Test
    fun readmeExample_restMidBlockFreezesFocusAndSpendsRest() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.toggle(s, at(10.0)).session
        assertEquals(Mode.REST, s.mode)

        val resting = TimerEngine.snapshot(s, at(12.0))
        assertEquals(15.min, resting.focusLeftMs)
        assertEquals(3.min, resting.restLeftMs)

        s = TimerEngine.toggle(s, at(13.0)).session
        val back = TimerEngine.snapshot(s, at(13.0))
        assertEquals(Mode.FOCUS, back.mode)
        assertEquals(15.min, back.focusLeftMs)
        assertEquals(2.min, back.restLeftMs)

        // Focus ends 15 min later and the remaining 2 min of rest are offered.
        val t = TimerEngine.advance(s, at(28.0))
        assertEquals(Mode.REST_PROMPT, t.session.mode)
        assertEquals(at(28.0), t.session.segmentStart)
        assertEquals(2.min, (t.events.single() as TimerEvent.FocusDone).restLeftMs)
        assertEquals(2.min, TimerEngine.snapshot(t.session, at(28.0)).restLeftMs)
    }

    @Test
    fun focusDoneOffersRestInsteadOfStartingIt() {
        var s = TimerEngine.advance(TimerEngine.start(config, t0), at(25.0)).session
        assertEquals(Mode.REST_PROMPT, s.mode)
        assertEquals(at(25.0) + config.restPromptMs, TimerEngine.nextBoundary(s))
        // Rest does not run while the prompt waits.
        val waiting = TimerEngine.snapshot(s, at(25.0) + 20.sec)
        assertEquals(5.min, waiting.restLeftMs)
        assertEquals(0L, waiting.focusLeftMs)
        assertTrue(TimerEngine.canToggle(s, at(25.0) + 20.sec))

        // The switch starts the full rest from that moment.
        s = TimerEngine.toggle(s, at(25.0) + 20.sec).session
        assertEquals(Mode.REST, s.mode)
        assertEquals(at(30.0) + 20.sec, TimerEngine.nextBoundary(s))
    }

    @Test
    fun unansweredPromptStartsTheNextBlockAndSavesTheRest() {
        val s = TimerEngine.advance(TimerEngine.start(config, t0), at(25.0)).session
        val t = TimerEngine.advance(s, at(27.0))
        val started = at(25.0) + config.restPromptMs
        assertEquals(TimerEvent.NextBlockStarted(started, 1, 5.min), t.events.single())
        assertEquals(Mode.FOCUS, t.session.mode)
        assertEquals(1, t.session.block)
        assertEquals(started, t.session.segmentStart)
        val snap = TimerEngine.snapshot(t.session, at(27.0))
        assertEquals(25.min - (at(27.0) - started), snap.focusLeftMs)
        assertEquals(10.min, snap.restLeftMs)
    }

    @Test
    fun skipAtThePromptStartsTheNextBlockNowAndSavesTheRest() {
        var s = TimerEngine.advance(TimerEngine.start(config, t0), at(25.0)).session
        val t = TimerEngine.skip(s, at(25.0) + 10.sec)
        s = t.session
        assertTrue(t.events.none { it is TimerEvent.NextBlockStarted || it is TimerEvent.BlockDone })
        assertEquals(Mode.FOCUS, s.mode)
        assertEquals(1, s.block)
        assertEquals(10.min, TimerEngine.snapshot(s, at(26.0)).restLeftMs)
    }

    @Test
    fun promptWaitIsNeitherFocusNorRest() {
        var s = TimerEngine.advance(TimerEngine.start(config, t0), at(25.0)).session
        assertEquals(listOf(focus(25.min)), TimerEngine.timeline(s, at(25.0) + 20.sec))
        s = TimerEngine.toggle(s, at(25.0) + 20.sec).session
        assertEquals(listOf(focus(25.min), rest(1.min)), TimerEngine.timeline(s, at(26.0) + 20.sec))
    }

    @Test
    fun endOfBlockRestFinishesTheBlock() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.advance(s, at(25.0)).session
        s = TimerEngine.toggle(s, at(25.0)).session
        assertEquals(Mode.REST, s.mode)
        val t = TimerEngine.advance(s, at(30.0))
        assertEquals(Mode.READY, t.session.mode)
        assertEquals(1, t.session.block)
        assertEquals(TimerEvent.BlockDone(at(30.0), 1), t.events.single())
        assertNull(TimerEngine.nextBoundary(t.session))

        s = TimerEngine.toggle(t.session, at(31.0)).session
        val snap = TimerEngine.snapshot(s, at(31.0))
        assertEquals(Mode.FOCUS, snap.mode)
        assertEquals(2, snap.blockNumber)
        assertEquals(25.min, snap.focusLeftMs)
        assertEquals(5.min, snap.restLeftMs)
    }

    @Test
    fun restPastTheBudgetGoesIntoOvertimeAndAlerts() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.toggle(s, at(10.0)).session
        assertEquals(at(15.0), TimerEngine.nextBoundary(s))

        val t = TimerEngine.advance(s, at(15.5))
        assertEquals(Mode.REST, t.session.mode)
        assertEquals(TimerEvent.RestUsedUp(at(15.0), 15.min), t.events.single())

        val snap = TimerEngine.snapshot(t.session, at(17.0))
        assertEquals((-2).min, snap.restLeftMs)
        assertEquals(15.min, snap.focusLeftMs)
        assertNull(snap.endsAt) // reminders are not an end time
    }

    @Test
    fun overtimeRemindsEveryMinuteUntilSwitchingBack() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.toggle(s, at(10.0)).session
        s = TimerEngine.advance(s, at(15.0)).session // rest used up
        assertEquals(at(16.0), TimerEngine.nextBoundary(s))

        var t = TimerEngine.advance(s, at(16.0))
        assertEquals(TimerEvent.RestOverReminder(at(16.0), 1.min, 15.min), t.events.single())
        assertEquals(at(17.0), TimerEngine.nextBoundary(t.session))
        t = TimerEngine.advance(t.session, at(17.5))
        assertEquals(TimerEvent.RestOverReminder(at(17.0), 2.min, 15.min), t.events.single())

        // Back to focus: no more reminders.
        s = TimerEngine.toggle(t.session, at(17.5)).session
        assertEquals(Mode.FOCUS, s.mode)
        assertEquals(at(32.5), TimerEngine.nextBoundary(s))
    }

    @Test
    fun overtimeRemindersMissedWhileAwayCollapseIntoOne() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.toggle(s, at(10.0)).session
        val t = TimerEngine.advance(s, at(25.5))
        assertEquals(TimerEvent.RestOverReminder(at(25.0), 10.min, 15.min), t.events.single())
        assertEquals(at(26.0), TimerEngine.nextBoundary(t.session))
        assertTrue(TimerEngine.advance(t.session, at(25.9)).events.isEmpty())
    }

    @Test
    fun pauseStopsOvertimeRemindersAndResumingPicksThemUpWithoutRepeats() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.toggle(s, at(10.0)).session
        s = TimerEngine.advance(s, at(16.5)).session // used up at 15, reminder at 16
        s = TimerEngine.pause(s, at(16.5)).session
        assertNull(TimerEngine.nextBoundary(s))

        // 1:30 over when paused: the next reminder is at 2:00 over, 30 s after resuming.
        s = TimerEngine.resume(s, at(40.0)).session
        assertEquals(at(40.5), TimerEngine.nextBoundary(s))
        val t = TimerEngine.advance(s, at(40.5))
        assertEquals(TimerEvent.RestOverReminder(at(40.5), 2.min, 15.min), t.events.single())
    }

    @Test
    fun overtimeReminderIntervalComesFromTheConfig() {
        var s = TimerEngine.start(config.copy(restOverReminderMs = 3.min), t0)
        s = TimerEngine.toggle(s, at(10.0)).session
        s = TimerEngine.advance(s, at(15.0)).session
        assertEquals(at(18.0), TimerEngine.nextBoundary(s))
        val t = TimerEngine.advance(s, at(22.0))
        assertEquals(TimerEvent.RestOverReminder(at(21.0), 6.min, 15.min), t.events.single())
        assertEquals(at(24.0), TimerEngine.nextBoundary(t.session))
    }

    @Test
    fun overtimeRemindersOff_alertsOnlyOnce() {
        var s = TimerEngine.start(config.copy(restOverReminderMs = 0), t0)
        s = TimerEngine.toggle(s, at(10.0)).session
        assertEquals(at(15.0), TimerEngine.nextBoundary(s))
        val t = TimerEngine.advance(s, at(16.0))
        assertEquals(TimerEvent.RestUsedUp(at(15.0), 15.min), t.events.single())
        assertNull(TimerEngine.nextBoundary(t.session))
        assertTrue(TimerEngine.advance(t.session, at(40.0)).events.isEmpty())

        // Resuming in overtime does not repeat the alert either.
        s = TimerEngine.resume(TimerEngine.pause(t.session, at(16.0)).session, at(20.0)).session
        assertNull(TimerEngine.nextBoundary(s))
        assertTrue(TimerEngine.advance(s, at(30.0)).events.isEmpty())
    }

    @Test
    fun endOfBlockRestHasNoOvertimeReminders() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.toggle(TimerEngine.advance(s, at(25.0)).session, at(25.0)).session
        val t = TimerEngine.advance(s, at(32.0))
        assertEquals(Mode.READY, t.session.mode)
        assertTrue(t.events.none { it is TimerEvent.RestUsedUp || it is TimerEvent.RestOverReminder })
    }

    @Test
    fun restAlreadySpent_blockEndsWhenFocusDoes() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.toggle(s, at(5.0)).session
        s = TimerEngine.toggle(s, at(12.0)).session // 7 min of rest: 2 over budget
        val t = TimerEngine.advance(s, at(32.0))
        assertEquals(Mode.READY, t.session.mode)
        assertTrue(t.events[0] is TimerEvent.FocusDone)
        assertEquals(TimerEvent.BlockDone(at(32.0), 1), t.events[1])
    }

    @Test
    fun switchingDuringEndOfBlockRestStartsTheNextBlock() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.toggle(TimerEngine.advance(s, at(25.0)).session, at(25.0)).session
        val t = TimerEngine.toggle(s, at(27.0))
        assertEquals(Mode.FOCUS, t.session.mode)
        assertEquals(1, t.session.block)
        assertEquals(at(27.0), t.session.segmentStart)
    }

    @Test
    fun restLeftWhenSwitchingToFocusCarriesIntoTheNextBlock() {
        var s = TimerEngine.start(config, t0)
        // Focus ends at 25:00 and rest starts; switch back after 1 min, with 4 of the 5 min left.
        s = TimerEngine.toggle(TimerEngine.advance(s, at(25.0)).session, at(25.0)).session
        s = TimerEngine.toggle(s, at(26.0)).session
        val next = TimerEngine.snapshot(s, at(26.0))
        assertEquals(2, next.blockNumber)
        assertEquals(9.min, next.restTotalMs)
        assertEquals(9.min, next.restLeftMs)

        // The carried rest is spendable mid-block and at the end of the block.
        s = TimerEngine.toggle(s, at(36.0)).session
        s = TimerEngine.toggle(s, at(38.0)).session
        assertEquals(7.min, TimerEngine.snapshot(s, at(38.0)).restLeftMs)
        s = TimerEngine.advance(s, at(53.0)).session
        assertEquals(Mode.REST_PROMPT, s.mode)
        s = TimerEngine.toggle(s, at(53.0)).session
        assertEquals(at(60.0), TimerEngine.nextBoundary(s))

        // It keeps accumulating: 5 min left at 55:00 goes on top of block 3's 5 min.
        s = TimerEngine.toggle(s, at(55.0)).session
        assertEquals(10.min, TimerEngine.snapshot(s, at(55.0)).restLeftMs)
    }

    @Test
    fun restThatRunsOutOrIsSkippedDoesNotCarry() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.toggle(TimerEngine.advance(s, at(25.0)).session, at(25.0)).session
        s = TimerEngine.advance(s, at(30.0)).session
        s = TimerEngine.toggle(s, at(31.0)).session
        assertEquals(5.min, TimerEngine.snapshot(s, at(31.0)).restLeftMs)

        s = TimerEngine.toggle(TimerEngine.advance(s, at(56.0)).session, at(56.0)).session
        s = TimerEngine.skip(s, at(57.0)).session
        assertEquals(Mode.READY, s.mode)
        s = TimerEngine.toggle(s, at(58.0)).session
        assertEquals(5.min, TimerEngine.snapshot(s, at(58.0)).restLeftMs)
    }

    @Test
    fun quickSecondSwitchUndoesAMisTap() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.toggle(s, at(10.0)).session // to rest
        s = TimerEngine.toggle(s, at(10.0) + 3.sec).session // back within the undo window
        val snap = TimerEngine.snapshot(s, at(10.0) + 3.sec)
        assertEquals(Mode.FOCUS, snap.mode)
        assertEquals(5.min, snap.restLeftMs) // no rest spent
        assertEquals(15.min - 3.sec, snap.focusLeftMs) // the 3 s counted as focus
    }

    @Test
    fun quickSecondSwitchFromRestSideCountsAsRest() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.toggle(s, at(10.0)).session // rest
        s = TimerEngine.toggle(s, at(12.0)).session // focus (2 min rest spent)
        s = TimerEngine.toggle(s, at(12.0) + 2.sec).session // mis-tap: back to rest
        val snap = TimerEngine.snapshot(s, at(12.0) + 2.sec)
        assertEquals(Mode.REST, snap.mode)
        assertEquals(15.min, snap.focusLeftMs)
        assertEquals(3.min - 2.sec, snap.restLeftMs)
    }

    @Test
    fun slowSwitchesAreNotUndone() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.toggle(s, at(10.0)).session
        s = TimerEngine.toggle(s, at(10.0) + UNDO_WINDOW_MS).session
        assertEquals(5.min - UNDO_WINDOW_MS, TimerEngine.snapshot(s, at(11.0)).restLeftMs)
    }

    @Test
    fun cannotSwitchToRestWithNoRestLeft() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.toggle(s, at(5.0)).session
        s = TimerEngine.toggle(s, at(11.0)).session // 6 min rest: budget spent
        // Blocked straight away, even inside the undo window right after leaving rest.
        assertFalse(TimerEngine.canToggle(s, at(11.0)))
        assertFalse(TimerEngine.canToggle(s, at(11.0) + 2.sec))
        assertEquals(Mode.FOCUS, TimerEngine.toggle(s, at(11.0) + 2.sec).session.mode)
        assertFalse(TimerEngine.canToggle(s, at(12.0)))
        assertTrue(TimerEngine.canToggle(TimerEngine.start(config, t0), at(1.0)))
    }

    @Test
    fun pauseFreezesBothClocksAndIsNotRest() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.pause(s, at(10.0)).session
        assertEquals(Mode.PAUSED, s.mode)
        assertNull(TimerEngine.nextBoundary(s))
        val paused = TimerEngine.snapshot(s, at(40.0))
        assertEquals(15.min, paused.focusLeftMs)
        assertEquals(5.min, paused.restLeftMs)

        s = TimerEngine.resume(s, at(40.0)).session
        assertEquals(Mode.FOCUS, s.mode)
        assertEquals(at(55.0), TimerEngine.nextBoundary(s))
    }

    @Test
    fun pauseDuringRestResumesResting() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.toggle(s, at(10.0)).session
        s = TimerEngine.pause(s, at(11.0)).session
        s = TimerEngine.toggle(s, at(20.0)).session // the switch resumes when paused
        val snap = TimerEngine.snapshot(s, at(20.0))
        assertEquals(Mode.REST, snap.mode)
        assertEquals(4.min, snap.restLeftMs)
    }

    @Test
    fun skipFocusThenSkipRest() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.skip(s, at(10.0)).session
        assertEquals(Mode.REST, s.mode)
        assertEquals(0L, TimerEngine.snapshot(s, at(10.0)).focusLeftMs)
        assertEquals(at(15.0), TimerEngine.nextBoundary(s))
        s = TimerEngine.skip(s, at(11.0)).session
        assertEquals(Mode.READY, s.mode)
        assertEquals(1, s.block)
    }

    @Test
    fun lastBlockHasLongRestThenCompletes() {
        var s = TimerEngine.start(config, t0)
        var now = t0
        repeat(3) {
            now += 25.min
            s = TimerEngine.toggle(TimerEngine.advance(s, now).session, now).session // start rest
            now += 5.min
            s = TimerEngine.advance(s, now).session
            assertEquals(Mode.READY, s.mode)
            s = TimerEngine.toggle(s, now).session
        }
        assertTrue(TimerEngine.snapshot(s, now).isLongRest)
        now += 25.min
        s = TimerEngine.advance(s, now).session
        assertEquals(15.min, TimerEngine.snapshot(s, now).restLeftMs)
        s = TimerEngine.toggle(s, now).session
        val done = TimerEngine.advance(s, now + 15.min)
        assertEquals(Mode.COMPLETE, done.session.mode)
        assertTrue(done.events.last() is TimerEvent.SessionCompleted)
        assertNull(TimerEngine.nextBoundary(done.session))
    }

    @Test
    fun unansweredPromptAfterTheLastBlockCompletesTheSession() {
        val s = TimerEngine.advance(TimerEngine.start(config.copy(blocksPerCycle = 1), t0), at(25.0)).session
        assertEquals(Mode.REST_PROMPT, s.mode)
        assertTrue(TimerEngine.snapshot(s, at(25.0)).isLongRest)
        val t = TimerEngine.advance(s, at(26.0))
        assertEquals(Mode.COMPLETE, t.session.mode)
        assertEquals(TimerEvent.SessionCompleted(at(25.0) + config.restPromptMs), t.events.single())
    }

    @Test
    fun promptLengthComesFromTheConfig() {
        val s = TimerEngine.advance(TimerEngine.start(config.copy(restPromptMs = 90.sec), t0), at(25.0)).session
        assertEquals(at(25.0) + 90.sec, TimerEngine.nextBoundary(s))
        assertEquals(Mode.REST_PROMPT, TimerEngine.advance(s, at(25.0) + 60.sec).session.mode)
        assertEquals(Mode.FOCUS, TimerEngine.advance(s, at(25.0) + 90.sec).session.mode)
    }

    @Test
    fun promptOff_restStartsOnItsOwn() {
        var s = TimerEngine.start(config.copy(restPromptMs = 0), t0)
        val t = TimerEngine.advance(s, at(25.0))
        s = t.session
        assertEquals(Mode.REST, s.mode)
        assertEquals(at(25.0), s.segmentStart)
        assertEquals(TimerEvent.FocusDone(at(25.0), 5.min), t.events.single())
        assertEquals(at(30.0), TimerEngine.nextBoundary(s))
        assertEquals(Mode.READY, TimerEngine.advance(s, at(30.0)).session.mode)
    }

    @Test
    fun advanceResolvesSeveralBoundariesAtOnce() {
        // e.g. the process was dead across focus end and rest end.
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.toggle(TimerEngine.advance(s, at(25.0)).session, at(25.0)).session
        val t = TimerEngine.advance(s, at(45.0))
        assertEquals(Mode.READY, t.session.mode)
        assertEquals(at(30.0), t.session.segmentStart)
        assertEquals(1, t.events.size)

        // Focus end, the unanswered prompt and the next block's focus end, all while away.
        val away = TimerEngine.advance(TimerEngine.start(config, t0), at(50.75))
        assertEquals(Mode.REST_PROMPT, away.session.mode)
        assertEquals(1, away.session.block)
        assertEquals(3, away.events.size)
    }

    @Test
    fun focusNeverGoesNegative() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.toggle(s, at(24.0)).session
        val snap = TimerEngine.snapshot(s, at(200.0))
        assertEquals(1.min, snap.focusLeftMs)
        assertFalse(snap.restLeftMs > 0)
    }

    @Test
    fun actionsAfterCompleteAreNoOps() {
        var s = TimerEngine.start(config.copy(blocksPerCycle = 1), t0)
        s = TimerEngine.advance(s, at(45.0)).session // focus 25 + long rest 15
        assertEquals(Mode.COMPLETE, s.mode)
        val again = TimerEngine.toggle(s, at(46.0))
        assertEquals(s, again.session)
        assertTrue(again.events.isEmpty())
    }

    private fun focus(ms: Long, block: Int = 0) = Spell(Mode.FOCUS, ms, block)
    private fun rest(ms: Long, block: Int = 0) = Spell(Mode.REST, ms, block)

    @Test
    fun timelineRecordsFocusAndRestInOrderAcrossBlocks() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.toggle(s, at(10.0)).session // interrupted
        s = TimerEngine.toggle(s, at(13.0)).session // back to focus
        // Focus ends at 28 and rest is taken, the 2 min left end at 30, block 2 starts at 31.
        s = TimerEngine.toggle(TimerEngine.advance(s, at(28.0)).session, at(28.0)).session
        s = TimerEngine.toggle(s, at(31.0)).session
        assertEquals(
            listOf(focus(10.min), rest(3.min), focus(15.min), rest(2.min), focus(4.min, block = 1)),
            TimerEngine.timeline(s, at(35.0)),
        )
    }

    @Test
    fun timelineLeavesOutPausesAndFoldsInMisTaps() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.pause(s, at(5.0)).session
        s = TimerEngine.resume(s, at(8.0)).session
        s = TimerEngine.toggle(s, at(10.0)).session
        s = TimerEngine.toggle(s, at(10.0) + 2.sec).session // mis-tap: undone
        assertEquals(listOf(focus(14.min)), TimerEngine.timeline(s, at(17.0)))
    }

    @Test
    fun timelineStopsWhilePausedAndAfterSkips() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.skip(s, at(4.0)).session // to rest with 5 min budget
        s = TimerEngine.pause(s, at(6.0)).session
        assertEquals(listOf(focus(4.min), rest(2.min)), TimerEngine.timeline(s, at(50.0)))
    }

    @Test
    fun timelineKeepsBlocksApartEvenWhenFocusFollowsFocus() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.toggle(s, at(1.0)).session
        s = TimerEngine.toggle(s, at(6.0)).session // the whole 5 min of rest spent mid-block
        // Focus ends at 30 with no rest left, so the block ends there; block 2 starts at 32.
        s = TimerEngine.toggle(TimerEngine.advance(s, at(31.0)).session, at(32.0)).session
        assertEquals(
            listOf(focus(1.min), rest(5.min), focus(24.min), focus(3.min, block = 1)),
            TimerEngine.timeline(s, at(35.0)),
        )
    }

    // --- editing the time left ---

    @Test
    fun editingFocusLengthensOrShortensOnlyThisBlock() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.setTimeLeft(s, at(10.0), Mode.FOCUS, 20.min).session
        val snap = TimerEngine.snapshot(s, at(10.0))
        assertEquals(20.min, snap.focusLeftMs)
        assertEquals(30.min, snap.focusTotalMs)
        assertEquals(5.min, snap.restLeftMs)
        assertEquals(at(30.0), TimerEngine.nextBoundary(s))

        s = TimerEngine.setTimeLeft(s, at(12.0), Mode.FOCUS, 3.min).session
        assertEquals(at(15.0), TimerEngine.nextBoundary(s))
        assertEquals(listOf(focus(15.min)), TimerEngine.timeline(s, at(15.0)))

        // Rest runs out at 20; the next block has the configured length again.
        s = TimerEngine.toggle(TimerEngine.advance(s, at(15.0)).session, at(15.0)).session
        s = TimerEngine.toggle(TimerEngine.advance(s, at(21.0)).session, at(21.0)).session
        val next = TimerEngine.snapshot(s, at(21.0))
        assertEquals(2, next.blockNumber)
        assertEquals(25.min, next.focusLeftMs)
        assertEquals(25.min, next.focusTotalMs)
    }

    @Test
    fun editingFocusWhilePausedTakesEffectOnResume() {
        var s = TimerEngine.pause(TimerEngine.start(config, t0), at(10.0)).session
        s = TimerEngine.setTimeLeft(s, at(12.0), Mode.FOCUS, 20.min).session
        assertEquals(Mode.PAUSED, s.mode)
        assertEquals(20.min, TimerEngine.snapshot(s, at(30.0)).focusLeftMs)
        s = TimerEngine.resume(s, at(40.0)).session
        assertEquals(at(60.0), TimerEngine.nextBoundary(s))
    }

    @Test
    fun focusSetToNothingLeftEndsFocusNow() {
        val t = TimerEngine.setTimeLeft(TimerEngine.start(config, t0), at(10.0), Mode.FOCUS, 0)
        assertEquals(Mode.REST_PROMPT, t.session.mode)
        assertEquals(TimerEvent.FocusDone(at(10.0), 5.min), t.events.single())
    }

    @Test
    fun editingRestInOvertimeGivesANewBudgetAndAlertsAgainWhenItRunsOut() {
        var s = TimerEngine.start(config, t0)
        s = TimerEngine.toggle(s, at(10.0)).session
        s = TimerEngine.advance(s, at(17.0)).session // 2 min over, alerts fired
        s = TimerEngine.setTimeLeft(s, at(17.0), Mode.REST, 3.min).session
        val snap = TimerEngine.snapshot(s, at(17.0))
        assertEquals(3.min, snap.restLeftMs)
        assertEquals(10.min, snap.restTotalMs)
        assertEquals(15.min, snap.focusLeftMs)
        assertEquals(at(20.0), TimerEngine.nextBoundary(s))
        assertEquals(TimerEvent.RestUsedUp(at(20.0), 15.min), TimerEngine.advance(s, at(20.5)).events.single())
        assertEquals(listOf(focus(10.min), rest(8.min)), TimerEngine.timeline(s, at(18.0)))
    }

    @Test
    fun editingRestAtThePromptChangesTheRestOffered() {
        var s = TimerEngine.advance(TimerEngine.start(config, t0), at(25.0)).session
        s = TimerEngine.setTimeLeft(s, at(25.0) + 10.sec, Mode.REST, 8.min).session
        assertEquals(Mode.REST_PROMPT, s.mode)
        assertEquals(8.min, TimerEngine.snapshot(s, at(25.0) + 10.sec).restLeftMs)
        s = TimerEngine.toggle(s, at(25.0) + 20.sec).session
        assertEquals(at(33.0) + 20.sec, TimerEngine.nextBoundary(s))
    }

    @Test
    fun editingEndOfBlockRestMovesWhenTheBlockEnds() {
        var s = TimerEngine.advance(TimerEngine.start(config, t0), at(25.0)).session
        s = TimerEngine.toggle(s, at(25.0)).session
        s = TimerEngine.setTimeLeft(s, at(27.0), Mode.REST, 1.min).session
        assertEquals(at(28.0), TimerEngine.nextBoundary(s))
        val t = TimerEngine.advance(s, at(28.0))
        assertEquals(Mode.READY, t.session.mode)
        assertEquals(5.min, TimerEngine.snapshot(t.session, at(28.0)).restLeftMs)
    }

    @Test
    fun onlyTheShownClockCanBeEdited() {
        val s = TimerEngine.start(config, t0)
        assertEquals(Mode.FOCUS, TimerEngine.editableClock(s, at(1.0)))
        assertEquals(s, TimerEngine.setTimeLeft(s, at(1.0), Mode.REST, 10.min).session)

        val resting = TimerEngine.toggle(s, at(1.0)).session
        assertEquals(Mode.REST, TimerEngine.editableClock(resting, at(2.0)))
        assertEquals(Mode.REST, TimerEngine.editableClock(TimerEngine.pause(resting, at(2.0)).session, at(3.0)))

        // Between blocks nothing is running.
        val ready = TimerEngine.skip(TimerEngine.skip(s, at(1.0)).session, at(2.0)).session
        assertEquals(Mode.READY, ready.mode)
        assertNull(TimerEngine.editableClock(ready, at(3.0)))
        assertEquals(ready, TimerEngine.setTimeLeft(ready, at(3.0), Mode.FOCUS, 10.min).session)
    }
}
