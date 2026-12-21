package com.abinaavk.songs.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.random.Random

/** Pure helpers for device sync, kept in step with frontend/src/player/sync-math.js and queue.js. */
object SyncMath {
    /**
     * Whether the playing device should jump to the server's position. Only for a real seek (the server raises
     * seek_id when someone moves the position on purpose), never because this device is a little behind the server's
     * estimate: while a song loads on a slow connection the estimate runs ahead, and jumping to it threw the loaded
     * audio away and started loading again, so the song stalled over and over. Servers without seek_id get the old
     * rule, but not while loading and only for a bigger gap.
     */
    fun shouldSeek(old: PlayerState?, s: PlayerState, local: Long, want: Long, buffering: Boolean): Boolean {
        val gap = kotlin.math.abs(local - want)
        val sid = s.seek_id
        if (sid != null && old?.seek_id != null) return sid != old.seek_id && gap > 1500
        if (sid != null && old == null) return false
        if (buffering) return false
        if (old != null && old.version == s.version) return false
        return gap > (if (s.is_playing) 4000 else 400)
    }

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

    /**
     * Which part of a long list goes to the queue (it holds [size]): up to [before] songs before the picked one, and the
     * window filled from the rest, so a list of 500 played from its first song sends all 500. Same rule as the website.
     * Returns [lo, hi) into the list.
     */
    fun playWindow(length: Int, index: Int, size: Int = 500, before: Int = 50): Pair<Int, Int> {
        var lo = maxOf(0, index - before)
        val hi = minOf(length, lo + size)
        lo = maxOf(0, minOf(lo, hi - size))
        return lo to hi
    }

    /** After a song-ended report: whether the server stayed elsewhere instead of moving to the entry [movedTo]. */
    fun advanceRefused(s: PlayerState, movedTo: String): Boolean {
        val cur = s.queue.getOrNull(s.queue_index) ?: return false
        return cur.qid != movedTo
    }

    /** Next index in play order (shuffle reorders the queue itself, so no shuffle bag is needed here). */
    fun peekNextIndex(length: Int, index: Int, repeat: String): Int? {
        if (length <= 0) return null
        if (repeat == "one") return index
        val n = index + 1
        if (n < length) return n
        return if (repeat == "all") 0 else null
    }

    /** True when a play was heard long enough to count in history (same as the website: 30 s or half the song). */
    fun countsAsPlay(track: Track, msHeard: Long): Boolean {
        val dur = if (track.duration_ms > 0) track.duration_ms else Long.MAX_VALUE / 4
        return msHeard >= 30_000 || msHeard >= dur / 2
    }
}

/** Sleep timer: after N minutes, or at the end of the current song. */
sealed class SleepTimer {
    data class At(val atMs: Long, val minutes: Int) : SleepTimer()
    data object EndOfTrack : SleepTimer()
}
