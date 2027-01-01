package com.abinaavk.songs.core

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class UtilTest {
    @Test fun aRefusedSongEndIsSeen() {
        val q = listOf(QueueEntry(qid = "1", track = Track(id = 7)), QueueEntry(qid = "2", track = Track(id = 8)))
        assertEquals(false, SyncMath.advanceRefused(PlayerState(queue = q, queue_index = 1), "2"))
        assertEquals(true, SyncMath.advanceRefused(PlayerState(queue = q, queue_index = 0), "2"))
        assertEquals(false, SyncMath.advanceRefused(PlayerState(queue = emptyList(), queue_index = -1), "2"))
    }

    @Test fun playWindowSendsAFullListOf500() {
        assertEquals(0 to 500, SyncMath.playWindow(500, 0))          // all 500 from the first song (was 450)
        assertEquals(0 to 500, SyncMath.playWindow(500, 499))        // the last song: the window reaches back
        assertEquals(150 to 650, SyncMath.playWindow(1000, 200))     // 50 before, the rest after
        assertEquals(500 to 1000, SyncMath.playWindow(1000, 990))    // near the end: filled from before
        assertEquals(0 to 12, SyncMath.playWindow(12, 5))
        assertEquals(0 to 0, SyncMath.playWindow(0, 0))
    }

    @Test fun serverUrls() {
        assertEquals("https://songs.example.com/", normalizeServerUrl("songs.example.com")?.toString())
        assertEquals("http://10.0.0.5:8004/", normalizeServerUrl(" http://10.0.0.5:8004/ ")?.toString())
        assertEquals("https://x.org/songs/", normalizeServerUrl("https://x.org/songs?y=1#z")?.toString())
        assertNull(normalizeServerUrl(""))
        assertNull(normalizeServerUrl("http://"))
        val api = SongsApi("https://x.org/songs/".toHttpUrl(), OkHttpClient())
        assertEquals("https://x.org/songs/api/tracks/3/stream?quality=high", api.streamUrl(3, "high"))
        assertEquals("https://x.org/songs/api/covers/9?size=96", api.coverUrl(9, 96))
    }

    @Test fun seeksOnlyOnARealSeek() {
        val old = PlayerState(seek_id = 3, version = 10, is_playing = true)
        assertEquals(false, SyncMath.shouldSeek(old, old.copy(version = 11), 10_000, 16_000, false))
        assertEquals(true, SyncMath.shouldSeek(old, old.copy(version = 11, seek_id = 4), 10_000, 60_000, false))
        assertEquals(false, SyncMath.shouldSeek(old, old.copy(version = 11, seek_id = 4), 10_000, 10_800, false))
        val legacy = PlayerState(version = 10, is_playing = true)
        assertEquals(false, SyncMath.shouldSeek(legacy, legacy.copy(version = 11), 10_000, 20_000, true))
        assertEquals(true, SyncMath.shouldSeek(legacy, legacy.copy(version = 11), 10_000, 20_000, false))
        assertEquals(false, SyncMath.shouldSeek(legacy, legacy.copy(version = 11), 10_000, 13_000, false))
    }

    @Test fun livePosition() {
        val t = Track(id = 1, duration_ms = 100_000)
        val playing = PlayerState(track = t, position_ms = 10_000, server_ts = 1000.0, is_playing = true)
        assertEquals(15_000, SyncMath.livePosition(playing, 1_005_000))
        assertEquals(17_000, SyncMath.livePosition(playing, 1_005_000, skewMs = 2000))
        assertEquals(100_000, SyncMath.livePosition(playing, 9_000_000))
        assertEquals(10_000, SyncMath.livePosition(playing.copy(is_playing = false), 9_000_000))
        assertEquals(0, SyncMath.livePosition(PlayerState(), 1))
        assertEquals(1_500_000, SyncMath.tsToMs(1500.0))
        assertEquals(1_797_673_021_205, SyncMath.tsToMs(1797673021.2053323))
    }

    @Test fun nextIndex() {
        assertEquals(1, SyncMath.peekNextIndex(3, 0, "off"))
        assertEquals(null, SyncMath.peekNextIndex(3, 2, "off"))
        assertEquals(0, SyncMath.peekNextIndex(3, 2, "all"))
        assertEquals(2, SyncMath.peekNextIndex(3, 2, "one"))
        assertEquals(null, SyncMath.peekNextIndex(0, -1, "all"))
        repeat(50) { val b = SyncMath.backoffMs(it, 1000, 20000); assertTrue(b in 750..25000) }
    }

    @Test fun lyrics() {
        val l = Lrc.parse("[ar:x]\n[00:01.50] one\n[00:00.00][00:03.2]chorus\nno tag\n[01:02.123] late")
        assertEquals(listOf(0L, 1500L, 3200L, 62123L), l.map { it.timeMs })
        assertEquals("chorus", l[0].text)
        assertEquals(-1, Lrc.activeIndex(Lrc.parse("[00:02.00]a"), 1000))
        assertEquals(1, Lrc.activeIndex(l, 2000))
        assertEquals(3, Lrc.activeIndex(l, 99_000))
        assertTrue(Lrc.parse(null).isEmpty())
    }

    @Test fun formatting() {
        assertEquals("0:40", Fmt.duration(40_000))
        assertEquals("1:02:03", Fmt.duration(3_723_000))
        assertEquals("1 song", Fmt.count(1, "song"))
        assertEquals("2 songs", Fmt.count(2, "song"))
        assertEquals("1.5 MB", Fmt.bytes(1_572_864))
    }

    @Test fun compat() {
        val rel = AndroidRelease(version_code = 5, sha256 = "a".repeat(64))
        assertTrue(Compat.updateAvailable(rel, 4))
        assertFalse(Compat.updateAvailable(rel, 5))
        assertFalse(Compat.updateAvailable(rel.copy(sha256 = ""), 1))
        assertFalse(Compat.updateAvailable(null, 1))
        assertEquals(Compat.Status.OK, Compat.check(AuthConfig(api_version = 1), 1))
        assertEquals(Compat.Status.APP_TOO_OLD, Compat.check(AuthConfig(api_version = 1, android = AndroidRelease(min_version_code = 3)), 2))
    }

    @Test fun cookieJarKeepsSessionPerHost() {
        val store = MemoryStore()
        val jar = PersistentCookieJar(store)
        val url = "https://songs.example.com/api/auth/login".toHttpUrl()
        val c = okhttp3.Cookie.parse(url, "gs_session=abc; Path=/; Max-Age=2592000; HttpOnly; Secure; SameSite=Lax")!!
        jar.saveFromResponse(url, listOf(c))
        val again = PersistentCookieJar(store)
        assertEquals("abc", again.loadForRequest("https://songs.example.com/api/home".toHttpUrl()).single().value)
        assertTrue(again.loadForRequest("https://other.example.com/api/home".toHttpUrl()).isEmpty())
        assertTrue(again.hasSession("songs.example.com"))
        again.clear()
        assertFalse(PersistentCookieJar(store).hasSession("songs.example.com"))
    }

    @Test fun uploaderResumesAfterStaleOffsetAndRetries() = runBlocking<Unit> {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"upload_id":"u1","chunk_size":4}"""))
        server.enqueue(MockResponse().setBody("""{"received":4}"""))
        server.enqueue(MockResponse().setResponseCode(409).setBody("""{"error":"stale_offset","message":"x","received":6}"""))
        server.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":"busy"}"""))
        server.enqueue(MockResponse().setBody("""{"received":10}"""))
        server.start()
        val api = SongsApi(server.url("/"), OkHttpClient())
        val data = "0123456789".toByteArray()
        val src = object : UploadSource {
            override val name = "a.mp3"
            override val size = data.size.toLong()
            override val resumeKey = "a.mp3|10|1"
            override fun open(offset: Long) = ByteArrayInputStream(data, offset.toInt(), data.size - offset.toInt())
        }
        val store = MemoryStore()
        val progress = mutableListOf<Long>()
        val id = ChunkedUploader(api, store, sleep = {}).send(src, onProgress = { progress.add(it) })
        assertEquals("u1", id)
        assertEquals(10L, progress.last())
        assertEquals("POST", server.takeRequest().method)
        assertEquals("/api/uploads/u1?offset=0", server.takeRequest().path)
        assertEquals("/api/uploads/u1?offset=4", server.takeRequest().path)
        val r = server.takeRequest()
        assertEquals("/api/uploads/u1?offset=6", r.path)
        assertEquals("6789", r.body.readUtf8())
        assertEquals("GaiaSongs", r.getHeader("X-Request"))
        server.shutdown()
    }

    @Test fun errorsCarryTheServerMessage() = runBlocking<Unit> {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"invalid_credentials","message":"Incorrect email or password."}"""))
        server.enqueue(MockResponse().setResponseCode(502).setBody("<html>bad gateway</html>"))
        server.enqueue(MockResponse().setResponseCode(502).setBody("""{"error":"fetch_failed","message":"Remote server returned 404."}"""))
        server.enqueue(MockResponse().setBody("<html>not json</html>"))
        server.start()
        val api = SongsApi(server.url("/"), OkHttpClient())
        val e = assertFailsWith<ApiException> { api.login("a@b.c", "x") }
        assertEquals(401, e.status); assertEquals("Incorrect email or password.", e.message)
        val e2 = assertFailsWith<ApiException> { api.home() }
        // the proxy's page while Songs restarts is no connection; an answer from Songs itself is not
        assertTrue(e2.isNetwork); assertTrue(e2.message.contains("server"))
        val e5 = assertFailsWith<ApiException> { api.home() }
        assertEquals(502, e5.status); assertEquals("Remote server returned 404.", e5.message)
        val e3 = assertFailsWith<ApiException> { api.home() }
        assertEquals("bad_response", e3.code)
        server.shutdown()
        val e4 = assertFailsWith<ApiException> { api.home() }
        assertTrue(e4.isNetwork)
    }
}
