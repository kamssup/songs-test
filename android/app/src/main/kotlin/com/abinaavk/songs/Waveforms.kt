package com.abinaavk.songs

import com.abinaavk.songs.core.ApiException
import com.abinaavk.songs.core.SongsApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The waveform seek bar's bars (80 numbers from 0 to 100) for each song: kept in memory, and in a small file cache
 * so the bars also show for downloaded songs without a connection. A server without ffmpeg has none (404), and
 * the player shows its plain seek bar instead.
 */
class Waveforms(private val dir: File, private val api: () -> SongsApi) {
    private val mem = object : LinkedHashMap<String, List<Int>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Int>>?) = size > 120
    }
    /** Songs the server has no bars for, asked once per app run. */
    private val missing = HashSet<String>()

    private fun key(trackId: Long) = "${api().base.host}-$trackId"

    /** The bars if they are already in memory (for drawing them at once). */
    @Synchronized fun cached(trackId: Long): List<Int>? = mem[key(trackId)]

    suspend fun get(trackId: Long): List<Int>? {
        val k = key(trackId)
        synchronized(this) {
            mem[k]?.let { return it }
            if (k in missing) return null
        }
        val file = File(dir, "$k.txt")
        val saved = withContext(Dispatchers.IO) {
            runCatching { file.readText().split(',').map { it.trim().toInt() } }.getOrNull()?.takeIf { it.isNotEmpty() }
        }
        if (saved != null) {
            synchronized(this) { mem[k] = saved }
            return saved
        }
        val bars = try { api().waveform(trackId) } catch (e: ApiException) { return null }
        if (bars == null) {
            synchronized(this) { missing += k }
            return null
        }
        val clean = bars.map { it.coerceIn(0, 100) }
        synchronized(this) { mem[k] = clean }
        withContext(Dispatchers.IO) {
            runCatching {
                dir.mkdirs()
                file.writeText(clean.joinToString(","))
                // Each file is a few hundred bytes; keep the newest 500.
                val all = dir.listFiles().orEmpty()
                if (all.size > 500) all.sortedBy { it.lastModified() }.take(all.size - 500).forEach { it.delete() }
            }
        }
        return clean
    }
}
