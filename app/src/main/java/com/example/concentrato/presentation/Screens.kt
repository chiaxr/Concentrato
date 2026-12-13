package com.example.concentrato.presentation

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.AlertDialogDefaults
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Picker
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.material3.timeTextCurvedText
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import androidx.wear.compose.material3.rememberPickerState
import com.example.concentrato.R
import com.example.concentrato.data.AppSettings
import com.example.concentrato.data.AppState
import com.example.concentrato.timer.MINUTE_MS
import com.example.concentrato.timer.Mode
import com.example.concentrato.timer.Session
import com.example.concentrato.timer.TimerConfig
import com.example.concentrato.timer.TimerEngine
import com.example.concentrato.timer.formatClock
import com.example.concentrato.timer.formatDuration

// --- shared list scaffolding ---

@Composable
internal fun ListScreen(
    edgeButton: (@Composable BoxScope.() -> Unit)? = null,
    content: TransformingLazyColumnScope.(TransformationSpec) -> Unit,
) {
    val listState = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    if (edgeButton != null) {
        ScreenScaffold(scrollState = listState, edgeButton = edgeButton) { padding ->
            TransformingLazyColumn(state = listState, contentPadding = padding) { content(spec) }
        }
    } else {
        ScreenScaffold(scrollState = listState) { padding ->
            TransformingLazyColumn(state = listState, contentPadding = padding) { content(spec) }
        }
    }
}

private fun TransformingLazyColumnItemScope.itemModifier(spec: TransformationSpec) =
    Modifier.fillMaxWidth().transformedHeight(this, spec)

internal fun TransformingLazyColumnScope.header(spec: TransformationSpec, text: String, description: String? = null) = item {
    ListHeader(modifier = itemModifier(spec), transformation = SurfaceTransformation(spec)) {
        Text(
            text,
            textAlign = TextAlign.Center,
            modifier = if (description != null) Modifier.semantics { contentDescription = description } else Modifier,
        )
    }
}

internal fun TransformingLazyColumnScope.note(text: String) = item {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

internal fun TransformingLazyColumnScope.actionButton(
    spec: TransformationSpec,
    label: String,
    secondary: String? = null,
    @DrawableRes icon: Int? = null,
    destructive: Boolean = false,
    onClick: () -> Unit,
) = item {
    Button(
        onClick = onClick,
        modifier = itemModifier(spec),
        transformation = SurfaceTransformation(spec),
        colors = if (destructive) {
            ButtonDefaults.filledTonalButtonColors(contentColor = MaterialTheme.colorScheme.error)
        } else {
            ButtonDefaults.filledTonalButtonColors()
        },
        icon = icon?.let { res -> { Icon(painterResource(res), contentDescription = null) } },
        secondaryLabel = secondary?.let { { Text(it) } },
        label = { Text(label) },
    )
}

@Composable
internal fun ConfirmDialog(visible: Boolean, title: String, text: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    // On small screens with large text the body pushes the buttons off screen; the title is enough there.
    val roomy = LocalConfiguration.current.screenHeightDp / LocalDensity.current.fontScale >= 160f
    AlertDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        confirmButton = { AlertDialogDefaults.ConfirmButton(onClick = { onDismiss(); onConfirm() }) },
        title = { Text(title) },
        text = if (roomy) { { Text(text, textAlign = TextAlign.Center) } } else null,
    )
}

// --- settings ---

enum class SettingField(val title: String, val unit: String, val values: List<Int>) {
    FOCUS("Focus", "min", (5..90).toList()),
    SHORT_REST("Short rest", "min", (1..30).toList()),
    LONG_REST("Long rest", "min", (1..60).toList()),
    BLOCKS("Blocks per session", "blocks", (1..8).toList()),

    /** Seconds to answer "start rest?" when focus ends; 0 starts rest on its own. */
    REST_PROMPT("Rest prompt", "s", listOf(0, 5, 10, 15, 20, 30, 45, 60, 90, 120)),

