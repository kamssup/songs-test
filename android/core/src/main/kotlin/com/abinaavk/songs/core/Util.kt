package com.abinaavk.songs.core

import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import java.io.InputStream
import kotlin.math.min

/** One line of synced lyrics. */
data class LyricLine(val timeMs: Long, val text: String)

object Lrc {
    private val tag = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")

    /** Parses LRC text ("[01:02.50] words"). Lines with several time tags appear once per tag. Sorted by time. */
    fun parse(lrc: String?): List<LyricLine> {
        if (lrc.isNullOrBlank()) return emptyList()
        val out = ArrayList<LyricLine>()
        for (raw in lrc.lines()) {
            val matches = tag.findAll(raw).toList()
            if (matches.isEmpty()) continue
            val text = raw.substring(matches.last().range.last + 1).trim()
            for (m in matches) {
                val min = m.groupValues[1].toLongOrNull() ?: continue
                val sec = m.groupValues[2].toLongOrNull() ?: continue
                val frac = m.groupValues[3]
                val ms = when (frac.length) { 0 -> 0L; 1 -> frac.toLong() * 100; 2 -> frac.toLong() * 10; else -> frac.take(3).toLong() }
                out.add(LyricLine(min * 60_000 + sec * 1000 + ms, text))
            }
        }
        return out.sortedBy { it.timeMs }
    }

    /** Index of the line being sung at [positionMs], or -1 before the first line. */
    fun activeIndex(lines: List<LyricLine>, positionMs: Long): Int {
        var lo = 0
        var hi = lines.size - 1
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= positionMs) { ans = mid; lo = mid + 1 } else hi = mid - 1
        }
        return ans
    }
}

