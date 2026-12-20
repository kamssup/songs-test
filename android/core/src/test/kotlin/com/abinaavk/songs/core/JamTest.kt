package com.abinaavk.songs.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.add
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JamTest {
    @Test fun parsesJamInfo() {
        val j = JamInfo.parse(
            """{"active":true,"code":"ABC234","link":"/jam/ABC234","control":"host","host_user_id":1,"you_are_host":false,
               "can_control":false,"members":[{"id":1,"name":"Hana","host":true,"online":true,"you":false},
               {"id":2,"name":"Gopi","host":false,"online":false,"you":true}],"max_members":12,"version":3,"later":"ignored"}""",
        )!!
        assertTrue(j.active)
        assertEquals("ABC234", j.code)
        assertEquals("Hana", j.hostName)
        assertFalse(j.can_control)
        assertFalse(j.everyoneControls)
        assertEquals(listOf(false, true), j.members.map { it.you })
        assertEquals(3, j.version)
        assertFalse(JamInfo.parse("""{"active":false}""")!!.active)
        assertNull(JamInfo.parse("not json"))
    }

    @Test fun codesAndLinks() {
        assertEquals("ABC234", JamCode.normalize(" abc-234 "))
        assertEquals("ABC234", JamCode.normalize("ABC 234"))
        assertNull(JamCode.normalize("ABC23"))
        assertNull(JamCode.normalize("ABC231"))   // no 1 in codes
        assertEquals("ABC234", JamCode.typed("ab c-2345é"))
        assertEquals("A B C 2 3 4", JamCode.spaced("ABC234"))
        assertEquals("ABC234", JamCode.fromLink("https://songs.abinaavk.com/jam/ABC234"))
        assertEquals("ABC234", JamCode.fromLink("https://songs.abinaavk.com/jam/abc234/?x=1"))
        assertEquals("ABC234", JamCode.fromLink("songs://jam/ABC234"))
        assertEquals("ABC234", JamCode.fromLink("songs-debug://jam/abc234"))
        assertNull(JamCode.fromLink("songs://auth?code=ABC234"))
        assertNull(JamCode.fromLink("https://songs.abinaavk.com/album/12"))
        assertNull(JamCode.fromLink("https://songs.abinaavk.com/jam/ABC234/extra"))
        assertNull(JamCode.fromLink(null))
    }

    @Test fun recentSearches() {
        var l = emptyList<String>()
        l = RecentSearches.add(l, "  lofi  beats ")
        l = RecentSearches.add(l, "Aurora")
        l = RecentSearches.add(l, "LOFI BEATS")
        assertEquals(listOf("LOFI BEATS", "Aurora"), l)
        assertEquals(l, RecentSearches.add(l, "   "))
        for (i in 1..10) l = RecentSearches.add(l, "q$i")
        assertEquals(RecentSearches.MAX, l.size)
        assertEquals("q10", l.first())
        assertEquals(listOf("q10", "q8"), RecentSearches.remove(listOf("q10", "Q9", "q8"), "q9"))

        val fromServer = buildJsonArray { add("a"); add(" A "); add(""); add(JsonPrimitive(3)); add("b") }
        assertEquals(listOf("a", "b"), RecentSearches.fromJson(fromServer))
        assertNull(RecentSearches.fromJson(JsonPrimitive("a")))
        assertNull(RecentSearches.fromJson(null))
        assertEquals(listOf("x", "y"), RecentSearches.fromJson(RecentSearches.toJson(listOf("x", "y"))))
    }

    @Test fun jamAndWaveformCalls() = runBlocking<Unit> {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"no_jam","message":"There's no Jam with that code. It may have ended."}"""))
        server.enqueue(MockResponse().setBody("""{"track_id":4,"bars":[1,50,100]}"""))
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"no_waveform","message":"No waveform"}"""))
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":"oops","message":"Broken"}"""))
        server.start()
        try {
            val api = SongsApi(server.url("/"), OkHttpClient())
            val e = assertFailsWith<ApiException> { api.joinJam("dev-1", "ZZZ999") }
            assertEquals(404, e.status)
            assertEquals("There's no Jam with that code. It may have ended.", e.message)
            val join = server.takeRequest()
            assertEquals("/api/jam/join", join.path)
            assertEquals("GaiaSongs", join.getHeader("X-Request"))
            assertTrue(join.body.readUtf8().let { it.contains("\"code\":\"ZZZ999\"") && it.contains("\"device_id\":\"dev-1\"") })
            assertEquals(listOf(1, 50, 100), api.waveform(4))
            assertNull(api.waveform(5))
            assertEquals(500, assertFailsWith<ApiException> { api.waveform(6) }.status)
        } finally {
            server.shutdown()
        }
    }
}
