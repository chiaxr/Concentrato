package com.example.concentrato.presentation

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.pager.HorizontalPager
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.wear.compose.material3.AnimatedPage
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.HorizontalPageIndicator
import androidx.wear.compose.material3.HorizontalPagerScaffold
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.onehandedgesture.OneHandedGestureAction
import androidx.wear.compose.material3.onehandedgesture.OneHandedGestureClickIndicator
import androidx.wear.compose.material3.onehandedgesture.OneHandedGestureClickIndicatorState
import androidx.wear.compose.material3.onehandedgesture.OneHandedGesturePriority
import androidx.wear.compose.material3.onehandedgesture.oneHandedGesture
import androidx.wear.compose.material3.onehandedgesture.rememberOneHandedGestureConfiguration
import com.example.concentrato.R
import com.example.concentrato.data.AppState
import com.example.concentrato.timer.Mode
import com.example.concentrato.timer.Session
import com.example.concentrato.timer.Spell
import com.example.concentrato.timer.TimerEngine
import com.example.concentrato.timer.formatClock
import com.example.concentrato.timer.formatDuration
import com.example.concentrato.timer.formatMinutesCeil
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Muted rest colour, for the "No rest left" hint. */
private val RestDim = Color(0xFF6E8F88)
private val FocusTrack = Color(0xFF211B18)
private val RestTrack = Color(0xFF16211F)
private val PausedTrack = Color(0xFF1E2023)

private val DisabledButton = Color(0xFF2A2D32)
private val DisabledButtonContent = Color(0xFF6B7078)

private val RingStroke = 3.dp
private val SessionTrack = Color(0xFF1E2023)

/** The break in the session arc between blocks, and where the start of the session meets now. */
private val BlockBreak = 5.dp
private val ButtonLift = 6.dp
private val PageIndicatorLift = 58.dp
private val TopInset = 30.dp
private val BottomInset = 70.dp

private val NoTimeText: @Composable () -> Unit = {}

/**
 * Home: two pages. The first shows only the two clocks and the switch; swiping left reaches the
 * controls (pause, skip, end, settings). A long press on the clock calls [onEditTime] with the
 * clock (FOCUS or REST) to edit.
 */
@Composable
fun HomeScreen(
    state: AppState,
    viewModel: TimerViewModel,
    onOpenSettings: () -> Unit,
    onEditTime: (Mode) -> Unit,
) {
    val pagerState = rememberPagerState(pageCount = { 2 })
    // Opening from the tile or a notification always shows the timer page.
    LaunchedEffect(viewModel.homeRequests) {
        if (viewModel.homeRequests > 0) pagerState.scrollToPage(0)
    }
    HorizontalPagerScaffold(
        pagerState = pagerState,
        // On the timer page the dots sit above the switch button; they slide down to the edge as
        // the controls page (which has no bottom button) comes in.
        pageIndicator = {
            HorizontalPageIndicator(
                pagerState,
                modifier = Modifier.offset {
                    val progress = (pagerState.currentPage + pagerState.currentPageOffsetFraction).coerceIn(0f, 1f)
                    IntOffset(0, -(PageIndicatorLift.toPx() * (1f - progress)).roundToInt())
                },
            )
        },
    ) {
        // Both pages stay composed, so a swipe only moves them instead of building the incoming
        // page (scaffold, list, arcs) during the first frames of the gesture.
        HorizontalPager(state = pagerState, beyondViewportPageCount = 1) { page ->
            AnimatedPage(pageIndex = page, pagerState = pagerState) {
                if (page == 0) {
                    TimerPage(state, viewModel, gestureActive = pagerState.currentPage == 0, onEditTime = onEditTime)
                } else {
                    ControlsPage(state, viewModel, onOpenSettings)
                }
            }
        }
    }
}

// --- page 1: the clocks ---

private enum class Running { FOCUS, REST }

private data class TimerUi(
    val label: String,
    val labelColor: Color,
    /** Which clock is drawn large; the other stays small in its own position. */
    val big: Running,
    val focusText: String,
    val restText: String,
    /** Remaining fraction of the big clock, drawn as an arc centred on the bottom. */
    val ringFraction: Float,
    val ringColor: Color,
    val trackColor: Color,
    val button: SwitchUi,
    /** A short line under the clock explaining a disabled switch. */
    val hint: String? = null,
)