object Fmt {
    /** 0:40, 3:05, 1:02:03 */
    fun duration(ms: Long): String {
        val total = (ms.coerceAtLeast(0) + 500) / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    /** "3 hr 20 min", "12 min", "40 sec" for totals. */
    fun longDuration(ms: Long): String {
        val mins = ms / 60_000
        return when {
            mins >= 60 -> "${mins / 60} hr ${mins % 60} min"
            mins >= 1 -> "$mins min"
            else -> "${ms / 1000} sec"
        }
    }

    fun count(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"

    fun bytes(b: Long): String = when {
        b >= 1L shl 30 -> "%.1f GB".format(b / (1L shl 30).toDouble())
        b >= 1L shl 20 -> "%.1f MB".format(b / (1L shl 20).toDouble())
        b >= 1L shl 10 -> "%d KB".format(b / (1L shl 10))
        else -> "$b B"
    }
}

/**
 * Version rules between this app and the server (see android/README.md, "Staying in step").
 *  - The server says which API version it speaks ([AuthConfig.api_version]).
 *  - The app needs at least [MIN_SERVER_API]; an older server still plays music, but app updates and
 *    Google sign-in need the newer server.
 *  - The server can say the oldest app it still supports ([AndroidRelease.min_version_code]).
 */
object Compat {
    /** The API version this app was written against. Bump together with routes/app_android.py API_VERSION. */
    const val MIN_SERVER_API = 1

    enum class Status { OK, SERVER_TOO_OLD, APP_TOO_OLD }

    fun check(config: AuthConfig, appVersionCode: Int): Status = when {
        config.api_version < MIN_SERVER_API -> Status.SERVER_TOO_OLD
        config.android != null && config.android.min_version_code > appVersionCode -> Status.APP_TOO_OLD
        else -> Status.OK
    }

    /** An update is offered when the server holds a newer build than the one installed. */
    fun updateAvailable(release: AndroidRelease?, appVersionCode: Int): Boolean =
        release != null && release.version_code > appVersionCode && release.sha256.length == 64
}

/** A file the uploader reads in chunks (an Android content Uri, or a file in tests). */
interface UploadSource {
    val name: String
    val size: Long
    /** A stable key for resuming the same file later (name, size, last modified). */
    val resumeKey: String
    fun open(offset: Long): InputStream
}

/**
 * Sends one file to /api/uploads (or /api/admin/uploads) in resumable chunks, a port of frontend/src/lib/upload.js.
 * Returns the upload id once every byte is on the server. Finishing (making the song or submission) is separate.
 */
class ChunkedUploader(
    private val api: SongsApi,
    private val store: KeyValueStore,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    private fun key(src: UploadSource) = "upload.${src.resumeKey.hashCode()}.${src.size}"

    suspend fun send(src: UploadSource, base: String = "api/uploads", onProgress: (Long) -> Unit = {}, onUploadId: (String) -> Unit = {}): String {
        var id = store.get(key(src))
        var chunk = 5L * 1024 * 1024
        var offset = 0L
        if (id != null) {
            try {
                val r = api.uploadStatus(base, id)
                if (r.size != src.size) throw IllegalStateException("size changed")
                offset = r.received
            } catch (e: Exception) {
                if (e is ApiException && e.isNetwork) throw e
                id = null
                store.put(key(src), null)
            }
        }
        if (id == null) {
            val r = api.startUpload(base, src.name, src.size)
            id = r.upload_id
            if (r.chunk_size > 0) chunk = r.chunk_size
            offset = 0
            store.put(key(src), id)
        }
        onUploadId(id)
        onProgress(offset)
        val buf = ByteArray(min(chunk, 16L * 1024 * 1024).toInt())
        var tries = 0
        while (offset < src.size) {
            val want = min(buf.size.toLong(), src.size - offset).toInt()
            val n = src.open(offset).use { readFully(it, buf, want) }
            if (n <= 0) throw ApiException(0, "read", "Couldn't read ${src.name} on this phone.")
            try {
                val r = api.putChunk(base, id, offset, buf, n)
                offset = if (r.received > 0) r.received else offset + n
                tries = 0
                onProgress(offset)
            } catch (e: ApiException) {
                val received = e.body?.received
                if (e.status == 409 && received != null) { offset = received; continue }
                if (e.status == 404) { store.put(key(src), null); throw ApiException(404, "gone", "This upload expired. Add the file again to restart it.") }
                if ((e.isNetwork || e.status == 429 || e.status >= 500) && ++tries < MAX_TRIES) {
                    sleep(min(15_000L, 1000L shl (tries - 1)))
                    continue
                }
                throw e
            }
        }
        return id
    }

    fun forget(src: UploadSource) = store.put(key(src), null)

    private fun readFully(input: InputStream, buf: ByteArray, want: Int): Int {
        var got = 0
        while (got < want) {
            val r = input.read(buf, got, want - got)
            if (r < 0) break
            got += r
        }
        return got
    }

    companion object { const val MAX_TRIES = 6 }
}

/** Builds the metadata a contribution needs ("I own or may share this"). */
fun contributionMeta(title: String?, artist: String?, album: String?, licence: String, credit: String?, source: String?): JsonObject =
    kotlinx.serialization.json.buildJsonObject {
        if (!title.isNullOrBlank()) put("title", kotlinx.serialization.json.JsonPrimitive(title))
        if (!artist.isNullOrBlank()) put("artist", kotlinx.serialization.json.JsonPrimitive(artist))
        if (!album.isNullOrBlank()) put("album", kotlinx.serialization.json.JsonPrimitive(album))
        put("rights", kotlinx.serialization.json.buildJsonObject {
            put("confirmed", kotlinx.serialization.json.JsonPrimitive(true))
            put("licence", kotlinx.serialization.json.JsonPrimitive(licence))
            if (!credit.isNullOrBlank()) put("credit_text", kotlinx.serialization.json.JsonPrimitive(credit))
            if (!source.isNullOrBlank()) put("source_url", kotlinx.serialization.json.JsonPrimitive(source))
        })
    }
