package com.abinaavk.songs.core

import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * The last answer to each library read (Home, playlists, Liked Songs, albums, lyrics...), kept on the phone. Screens
 * open from it at once and refresh behind it, and it is what the app shows with no connection.
 */
interface ResponseCache {
    fun get(key: String): String?
    fun put(key: String, body: String)
    fun clear()
}

/** Run a read with this in the coroutine context to answer from [ResponseCache] only, without the network. */
class CacheOnly : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<CacheOnly>
}

/** One file per read in [dir], the oldest removed past [maxBytes]. */
class FileResponseCache(private val dir: File, private val maxBytes: Long = 40L * 1024 * 1024) : ResponseCache {
    private var writes = 0

    private fun file(key: String): File {
        val h = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir, "$h.json")
    }

    override fun get(key: String): String? = runCatching { file(key).takeIf { it.isFile }?.readText() }.getOrNull()

    @Synchronized override fun put(key: String, body: String) {
        if (body.length > 4_000_000) return
        runCatching {
            dir.mkdirs()
            val f = file(key)
            val tmp = File(dir, f.name + ".tmp")
            tmp.writeText(body)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            if (++writes % 25 == 0) trim()
        }
    }

    private fun trim() {
        val files = dir.listFiles()?.filter { it.name.endsWith(".json") }?.sortedByDescending { it.lastModified() } ?: return
        var total = 0L
        for (f in files) { total += f.length(); if (total > maxBytes) f.delete() }
    }

    @Synchronized override fun clear() { dir.listFiles()?.forEach { it.delete() } }
}