/**
 * How the switch looks and what it allows. Kept apart from the clock texts, which change every
 * second, so the button only recomposes when one of these changes.
 */
private data class SwitchUi(
    val color: Color,
    val contentColor: Color,
    @param:DrawableRes val icon: Int,
    val label: String,
    /** False in focus once the block's rest is spent: the switch is greyed out. */
    val canSwitch: Boolean = true,
    /** True while focus or rest is running: a long press on the switch pauses. */
    val canPause: Boolean = false,
)

/** What the large clock shows; the switch animation runs whenever this changes. */
private data class ClockFace(val label: String, val color: Color, val running: Running)

@Composable
private fun TimerPage(state: AppState, viewModel: TimerViewModel, gestureActive: Boolean, onEditTime: (Mode) -> Unit) {
    val session = state.session
    val now = rememberTimelineNow(viewModel::now, anchor = session?.segmentStart ?: 0, ticking = session != null)
    val ui = timerUi(state, session, now)
    val ambient = LocalAmbient.current.isAmbient
    // Stable callbacks, so the switch can skip the once-a-second recomposition.
    val onToggle = remember(viewModel) { { viewModel.toggle() } }
    val onPause = remember(viewModel) { { viewModel.pause() } }
    // The shown clock, while it is one that can be edited. A long press anywhere in the clock area
    // (above the switch) opens its editor; a press that turns into a swipe is left to the pager,
    // since the tap detector gives up once the pager takes the drag.
    val editClock = if (session != null && !ambient) TimerEngine.editableClock(session, now) else null
    val haptics = LocalHapticFeedback.current
    // Read through state, so a new callback doesn't restart the gesture handler mid-press.
    val currentOnEditTime by rememberUpdatedState(onEditTime)
    val editModifier = remember(editClock, haptics) {
        if (editClock == null) {
            Modifier
        } else {
            Modifier.pointerInput(editClock) {
                detectTapGestures(onLongPress = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    currentOnEditTime(editClock)
                })
            }
        }
    }

    // The wall clock is the system time text at the top of the screen.
    ScreenScaffold(timeText = if (ambient) NoTimeText else null) { _ ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Only the running clock is shown, in the largest numeral style that fits the space
            // between the time text and the switch at this screen size and font scale.
            val fontScale = LocalDensity.current.fontScale
            val room = maxHeight - TopInset - BottomInset - 22.dp * fontScale
            val typography = MaterialTheme.typography
            val bigStyle = when {
                60.dp * fontScale <= room -> typography.numeralExtraLarge
                50.dp * fontScale <= room -> typography.numeralLarge
                else -> typography.numeralMedium
            }

            AnimatedContent(
                targetState = ClockFace(ui.label, ui.labelColor, ui.big),
                transitionSpec = {
                    val down = targetState.running == Running.REST
                    (slideInVertically { if (down) it / 3 else -it / 3 } + fadeIn()) togetherWith
                        (slideOutVertically { if (down) -it / 3 else it / 3 } + fadeOut())
                },
                contentAlignment = Alignment.Center,
                label = "clock",
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 16.dp, end = 16.dp, top = TopInset, bottom = BottomInset)
                    .then(editModifier),
            ) { face ->
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val time = if (face.running == Running.FOCUS) ui.focusText else ui.restText
                    ClockLabel(face.label, face.color)
                    BigClock(time, "${face.label}: $time", bigStyle, editable = editClock != null && face.running == ui.big) {
                        editClock?.let(onEditTime)
                    }
                    if (ui.hint != null && face.running == ui.big) {
                        Text(ui.hint, style = typography.bodySmall, color = RestDim, maxLines = 1)
                    }
                }
            }

            val ringColor by animateColorAsState(ui.ringColor, label = "ring")
            val trackColor by animateColorAsState(ui.trackColor, label = "track")
            SwitchButton(
                ui = ui.button,
                gestureActive = gestureActive && !ambient && ui.button.canSwitch,
                onClick = onToggle,
                onLongPress = onPause,
                // Lifted a little so the button's bottom edge clears the ring.
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = ButtonLift),
            )

            // Drawn last so the thin ring stays visible near the button.
            RemainingRing(ui.ringFraction, ringColor, trackColor, RingStroke)
        }
    }
}

