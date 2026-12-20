package com.abinaavk.songs.core

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ResponseCacheTest {
    private fun tmp() = Files.createTempDirectory("rc").toFile()

    @Test fun keepsAndClears() {
        val c = FileResponseCache(tmp())
        assertNull(c.get("/api/home"))
        c.put("/api/home", """{"a":1}""")
        assertEquals("""{"a":1}""", c.get("/api/home"))
        c.put("/api/home", """{"a":2}""")
        assertEquals("""{"a":2}""", c.get("/api/home"))
        c.clear()
        assertNull(c.get("/api/home"))
    }

    @Test fun trimsTheOldest() {
        val dir = tmp()
        val c = FileResponseCache(dir, maxBytes = 1000)
        repeat(60) { c.put("/api/p/$it", "x".repeat(100)) }
        val total = dir.listFiles()!!.filter { it.name.endsWith(".json") }.sumOf { it.length() }
        assertTrue(total <= 1000 + 25 * 100, "kept $total bytes")
    }

    @Test fun answersFromThePhoneWithNoConnection() = runBlocking {
        // nothing listens on this port, so every request fails as "no connection"
        val api = SongsApi("http://127.0.0.1:9/".toHttpUrl(), OkHttpClient())
        val c = FileResponseCache(tmp())
        api.cache = c
        c.put("api/home", """{"x":5}""")
        val got = api.call("GET", "api/home", JsonObject.serializer())
        assertEquals("5", got["x"].toString())
        assertTrue(api.lastReadOffline)
        // saved-only reads never touch the network
        val only = withContext(CacheOnly()) { api.call("GET", "api/home", JsonObject.serializer()) }
        assertEquals("5", only["x"].toString())
        val e = assertFailsWith<ApiException> { withContext(CacheOnly()) { api.call("GET", "api/nope", JsonObject.serializer()) } }
        assertEquals("not_saved", e.code)
        // the player is never answered from a saved copy
        c.put("api/player", "{}")
        assertFailsWith<ApiException> { api.call("GET", "api/player", JsonObject.serializer()) }
        Unit
    }
}
