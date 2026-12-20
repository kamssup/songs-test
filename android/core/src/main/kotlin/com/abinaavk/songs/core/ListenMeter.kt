package com.abinaavk.songs.core

/** One play of a song: which song, how long it was really heard and which play it was. */
data class Listen(val trackId: Long, val ms: Long, val occ: Long)

/**
 * Time actually listened to each play of a song (same as the website's player/listen.js). It counts only while the
 * audio is heard, so seeking ahead, buffering and pauses add nothing, and each play gets its own number, so playing a
 * short song twice counts twice.
 */
class ListenMeter(private val clock: () -> Long) {
    private var trackId: Long? = null
    private var ms = 0L
    private var since: Long? = null
    private var occ = 0L
    private var seq = 0L

    val currentTrackId: Long? get() = trackId

    /** A new play starts (or none). Returns what the play that ended was worth. */
    fun begin(id: Long?): Listen? {
        val ended = current()
        trackId = id; ms = 0; since = null
        if (id != null) occ = ++seq
        return ended
    }

    fun run() { if (trackId != null && since == null) since = clock() }

    fun stop() { since?.let { ms += clock() - it }; since = null }

    fun current(): Listen? {
        val id = trackId ?: return null
        return Listen(id, ms + (since?.let { clock() - it } ?: 0), occ)
    }
}
