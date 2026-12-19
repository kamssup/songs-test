package com.abinaavk.songs.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.random.Random

/** Pure helpers for device sync, kept in step with frontend/src/player/sync-math.js and queue.js. */
object SyncMath {
    /** server_ts may be seconds or milliseconds; returns milliseconds. */
    fun tsToMs(ts: Double): Long = if (ts < 1e11) (ts * 1000).roundToLong() else ts.roundToLong()

    /** Server-authoritative live position. skewMs = serverNow - clientNow (estimated). */
    fun livePosition(s: PlayerState?, nowMs: Long, skewMs: Long = 0): Long {
        val t = s?.track ?: return 0
        val base = s.position_ms
        val dur = if (t.duration_ms > 0) t.duration_ms else Long.MAX_VALUE
        if (!s.is_playing) return min(base, if (t.duration_ms > 0) t.duration_ms else base)
        val serverNow = nowMs + skewMs
        val ts = if (s.server_ts > 0) tsToMs(s.server_ts) else serverNow
        val elapsed = max(0, serverNow - ts)
        return min(base + elapsed, dur)
    }

    fun backoffMs(attempt: Int, base: Long = 500, maxMs: Long = 30000, rnd: Random = Random.Default): Long {
        val raw = min(maxMs.toDouble(), base * Math.pow(2.0, attempt.coerceAtMost(20).toDouble()))
        return (raw * (0.75 + rnd.nextDouble() * 0.5)).roundToLong()
    }

    /** Next index in play order (shuffle reorders the queue itself, so no shuffle bag is needed here). */
    fun peekNextIndex(length: Int, index: Int, repeat: String): Int? {
        if (length <= 0) return null
        if (repeat == "one") return index
        val n = index + 1
        if (n < length) return n
        return if (repeat == "all") 0 else null
    }

    /** True when a play is long enough to count in history (web: 30 s or half the song, or it finished). */
    fun countsAsPlay(track: Track, ms: Long, completed: Boolean): Boolean {
        val dur = if (track.duration_ms > 0) track.duration_ms else Long.MAX_VALUE / 4
        return completed || ms >= 30_000 || ms >= dur / 2
    }
}

/** Sleep timer: after N minutes, or at the end of the current song. */
sealed class SleepTimer {
    data class At(val atMs: Long, val minutes: Int) : SleepTimer()
    data object EndOfTrack : SleepTimer()
}
