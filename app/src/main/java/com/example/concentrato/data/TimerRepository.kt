package com.example.concentrato.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.concentrato.timer.Mode
import com.example.concentrato.timer.Session
import com.example.concentrato.timer.TimerConfig
import com.example.concentrato.timer.TimerEngine
import com.example.concentrato.timer.TimerEvent
import com.example.concentrato.timer.Transition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "concentrato")

data class AppSettings(
    val config: TimerConfig = TimerConfig.Classic,
    /** Vibrate and sound for phase-end alerts; when off they are posted silently. */
    val alertVibrate: Boolean = true,
)

data class AppState(
    val loaded: Boolean = false,
    val settings: AppSettings = AppSettings(),
    /** The running session, if any. Finished or ended sessions are not kept. */
    val session: Session? = null,
)

/** Platform side effects of a state change: alarms, notifications, tile refresh. */
interface SessionEffects {
    /**
     * @param alertEvents boundaries reached on their own (not by a user action) that should alert.
     */
    fun onStateChanged(state: AppState, alertEvents: List<TimerEvent>, now: Long)
}

/**
 * Single source of truth for timer state. All mutations are serialized, persisted to DataStore
 * before side effects run, and expressed as [TimerEngine] transitions.
 */
class TimerRepository(context: Context) {

    private val appContext = context.applicationContext
    private val store = appContext.dataStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    val clock = SessionClock(appContext)

    private val _state = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = _state.asStateFlow()

    @Volatile
    var effects: SessionEffects? = null

    private val loading = scope.async { load() }

    suspend fun awaitLoaded() = loading.await()

    fun now(): Long = clock.now()

    // --- session actions ---

    suspend fun startSession() = mutate { state, now ->
        val current = state.session
        if (current != null) return@mutate Transition(current)
        Transition(TimerEngine.start(state.settings.config, now))
    }

    /** The main button: focus ⇄ rest, start the next block, or resume. Starts a session if idle. */
    suspend fun toggle() = mutate { state, now ->
        state.session?.let { TimerEngine.toggle(it, now) } ?: Transition(TimerEngine.start(state.settings.config, now))
    }

    suspend fun pause() = mutateSession(TimerEngine::pause)
    suspend fun resume() = mutateSession(TimerEngine::resume)
    suspend fun skip() = mutateSession(TimerEngine::skip)

    /** Sets the time left on the shown clock (FOCUS or REST); see [TimerEngine.setTimeLeft]. */
    suspend fun setTimeLeft(clock: Mode, leftMs: Long) =
        mutateSession { session, now -> TimerEngine.setTimeLeft(session, now, clock, leftMs) }

    /**
     * Resolves boundaries that have passed. Called by alarms, at boot, and when the UI hits 0.
     * With [reapplyEffects], alarms and notifications are re-posted even if nothing changed.
     */
    suspend fun refresh(reapplyEffects: Boolean = false) =
        mutate(reapplyEffects) { state, _ -> state.session?.let(::Transition) }

    /** Stops the session. Nothing about it is kept. */
    suspend fun endSession() = mutate { _, _ -> null }