@Composable
private fun timerUi(state: AppState, session: Session?, now: Long): TimerUi {
    val colors = MaterialTheme.colorScheme
    val config = session?.config ?: state.settings.config
    val snap = session?.let { TimerEngine.snapshot(it, now) }
    val focusLeft = snap?.focusLeftMs ?: config.focusMs
    val restLeft = snap?.restLeftMs ?: config.restBudgetMs(0)
    val focusText = formatClock(focusLeft, roundUp = true)
    val restText = if (restLeft >= 0) formatClock(restLeft, roundUp = true) else "+" + formatClock(-restLeft)
    val focusFraction = focusLeft.toFloat() / (snap?.focusTotalMs ?: config.focusMs)
    val restFraction = restLeft.coerceAtLeast(0).toFloat() / (snap?.restTotalMs ?: config.restBudgetMs(0))

    return when (snap?.mode) {
        Mode.FOCUS -> {
            val canSwitch = TimerEngine.canToggle(session, now)
            TimerUi(
                label = "FOCUS", labelColor = colors.primary, big = Running.FOCUS,
                focusText = focusText, restText = restText,
                ringFraction = focusFraction, ringColor = colors.primary, trackColor = FocusTrack,
                button = SwitchUi(
                    colors.primary, colors.onPrimary, R.drawable.ic_swap,
                    label = if (canSwitch) "Switch to rest" else "No rest left in this block",
                    canSwitch = canSwitch,
                    canPause = true,
                ),
                hint = if (canSwitch) null else "No rest left",
            )
        }
        Mode.REST -> TimerUi(
            label = when {
                restLeft < 0 -> "REST · OVER"
                snap.isLongRest && snap.focusLeftMs == 0L -> "LONG REST"
                else -> "REST"
            },
            labelColor = colors.secondary, big = Running.REST,
            focusText = focusText, restText = restText,
            ringFraction = restFraction, ringColor = colors.secondary, trackColor = RestTrack,
            button = SwitchUi(colors.secondary, colors.onSecondary, R.drawable.ic_swap, "Switch to focus", canPause = true),
        )
        // Focus is done: the block's rest is offered, and the next block starts if it isn't taken.
        Mode.REST_PROMPT -> {
            val promptLeft = (snap.endsAt ?: now) - now
            val next = if (snap.blockNumber < snap.totalBlocks) "Focus" else "Ends"
            TimerUi(
                label = if (snap.isLongRest) "LONG REST?" else "REST?",
                labelColor = colors.secondary, big = Running.REST,
                focusText = focusText, restText = restText,
                ringFraction = promptLeft.toFloat() / session.config.restPromptMs,
                ringColor = colors.secondary, trackColor = RestTrack,
                button = SwitchUi(colors.secondary, colors.onSecondary, R.drawable.ic_play, "Start rest"),
                hint = "$next in ${formatClock(promptLeft, roundUp = true)}",
            )
        }
        Mode.PAUSED -> {
            val wasResting = snap.pausedFrom == Mode.REST
            TimerUi(
                label = "PAUSED", labelColor = colors.onSurfaceVariant,
                big = if (wasResting) Running.REST else Running.FOCUS,
                focusText = focusText, restText = restText,
                ringFraction = if (wasResting) restFraction else focusFraction,
                ringColor = colors.onSurfaceVariant, trackColor = PausedTrack,
                button = SwitchUi(colors.onSurfaceVariant, colors.surfaceContainer, R.drawable.ic_play, "Resume"),
            )
        }
        // Idle or between blocks: the next block's full clocks and a start button.
        else -> TimerUi(
            label = if (snap == null) "READY" else "BLOCK ${snap.blockNumber} READY",
            labelColor = colors.primary, big = Running.FOCUS,
            focusText = focusText, restText = restText,
            ringFraction = 0f, ringColor = colors.primary, trackColor = FocusTrack,
            button = SwitchUi(colors.primary, colors.onPrimary, R.drawable.ic_play, "Start focus"),
        )
    }
}

@Composable
private fun ClockLabel(text: String, color: Color) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
}