    /** Minutes between reminders once a mid-block rest is over budget; 0 alerts only once. */
    OVER_REMINDER("Overtime reminder", "min", listOf(0, 1, 2, 3, 5, 10, 15));

    /** "25 min", "4 blocks", "1 block", "30 s, then next block", "Every 1 min", "Off: …". */
    fun format(v: Int): String = when {
        this == REST_PROMPT -> if (v == 0) "Off: rest starts by itself" else "$v s, then next block"
        this == OVER_REMINDER -> if (v == 0) "Off: alert once" else "Every $v min"
        v == 1 && unit == "blocks" -> "1 block"
        else -> "$v $unit"
    }

    /** Fields where 0 turns the behaviour off; the picker shows "Off" for it. */
    private val hasOff get() = values.first() == 0

    /** The number in the picker, and the unit beside it (none for "Off"). */
    fun pickerText(v: Int): String = if (hasOff && v == 0) "Off" else v.toString()
    fun pickerUnit(v: Int): String = if (hasOff && v == 0) "" else unit

    fun read(c: TimerConfig): Int = when (this) {
        FOCUS -> (c.focusMs / MINUTE_MS).toInt()
        SHORT_REST -> (c.shortRestMs / MINUTE_MS).toInt()
        LONG_REST -> (c.longRestMs / MINUTE_MS).toInt()
        BLOCKS -> c.blocksPerCycle
        REST_PROMPT -> (c.restPromptMs / 1000).toInt()
        OVER_REMINDER -> (c.restOverReminderMs / MINUTE_MS).toInt()
    }

    fun write(c: TimerConfig, v: Int): TimerConfig = when (this) {
        FOCUS -> c.copy(focusMs = v * MINUTE_MS)
        SHORT_REST -> c.copy(shortRestMs = v * MINUTE_MS)
        LONG_REST -> c.copy(longRestMs = v * MINUTE_MS)
        BLOCKS -> c.copy(blocksPerCycle = v)
        REST_PROMPT -> c.copy(restPromptMs = v * 1000L)
        OVER_REMINDER -> c.copy(restOverReminderMs = v * MINUTE_MS)
    }
}

@Composable
fun SettingsScreen(state: AppState, viewModel: TimerViewModel, onEdit: (SettingField) -> Unit) {
    val settings = state.settings
    val c = settings.config
    ListScreen { spec ->
        header(spec, "Settings")
        if (state.session != null) {
            note("Changes apply to your next session")
        }
        SettingField.entries.forEach { field ->
            actionButton(spec, field.title, field.format(field.read(c))) { onEdit(field) }
        }
        item {
            SwitchButton(
                checked = settings.alertVibrate,
                onCheckedChange = { on -> viewModel.updateSettings { it.copy(alertVibrate = on) } },
                modifier = itemModifier(spec),
                transformation = SurfaceTransformation(spec),
                secondaryLabel = { Text("When focus or rest ends") },
                label = { Text("Vibrate") },
            )
        }
        actionButton(spec, "Classic Pomodoro", "25 / 5 / 15 min × 4") {
            // Only the durations: the rest prompt and overtime reminders are preferences, not timings.
            viewModel.updateSettings {
                val classic = TimerConfig.Classic.copy(
                    restPromptMs = it.config.restPromptMs,
                    restOverReminderMs = it.config.restOverReminderMs,
                )
                AppSettings(classic, it.alertVibrate)
            }
        }
        note("Rest you take mid-block comes out of that block's rest. Nothing is recorded once a session ends.")
    }
}

