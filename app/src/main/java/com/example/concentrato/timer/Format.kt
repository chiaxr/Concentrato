package com.example.concentrato.timer

/** "4:05", "25:00" or "1:02:03". Countdowns round up so a fresh 25-minute timer reads 25:00. */
fun formatClock(ms: Long, roundUp: Boolean = false): String {
    val totalSeconds = if (roundUp) (ms.coerceAtLeast(0) + 999) / 1000 else ms.coerceAtLeast(0) / 1000
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** "45 s", "5 min", "1 h 05 min" — for summaries and settings. */
fun formatDuration(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0) / 1000
    if (totalSeconds < 60) return "$totalSeconds s"
    val totalMinutes = (totalSeconds + 30) / 60
    val h = totalMinutes / 60
    val m = totalMinutes % 60
    return if (h > 0) "%d h %02d min".format(h, m) else "$m min"
}

/** Whole minutes, rounded up, for low-power ambient display: "12 min". */
fun formatMinutesCeil(ms: Long): String = "${(ms.coerceAtLeast(0) + MINUTE_MS - 1) / MINUTE_MS} min"