@Composable
private fun BigClock(text: String, description: String, style: TextStyle, editable: Boolean, onEdit: () -> Unit) {
    Text(
        text,
        style = style,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        modifier = Modifier.semantics {
            contentDescription = description
            if (editable) onLongClick(label = "Edit time left") { onEdit(); true }
        },
    )
}

/**
 * The remaining time as an arc centred on the bottom of the screen. It closes in from the top,
 * symmetrically, so the last minutes sit as a short arc at the bottom.
 */
@Composable
private fun RemainingRing(fraction: Float, color: Color, track: Color, stroke: Dp) {
    Canvas(Modifier.fillMaxSize()) {
        val width = stroke.toPx()
        val topLeft = Offset(width / 2, width / 2)
        val arcSize = Size(size.width - width, size.height - width)
        drawArc(track, 0f, 360f, useCenter = false, topLeft = topLeft, size = arcSize, style = Stroke(width))
        val sweep = 360f * fraction.coerceIn(0f, 1f)
        if (sweep > 0.5f) {
            // Compose measures angles clockwise from 3 o'clock, so the bottom is 90°.
            drawArc(
                color, 90f - sweep / 2, sweep, useCenter = false, topLeft = topLeft, size = arcSize,
                style = Stroke(width, cap = StrokeCap.Round),
            )
        }
    }
}

/**
 * The one button. It wears the current mode's colour and shows a swap icon. On watches with
 * one-handed gestures (the Pixel Watch pinch) the gesture triggers it too, while this page shows.
 * While focus or rest is running, a long press pauses instead (even when switching is greyed out).
 */
@Composable
private fun SwitchButton(
    ui: SwitchUi,
    gestureActive: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier,
) {
    val gesture = rememberOneHandedGestureConfiguration(
        action = OneHandedGestureAction.Primary,
        priority = OneHandedGesturePriority.Clickable,
    )
    val indicator = remember { OneHandedGestureClickIndicatorState() }
    val interactionSource = remember { MutableInteractionSource() }
    val scope = rememberCoroutineScope()
    // The gesture becomes available again every time the timer page swipes back into view (the
    // page stays composed), and the pinch hint animates for a couple of seconds. Show it once per
    // visit to the screen, and again whenever switching becomes allowed after being greyed out.
    var hinted by remember(ui.canSwitch) { mutableStateOf(false) }
    val gestureModifier = if (gestureActive) {
        Modifier.oneHandedGesture(
            gestureConfiguration = gesture,
            onGestureLabel = ui.label,
            interactionSource = interactionSource,
            onGestureAvailable = {
                if (!hinted) {
                    hinted = true
                    scope.launch { indicator.showIndicator() }
                }
            },
            onGesture = { onClick() },
        )
    } else {
        Modifier
    }
    val haptics = LocalHapticFeedback.current
    // Remembered, because pointerInput restarts its handler (dropping a press in progress) whenever
    // it gets a new lambda. The handler reads the latest callback through state instead.
    val currentOnLongPress by rememberUpdatedState(onLongPress)
    val longPressModifier = remember(ui.canPause, haptics) {
        if (ui.canPause) {
            Modifier
                .longPress {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    currentOnLongPress()
                }
                .semantics { onLongClick(label = "Pause") { currentOnLongPress(); true } }
        } else {
            Modifier
        }
    }
    val container by animateColorAsState(ui.color, label = "button")
    val content by animateColorAsState(ui.contentColor, label = "buttonContent")
    EdgeButton(
        onClick = onClick,
        modifier = modifier
            .then(gestureModifier)
            .then(longPressModifier)
            .semantics { contentDescription = ui.label },
        buttonSize = EdgeButtonSize.ExtraSmall,
        enabled = ui.canSwitch,
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = content,
            disabledContainerColor = DisabledButton,
            disabledContentColor = DisabledButtonContent,
        ),
        interactionSource = interactionSource,
    ) {
        OneHandedGestureClickIndicator(gestureConfiguration = gesture, state = indicator) {
            Icon(painterResource(ui.icon), contentDescription = null, modifier = Modifier.size(24.dp))
        }
    }
}

/**
 * Calls [onLongPress] when a press is held for the long-press timeout. EdgeButton has no long-click
 * of its own, so this watches the press ahead of the button (the initial pass) and, once it fires,
 * consumes the rest of the press so the button doesn't also count it as a tap. A press that lifts,
 * slides off or turns into a swipe before then is left to the button and the pager.
 */