@Composable
fun SettingPickerScreen(state: AppState, viewModel: TimerViewModel, field: SettingField, onDone: () -> Unit) {
    val values = field.values
    val current = field.read(state.settings.config)
    val pickerState = rememberPickerState(
        initialNumberOfOptions = values.size,
        initiallySelectedIndex = values.indexOf(current).coerceAtLeast(0),
        shouldRepeatOptions = false,
    )
    // The title takes the curved slot at the top so the picker gets the full height on small
    // screens and large fonts; the unit sits beside the number.
    val title: @Composable () -> Unit = { TimeText { timeTextCurvedText(field.title) } }
    ScreenScaffold(timeText = title) { _ ->
        Box(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxSize().padding(top = 30.dp, bottom = 60.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Picker(
                    state = pickerState,
                    contentDescription = { field.format(values[pickerState.selectedOptionIndex]) },
                    // Three characters ("120", "Off") need a little more room than two.
                    modifier = Modifier.width(if (values.any { field.pickerText(it).length > 2 }) 96.dp else 72.dp).fillMaxHeight(),
                ) { index ->
                    Text(field.pickerText(values[index]), style = MaterialTheme.typography.numeralMedium)
                }
                Text(
                    field.pickerUnit(values[pickerState.selectedOptionIndex]),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
            EdgeButton(
                onClick = {
                    val value = values[pickerState.selectedOptionIndex]
                    viewModel.updateSettings { it.copy(config = field.write(it.config, value)) }
                    onDone()
                },
                modifier = Modifier.align(Alignment.BottomCenter),
                buttonSize = EdgeButtonSize.Small,
            ) {
                Icon(painterResource(R.drawable.ic_check), contentDescription = "Save")
            }
        }
    }
}

// --- editing the time left ---

/** Whole minutes the time-left picker offers. */
private val TimeLeftMinutes = (1..180).toList()

/**
 * Sets the time left on [clock] (FOCUS or REST) in whole minutes. The picker starts on the time
 * shown, rounded up; saving it unchanged leaves the seconds as they were. The clock keeps running
 * meanwhile, and the screen closes by itself if the clock stops being editable (focus runs out, the
 * rest prompt times out, the session ends).
 */
@Composable
fun TimeLeftPickerScreen(state: AppState, viewModel: TimerViewModel, clock: Mode, onDone: () -> Unit) {
    val session = state.session
    val editable = session != null && TimerEngine.editableClock(session, viewModel.now()) == clock
    LaunchedEffect(editable) { if (!editable) onDone() }
    if (session == null) return

    // The picker's starting minute, and whether it is the time shown (not clamped into range, as
    // for rest in overtime): only then does saving it unchanged leave the clock alone.
    val (initialIndex, initialIsShown) = remember {
        val snap = TimerEngine.snapshot(session, viewModel.now())
        val leftMs = if (clock == Mode.FOCUS) snap.focusLeftMs else snap.restLeftMs
        val minutes = ((leftMs.coerceAtLeast(0) + MINUTE_MS - 1) / MINUTE_MS).toInt()
        val clamped = minutes.coerceIn(TimeLeftMinutes.first(), TimeLeftMinutes.last())
        TimeLeftMinutes.indexOf(clamped) to (clamped == minutes)
    }
    val pickerState = rememberPickerState(
        initialNumberOfOptions = TimeLeftMinutes.size,
        initiallySelectedIndex = initialIndex,
        shouldRepeatOptions = false,
    )
    val name = if (clock == Mode.FOCUS) "Focus" else "Rest"
    val title: @Composable () -> Unit = { TimeText { timeTextCurvedText("$name left") } }
    ScreenScaffold(timeText = title) { _ ->
        Box(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxSize().padding(top = 30.dp, bottom = 60.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Picker(
                    state = pickerState,
                    contentDescription = { "$name left: ${TimeLeftMinutes[pickerState.selectedOptionIndex]} min" },
                    modifier = Modifier.width(96.dp).fillMaxHeight(),
                ) { index ->
                    Text(TimeLeftMinutes[index].toString(), style = MaterialTheme.typography.numeralMedium)
                }
                Text(
                    "min",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
            EdgeButton(
                onClick = {
                    val index = pickerState.selectedOptionIndex
                    if (index != initialIndex || !initialIsShown) viewModel.setTimeLeft(clock, TimeLeftMinutes[index] * MINUTE_MS)
                    onDone()
                },
                modifier = Modifier.align(Alignment.BottomCenter),
                buttonSize = EdgeButtonSize.Small,
            ) {
                Icon(painterResource(R.drawable.ic_check), contentDescription = "Save")
            }
        }
    }
}