    // --- settings ---

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        awaitLoaded()
        mutex.withLock {
            val updated = transform(_state.value.settings)
            store.edit { writeSettings(it, updated) }
            _state.update { it.copy(settings = updated) }
            // The tile shows the configured durations when idle, so it needs a refresh too.
            effects?.onStateChanged(_state.value, emptyList(), clock.now())
        }
    }

    // --- internals ---

    private suspend fun mutateSession(op: (Session, Long) -> Transition) = mutate { state, now ->
        state.session?.let { op(it, now) }
    }

    /**
     * Applies [op] to the current session. A null transition clears the session, and so does
     * reaching [Mode.COMPLETE]. Boundaries that passed before the action are resolved first, and
     * those are the only events that alert.
     */
    private suspend fun mutate(reapplyEffects: Boolean = false, op: (AppState, Long) -> Transition?) {
        awaitLoaded()
        mutex.withLock {
            val now = clock.now()
            val before = _state.value
            val advanced = before.session?.let { TimerEngine.advance(it, now) }
            val base = before.copy(session = advanced?.session)
            val result = op(base, now)
            val session = result?.session?.takeIf { it.mode != Mode.COMPLETE }
            val after = before.copy(session = session)
            if (after == before) {
                if (reapplyEffects) effects?.onStateChanged(after, emptyList(), now)
                return
            }

            store.edit { prefs ->
                if (session != null) prefs[KEY_SESSION] = SessionCodec.encode(session) else prefs.remove(KEY_SESSION)
            }
            _state.value = after
            effects?.onStateChanged(after, advanced?.events.orEmpty(), now)
        }
    }

    private suspend fun load() {
        val prefs = store.data.first()
        val session = prefs[KEY_SESSION]?.let(SessionCodec::decode)?.takeIf { it.mode != Mode.COMPLETE }
        // Earlier versions kept a session history; delete it from the watch.
        if (prefs.contains(KEY_LEGACY_HISTORY)) store.edit { it.remove(KEY_LEGACY_HISTORY) }
        val savedAnchor = prefs[KEY_ANCHOR_BOOT]?.let { boot ->
            SessionClock.Anchor(boot, prefs[KEY_ANCHOR_ELAPSED] ?: 0, prefs[KEY_ANCHOR_TIMELINE] ?: 0)
        }
        val lastKnown = session?.segmentStart ?: 0
        val anchor = clock.restore(savedAnchor, lastKnown)
        if (anchor != savedAnchor) {
            store.edit {
                it[KEY_ANCHOR_BOOT] = anchor.bootCount
                it[KEY_ANCHOR_ELAPSED] = anchor.elapsedAtAnchor
                it[KEY_ANCHOR_TIMELINE] = anchor.timelineAtAnchor
            }
        }
        _state.value = AppState(loaded = true, settings = readSettings(prefs), session = session)
    }

    private fun readSettings(p: Preferences): AppSettings {
        val d = TimerConfig.Classic
        return AppSettings(
            config = TimerConfig(
                focusMs = p[KEY_FOCUS] ?: d.focusMs,
                shortRestMs = p[KEY_SHORT_REST] ?: d.shortRestMs,
                longRestMs = p[KEY_LONG_REST] ?: d.longRestMs,
                blocksPerCycle = p[KEY_BLOCKS] ?: d.blocksPerCycle,
                restPromptMs = p[KEY_REST_PROMPT] ?: d.restPromptMs,
                restOverReminderMs = p[KEY_REST_OVER_REMINDER] ?: d.restOverReminderMs,
            ),
            alertVibrate = p[KEY_VIBRATE] ?: true,
        )
    }

    private fun writeSettings(p: androidx.datastore.preferences.core.MutablePreferences, s: AppSettings) {
        p[KEY_FOCUS] = s.config.focusMs
        p[KEY_SHORT_REST] = s.config.shortRestMs
        p[KEY_LONG_REST] = s.config.longRestMs
        p[KEY_BLOCKS] = s.config.blocksPerCycle
        p[KEY_REST_PROMPT] = s.config.restPromptMs
        p[KEY_REST_OVER_REMINDER] = s.config.restOverReminderMs
        p[KEY_VIBRATE] = s.alertVibrate
    }

    private companion object {
        val KEY_SESSION = stringPreferencesKey("session")
        val KEY_LEGACY_HISTORY = stringPreferencesKey("history")
        val KEY_ANCHOR_BOOT = intPreferencesKey("clock_boot")
        val KEY_ANCHOR_ELAPSED = longPreferencesKey("clock_elapsed")
        val KEY_ANCHOR_TIMELINE = longPreferencesKey("clock_timeline")
        val KEY_FOCUS = longPreferencesKey("focus_ms")
        val KEY_SHORT_REST = longPreferencesKey("short_rest_ms")
        val KEY_LONG_REST = longPreferencesKey("long_rest_ms")
        val KEY_BLOCKS = intPreferencesKey("blocks_per_cycle")
        val KEY_REST_PROMPT = longPreferencesKey("rest_prompt_ms")
        val KEY_REST_OVER_REMINDER = longPreferencesKey("rest_over_reminder_ms")
        val KEY_VIBRATE = booleanPreferencesKey("alert_vibrate")
    }
}
