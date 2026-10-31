package com.example.concentrato.data

import com.example.concentrato.timer.Mode
import com.example.concentrato.timer.Session
import com.example.concentrato.timer.TimerConfig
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
        })
        put("mode", s.mode.name)
        put("block", s.block)
        put("focusDone", s.focusDoneMs)
        put("restUsed", s.restUsedMs)
        put("segmentStart", s.segmentStart)
        s.previousMode?.let { put("previous", it.name) }
        s.pausedFrom?.let { put("pausedFrom", it.name) }
        put("restOverAlerted", s.restOverAlerted)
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
            ),
            mode = Mode.valueOf(o.getString("mode")),
            block = o.getInt("block"),
            focusDoneMs = o.getLong("focusDone"),
            restUsedMs = o.getLong("restUsed"),
            segmentStart = o.getLong("segmentStart"),
            previousMode = if (o.has("previous")) Mode.valueOf(o.getString("previous")) else null,
            pausedFrom = if (o.has("pausedFrom")) Mode.valueOf(o.getString("pausedFrom")) else null,
            restOverAlerted = o.optBoolean("restOverAlerted"),
        )
    }.getOrNull()
}
