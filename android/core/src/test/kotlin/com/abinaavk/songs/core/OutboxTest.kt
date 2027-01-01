package com.abinaavk.songs.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OutboxTest {
    private fun t(id: Long, title: String = "Song $id") = Track(id = id, title = title, duration_ms = 1000)
    private val offline = "http://127.0.0.1:9/".toHttpUrl()   // nothing listens here: every request fails as "no connection"

    private fun offlineApi(box: Outbox): SongsApi {
        val api = SongsApi(offline, OkHttpClient())
        api.cache = FileResponseCache(Files.createTempDirectory("ob").toFile())
        api.outbox = box
        return api
    }

    @Test fun aPlaylistMadeOfflineOpensAndListsWithItsSongs() = runBlocking {
        val box = Outbox(MemoryStore(), clock = { 1_000_000L })
        val api = offlineApi(box)
        api.cache!!.put("api/playlists", """[{"id":5,"name":"Old","mine":true,"track_count":2}]""")
        val id = box.createPlaylist("Road trip", listOf(t(1), t(2)))
        assertTrue(id < 0)
        box.addTracks(id, listOf(t(3)))
        box.rename(id, "Road trip 2")
        val list = api.playlists()
        assertEquals(listOf("Road trip 2", "Old"), list.map { it.name })
        assertEquals(3, list[0].track_count)
        assertTrue(list[0].local)
        val d = api.playlist(id)
        assertEquals("Road trip 2", d.playlist.name)
        assertEquals(listOf(1L, 2L, 3L), d.tracks.map { it.id })
        // taking out a song added offline drops it from the waiting change
        box.removeEntry(id, d.tracks[1].entry_id!!)
        assertEquals(listOf(1L, 3L), api.playlist(id).tracks.map { it.id })
        // deleting a playlist that never reached the server forgets it and its changes
        box.delete(id)
        assertTrue(box.isEmpty)
        assertEquals(listOf("Old"), api.playlists().map { it.name })
    }

    @Test fun changesShowOnTheSavedCopy() = runBlocking {
        val box = Outbox(MemoryStore())
        val api = offlineApi(box)
        api.cache!!.put("api/playlists/5", """{"playlist":{"id":5,"name":"Mix","mine":true},"tracks":[
            {"id":1,"title":"A","entry_id":11},{"id":2,"title":"B","entry_id":12},{"id":3,"title":"C","entry_id":13}]}""")
        api.cache!!.put("api/likes?offset=0&limit=500", """{"total":1,"items":[{"id":2,"title":"B","liked":true}]}""")
        box.removeEntry(5, "12")
        box.move(5, "13", "11", null)
        box.addTracks(5, listOf(t(9, "Z")))
        box.setPublic(5, true)
        box.like(t(4, "D"), true)
        box.like(t(2, "B"), false)
        box.like(t(4, "D"), true)     // the last tap on a song is the one kept
        val d = api.playlist(5)
        assertEquals(listOf("C", "A", "Z"), d.tracks.map { it.title })
        assertTrue(d.playlist.public)
        assertEquals(3, d.playlist.track_count)
        val likes = api.likes(0, 500)
        assertEquals(listOf("D"), likes.items.map { it.title })
        assertEquals(1, likes.total)
        assertEquals(6, box.size)
    }

    @Test fun savingSomeoneElsesPlaylistOffline() = runBlocking {
        val box = Outbox(MemoryStore())
        val api = offlineApi(box)
        api.cache!!.put("api/playlists", "[]")
        val pick = Playlist(id = 40, name = "Top Hits", mine = false, featured = true, track_count = 50)
        box.setSaved(pick, true)
        val l = api.playlists()
        assertEquals(listOf("Top Hits"), l.map { it.name })
        assertTrue(l[0].saved)
        box.setSaved(pick, false)
        assertEquals(emptyList(), api.playlists())
    }

    @Test fun keptAcrossRestarts() {
        val store = MemoryStore()
        val a = Outbox(store)
        val id = a.createPlaylist("Kept", listOf(t(1)))
        a.like(t(2), true)
        val b = Outbox(store)
        assertEquals(2, b.size)
        assertTrue(b.answer("api/playlists/$id")!!.contains("Kept"))
    }

    @Test fun flushSendsInOrderAndFollowsTheNewId() = runBlocking {
        val server = MockWebServer()
        val seen = mutableListOf<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val line = "${request.method} ${request.path} ${request.body.readUtf8()}"
                seen.add(line)
                return when {
                    request.method == "POST" && request.path == "/api/playlists" -> MockResponse().setResponseCode(201).setBody("""{"id":77,"name":"Road"}""")
                    request.path == "/api/playlists/99" -> MockResponse().setResponseCode(404).setBody("""{"error":"not_found","message":"Playlist not found."}""")
                    request.method == "GET" && request.path == "/api/playlists/77" -> MockResponse().setBody("""{"playlist":{"id":77,"name":"Road"},"tracks":[]}""")
                    else -> MockResponse().setBody("{}")
                }
            }
        }
        server.start()
        try {
            val box = Outbox(MemoryStore())
            val api = SongsApi(server.url("/"), OkHttpClient())
            api.outbox = box
            val id = box.createPlaylist("Road", listOf(t(1), t(2)))
            box.addTracks(id, listOf(t(3)))
            box.setPublic(id, true)
            box.rename(99, "Gone")          // refused by the server: dropped and reported
            box.like(t(5), true)
            val r = box.flush(api)
            assertEquals(4, r.sent)
            assertEquals(listOf("Playlist not found."), r.refused)
            assertEquals(0, r.waiting)
            assertTrue(box.isEmpty)
            assertEquals(listOf(
                """POST /api/playlists {"name":"Road","track_ids":[1,2]}""",
                """POST /api/playlists/77/tracks {"track_ids":[3]}""",
                """PATCH /api/playlists/77 {"is_public":true}""",
                """PATCH /api/playlists/99 {"name":"Gone"}""",
                "POST /api/tracks/5/like ",
            ), seen)
            // the screen still open on the offline id now reads the real playlist
            assertEquals(77, api.playlist(id).playlist.id)
        } finally {
            server.shutdown()
        }
    }

    @Test fun flushStopsWithoutAConnectionAndKeepsEverything() = runBlocking {
        val box = Outbox(MemoryStore())
        box.like(t(1), true)
        box.addTracks(5, listOf(t(2)))
        val r = box.flush(SongsApi(offline, OkHttpClient()))
        assertEquals(0, r.sent)
        assertEquals(2, r.waiting)
        assertFalse(box.isEmpty)
        Unit
    }

    @Suppress("unused") private val listSer = ListSerializer(Playlist.serializer())

    @Test fun aRestartingServerNeverLosesAChange() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val box = Outbox(MemoryStore())
            val api = SongsApi(server.url("/"), OkHttpClient())
            box.like(t(1), true)
            // the proxy answers while Songs restarts; then a fault and a "too many requests" from Songs itself
            for (code in listOf(502, 530, 500, 429)) {
                server.enqueue(MockResponse().setResponseCode(code).setBody(if (code < 502) """{"error":"x","message":"Later."}""" else "<html>Bad gateway</html>"))
                val r = box.flush(api)
                assertEquals(1, r.waiting, "after $code")
                assertTrue(r.refused.isEmpty(), "after $code")
            }
            server.enqueue(MockResponse().setBody("{}"))
            assertEquals(1, box.flush(api).sent)
            assertTrue(box.isEmpty)
            // one the server can't ever take is let go in the end, so it doesn't hold up the others
            box.like(t(2), true)
            box.like(t(3), true)
            repeat(10) { server.enqueue(MockResponse().setResponseCode(500)) }
            server.enqueue(MockResponse().setBody("{}"))
            var last = box.flush(api)
            repeat(9) { last = box.flush(api) }
            assertEquals(1, last.sent)
            assertEquals(1, last.refused.size)
            assertTrue(box.isEmpty)
            // a real answer from Songs is not "no connection"
            server.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":"busy","message":"Try again."}"""))
            val e = runCatching { api.jam() }.exceptionOrNull() as ApiException
            assertEquals(503, e.status)
        } finally { server.shutdown() }
    }
}