private fun Modifier.longPress(onLongPress: () -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val endedEarly = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            waitForUpOrCancellation(PointerEventPass.Initial)
            true
        }
        if (endedEarly == null) {
            onLongPress()
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
}

// --- page 2: controls ---

/** The standard Wear scrolling list: block info, then only the actions that apply right now. */
@Composable
private fun ControlsPage(state: AppState, viewModel: TimerViewModel, onOpenSettings: () -> Unit) {
    val session = state.session
    val now = rememberTimelineNow(viewModel::now, anchor = session?.segmentStart ?: 0, ticking = false)
    val snap = session?.let { TimerEngine.snapshot(it, now) }
    val config = session?.config ?: state.settings.config
    var confirmEnd by remember { mutableStateOf(false) }

    val title = snap?.let { "Block ${it.blockNumber} of ${it.totalBlocks}" } ?: "Not running"
    val subtitle = when {
        snap == null -> "${SettingField.BLOCKS.format(config.blocksPerCycle)} per session"
        snap.isLongRest -> "Long rest after this block"
        else -> "Long rest after block ${snap.totalBlocks}"
    }
    val running = snap?.mode == Mode.FOCUS || snap?.mode == Mode.REST
    val paused = snap?.mode == Mode.PAUSED
    val prompting = snap?.mode == Mode.REST_PROMPT
    val inFocus = snap?.mode == Mode.FOCUS || (paused && snap.pausedFrom == Mode.FOCUS)

    Box(Modifier.fillMaxSize()) {
        ListScreen { spec ->
            // The session arc is drawn over the whole page, so its summary is read with the title.
            header(spec, title, session?.let { "$title. ${sessionSummary(TimerEngine.timeline(it, now))}" })
            note(subtitle)
            if (prompting) {
                actionButton(spec, "Start rest", icon = R.drawable.ic_play, onClick = viewModel::toggle)
                if (snap.blockNumber < snap.totalBlocks) {
                    actionButton(spec, "Keep focusing", "Save the rest for later", R.drawable.ic_skip, onClick = viewModel::skip)
                } else {
                    actionButton(spec, "Skip rest", "Finish the session", R.drawable.ic_skip, onClick = viewModel::skip)
                }
            } else if (paused) {
                actionButton(spec, "Resume", icon = R.drawable.ic_play, onClick = viewModel::resume)
            } else if (running) {
                actionButton(spec, "Pause", "Not counted as rest", R.drawable.ic_pause, onClick = viewModel::pause)
            }
            if (running || paused) {
                if (snap.focusLeftMs > 0 && inFocus) {
                    actionButton(spec, "Skip to rest", "End this block's focus", R.drawable.ic_skip, onClick = viewModel::skip)
                } else if (snap.focusLeftMs > 0) {
                    actionButton(spec, "Skip focus", "Finish this block's focus", R.drawable.ic_skip, onClick = viewModel::skip)
                } else {
                    actionButton(spec, "Skip rest", "Go to the next block", R.drawable.ic_skip, onClick = viewModel::skip)
                }
            }
            if (session != null) {
                actionButton(spec, "End session", "Stop the timer", R.drawable.ic_stop, destructive = true) { confirmEnd = true }
            }
            actionButton(spec, "Settings", icon = R.drawable.ic_settings, onClick = onOpenSettings)
        }
        if (session != null) SessionArc(session, viewModel)
    }
    ConfirmDialog(
        visible = confirmEnd,
        title = "End session?",
        text = "The timer stops and the current block is cleared.",
        onConfirm = viewModel::endSession,
        onDismiss = { confirmEnd = false },
    )
}

/**
 * The session so far around the edge: each stretch of focus and rest in its mode's colour, in
 * order, clockwise from the top. The circle is always the time elapsed so far, so every stretch
 * gets shorter as the session goes on. Small breaks separate the blocks, and one at the top marks
 * where the session started.
 */
