package com.abinaavk.songs.core

import kotlinx.serialization.builtins.ListSerializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Decodes responses captured from a real Songs server (scripts/e2e_server.py). */
class ModelsTest {
    private fun fx(name: String) = requireNotNull(javaClass.getResource("/fixtures/$name")) { name }.readText()

    @Test fun authConfigFromOldServerHasNoApiVersion() {
        val c = SongsJson.decodeFromString(AuthConfig.serializer(), fx("auth_config.json"))
        assertTrue(c.google)
        assertEquals(0, c.api_version)
        assertNull(c.android)
        assertEquals(Compat.Status.SERVER_TOO_OLD, Compat.check(c, 1))
    }

    @Test fun shortReportAnswerIsMarkedUnchanged() {
        val s = SongsJson.decodeFromString(PlayerState.serializer(),
            """{"unchanged":true,"version":12,"server_ts":1797747500.2,"position_ms":5000,"is_playing":true,"active_device_id":"p1","seek_id":3,"control_id":4}""")
        assertTrue(s.unchanged)
        assertTrue(s.queue.isEmpty())
        val full = SongsJson.decodeFromString(PlayerState.serializer(), """{"version":12,"queue":[]}""")
        assertTrue(!full.unchanged)
    }

    @Test fun otherApps() {
        val o = SongsJson.decodeFromString(OtherApps.serializer(),
            """{"available":true,"ready":true,"state":"running","url":"https://songs.abinaavk.com/navidrome","username":"abi","password_set_at":1797747500.2}""")
        assertTrue(o.ready)
        assertEquals("abi", o.username)
        val p = SongsJson.decodeFromString(OtherAppsPassword.serializer(), """{"url":"u","username":"abi","password":"abcd-efgh-jkmn-pqrs"}""")
        assertEquals("abcd-efgh-jkmn-pqrs", p.password)
    }

    @Test fun me() {
        val u = SongsJson.decodeFromString(MeResponse.serializer(), fx("me.json")).user
        assertNotNull(u)
        assertTrue(u.isAdmin)
    }

    @Test fun homeShelves() {
        val h = SongsJson.decodeFromString(Home.serializer(), fx("home.json"))
        assertTrue(h.greeting.startsWith("Good"))
        val mine = h.shelves.first { it.id == "your_playlists" }.cards()
        assertEquals("all", mine.first().id)
        assertEquals("library", mine.first().type)
        val tracks = h.shelves.first { it.kind == "tracks" }.tracks()
        assertTrue(tracks.isNotEmpty())
        assertTrue(tracks.all { it.id > 0 && it.title.isNotBlank() })
    }

    @Test fun albumArtistPlaylistSearch() {
        val a = SongsJson.decodeFromString(AlbumDetail.serializer(), fx("album_1.json"))
        assertEquals(3, a.tracks.size)
        assertEquals("Glass Horizons", a.album.title)
        val ar = SongsJson.decodeFromString(ArtistDetail.serializer(), fx("artist_1.json"))
        assertEquals("Nova Ensemble", ar.artist.name)
        val p = SongsJson.decodeFromString(PlaylistDetail.serializer(), fx("pl_1.json"))
        assertEquals("Road trip", p.playlist.name)
        assertTrue(p.tracks.all { it.entry_id != null })
        val s = SongsJson.decodeFromString(SearchResult.serializer(), fx("search_q_a.json"))
        assertEquals("track", s.top?.type)
        val g = SongsJson.decodeFromString(ListSerializer(Genre.serializer()), fx("genres.json"))
        assertTrue(g.isNotEmpty())
        val t = SongsJson.decodeFromString(Paged.serializer(Track.serializer()), fx("tracks_limit_3.json"))
        assertEquals(3, t.items.size)
        assertEquals("Nova Ensemble", t.items[0].artistNames)
    }

    @Test fun playerStateWithNumericQids() {
        val s = SongsJson.decodeFromString(PlayerState.serializer(), fx("cmd_play.json"))
        assertEquals("1", s.queue[0].qid)
        assertEquals(0, s.queue_index)
        assertEquals("album", s.context?.type)
        assertEquals("1", s.context?.id)
        assertTrue(s.server_ts > 1e9)
        assertEquals(1, s.devices.size)
    }

    @Test fun unknownFieldsAndNullsAreTolerated() {
        val s = SongsJson.decodeFromString(Track.serializer(), """{"id":5,"title":null,"brand_new_field":{"x":1},"genres":null,"duration_ms":"12"}""")
        assertEquals(5, s.id)
        assertEquals("", s.title)
        assertEquals(12L, s.duration_ms)
        assertEquals("Unknown artist", s.artistNames)
    }

    @Test fun limitsAndStats() {
        val l = SongsJson.decodeFromString(UploadLimits.serializer(), fx("uploads_limits.json"))
        assertTrue(".mp3" in l.extensions)
        val st = SongsJson.decodeFromString(Stats.serializer(), fx("stats_range_all.json"))
        assertEquals("all", st.range)
    }
}
