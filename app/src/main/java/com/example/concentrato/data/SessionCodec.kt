package com.example.concentrato.data

import com.example.concentrato.timer.Mode
import com.example.concentrato.timer.Session
import com.example.concentrato.timer.Spell
import com.example.concentrato.timer.TimerConfig
import org.json.JSONArray
import org.json.JSONObject

/** JSON encoding for the running session, so it survives process death and reboots. */
object SessionCodec {
    private const val VERSION = 2

    fun encode(s: Session): String = JSONObject().apply {
        put("v", VERSION)
        put("id", s.id)
        put("config", JSONObject().apply {
            put("focus", s.config.focusMs)
            put("shortRest", s.config.shortRestMs)
            put("longRest", s.config.longRestMs)
            put("blocks", s.config.blocksPerCycle)
            put("restPrompt", s.config.restPromptMs)
            put("restOverReminder", s.config.restOverReminderMs)
        })
        put("mode", s.mode.name)
        put("block", s.block)
        put("focusDone", s.focusDoneMs)
        put("restUsed", s.restUsedMs)
        put("restCarry", s.restCarryMs)
        put("focusExtra", s.focusExtraMs)
        put("restExtra", s.restExtraMs)
        put("segmentStart", s.segmentStart)
        s.previousMode?.let { put("previous", it.name) }
        s.pausedFrom?.let { put("pausedFrom", it.name) }
        put("restOverAlerts", s.restOverAlerts)
        // Compact: [block, duration] per spell, with the duration negative for rest.
        put("timeline", JSONArray(s.timeline.map {
            JSONArray(listOf(it.block, if (it.mode == Mode.REST) -it.durationMs else it.durationMs))
        }))
    }.toString()

    /** Null for unreadable data, including sessions saved by the earlier one-clock version. */
    fun decode(json: String): Session? = runCatching {
        val o = JSONObject(json)
        if (o.optInt("v") != VERSION) return null
        val c = o.getJSONObject("config")
        Session(
            id = o.getLong("id"),
            config = TimerConfig(
                focusMs = c.getLong("focus"),
                shortRestMs = c.getLong("shortRest"),
                longRestMs = c.getLong("longRest"),
                blocksPerCycle = c.getInt("blocks"),
                restPromptMs = c.optLong("restPrompt", TimerConfig.Classic.restPromptMs),
                restOverReminderMs = c.optLong("restOverReminder", TimerConfig.Classic.restOverReminderMs),
            ),
            mode = Mode.valueOf(o.getString("mode")),
            block = o.getInt("block"),
            focusDoneMs = o.getLong("focusDone"),
            restUsedMs = o.getLong("restUsed"),
            restCarryMs = o.optLong("restCarry"),
            focusExtraMs = o.optLong("focusExtra"),
            restExtraMs = o.optLong("restExtra"),
            segmentStart = o.getLong("segmentStart"),
            previousMode = if (o.has("previous")) Mode.valueOf(o.getString("previous")) else null,
            pausedFrom = if (o.has("pausedFrom")) Mode.valueOf(o.getString("pausedFrom")) else null,
            // Earlier versions kept only whether the one "rest used up" alert had fired.
            restOverAlerts = if (o.has("restOverAlerts")) o.getInt("restOverAlerts") else if (o.optBoolean("restOverAlerted")) 1 else 0,
            timeline = o.optJSONArray("timeline")?.let { a ->
                List(a.length()) { i ->
                    val spell = a.getJSONArray(i)
                    val block = spell.getInt(0)
                    val ms = spell.getLong(1)
                    if (ms < 0) Spell(Mode.REST, -ms, block) else Spell(Mode.FOCUS, ms, block)
                }
            }.orEmpty(),
        )
    }.getOrNull()
}