@Composable
private fun SessionArc(session: Session, viewModel: TimerViewModel) {
    val now = rememberTimelineNow(viewModel::now, anchor = session.segmentStart, ticking = true)
    val timeline = TimerEngine.timeline(session, now)
    val totalMs = timeline.sumOf(Spell::durationMs)
    val focusColor = MaterialTheme.colorScheme.primary
    val restColor = MaterialTheme.colorScheme.secondary
    Canvas(Modifier.fillMaxSize()) {
        val width = RingStroke.toPx()
        val topLeft = Offset(width / 2, width / 2)
        val arcSize = Size(size.width - width, size.height - width)
        if (totalMs == 0L) {
            drawArc(SessionTrack, 0f, 360f, useCenter = false, topLeft = topLeft, size = arcSize, style = Stroke(width))
            return@Canvas
        }
        val radius = arcSize.width / 2
        fun degrees(px: Float) = Math.toDegrees(px / radius.toDouble()).toFloat()
        val breakAngle = degrees(BlockBreak.toPx())
        val capAngle = degrees(width / 2)
        val blocks = timeline.groupBy(Spell::block).values
        val span = 360f - breakAngle * blocks.size
        fun colorOf(spell: Spell) = if (spell.mode == Mode.FOCUS) focusColor else restColor
        fun dot(color: Color, angle: Float) {
            val rad = Math.toRadians(angle.toDouble())
            drawCircle(color, width / 2, center + Offset(radius * cos(rad).toFloat(), radius * sin(rad).toFloat()))
        }
        // Compose measures angles clockwise from 3 o'clock, so the top is -90°.
        var angle = -90f + breakAngle / 2
        for (spells in blocks) {
            // Each block is one continuous arc with rounded ends. A round end reaches half the
            // stroke past where it is drawn, so the block's stretches are trimmed by that much at
            // its two ends and a dot of the end stretch's colour rounds them off.
            val blockSweep = spells.sumOf(Spell::durationMs) * span / totalMs
            val inset = minOf(capAngle, blockSweep / 2)
            val from = angle + inset
            val to = angle + blockSweep - inset
            for (spell in spells) {
                val sweep = span * spell.durationMs / totalMs
                val start = maxOf(angle, from)
                val end = minOf(angle + sweep, to)
                if (end > start) {
                    drawArc(colorOf(spell), start, end - start, useCenter = false, topLeft = topLeft, size = arcSize, style = Stroke(width))
                }
                angle += sweep
            }
            dot(colorOf(spells.first()), from)
            dot(colorOf(spells.last()), to)
            angle += breakAngle
        }
    }
}

private fun sessionSummary(timeline: List<Spell>): String {
    val focusMs = timeline.filter { it.mode == Mode.FOCUS }.sumOf(Spell::durationMs)
    val restMs = timeline.filter { it.mode == Mode.REST }.sumOf(Spell::durationMs)
    return "So far: ${formatDuration(focusMs)} focus, ${formatDuration(restMs)} rest"
}

// --- ambient ---

/** Low-power face: no ring, no filled areas, minute precision (it updates about once a minute). */
@Composable
fun AmbientTimer(session: Session, viewModel: TimerViewModel) {
    val now = rememberTimelineNow(viewModel::now, anchor = session.segmentStart, ticking = false)
    val s = TimerEngine.snapshot(session, now)
    val footer = when {
        s.mode == Mode.REST_PROMPT -> if (s.blockNumber < s.totalBlocks) "Next block soon" else "Session ends soon"
        s.endsAt != null -> "until ${viewModel.timeOfDay(s.endsAt)}"
        else -> null
    }
    val (label, big) = when (s.mode) {
        Mode.FOCUS -> "Focus" to formatMinutesCeil(s.focusLeftMs)
        Mode.REST -> if (s.restLeftMs >= 0) {
            "Rest" to formatMinutesCeil(s.restLeftMs)
        } else {
            "Rest · over" to "${-s.restLeftMs / 60_000} min over"
        }
        Mode.PAUSED -> "Paused" to formatMinutesCeil(s.focusLeftMs)
        Mode.REST_PROMPT -> "Focus done" to "Start rest?"
        else -> "Ready" to "Block ${s.blockNumber}/${s.totalBlocks}"
    }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = Color(0xFFBDBDBD))
            Text(big, style = MaterialTheme.typography.titleLarge, color = Color.White)
            if (footer != null) {
                Text(footer, style = MaterialTheme.typography.bodySmall, color = Color(0xFFBDBDBD))
            }
        }
    }
}
