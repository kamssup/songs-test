package com.abinaavk.songs.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assume.assumeTrue
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A Chromecast as the app sees it: it holds two songs, reports back a moment later, and moves on by itself. */
private class FakeCast(private val scope: CoroutineScope) : CastRemote {
    lateinit var engine: CastEngine
    var items = listOf<CastItem>()
    var state = CastState.IDLE
    var pos = 0L
    var vol = 0.35f
    val loads = mutableListOf<Triple<Long, Long, Boolean>>()
    var refuse = 0

    val current: CastItem? get() = items.firstOrNull()
    fun say(s: CastState, idle: CastIdle = CastIdle.NONE, key: String? = current?.key) { state = s; scope.launch { engine.onStatus(CastStatus(key, s, idle)) } }

    override fun load(items: List<CastItem>, positionMs: Long, autoplay: Boolean) {
        this.items = items; pos = positionMs
        loads.add(Triple(items[0].track.id, positionMs, autoplay))
        if (refuse > 0) { refuse--; say(CastState.IDLE, CastIdle.ERROR); return }
        say(CastState.BUFFERING); say(if (autoplay) CastState.PLAYING else CastState.PAUSED)
    }
    override fun setNext(item: CastItem?) { items = listOfNotNull(items.firstOrNull(), item) }
    override fun play() = say(CastState.PLAYING)
    override fun pause() = say(CastState.PAUSED)
    override fun seek(ms: Long) { pos = ms }
    override fun stop() { val k = current?.key; items = emptyList(); say(CastState.IDLE, CastIdle.STOPPED, k) }
    override fun position() = pos
    override fun setVolume(volume: Float) { vol = volume }

    fun finishSong() {
        val k = current?.key
        items = items.drop(1); pos = 0
        if (items.isEmpty()) say(CastState.IDLE, CastIdle.FINISHED, k) else { say(CastState.BUFFERING); say(CastState.PLAYING) }
    }
}

/** Casting from the app against a real Songs server (see [LiveServerTest]). */
class CastTest {
    private val base = System.getenv("SONGS_TEST_URL").orEmpty()
    private val password = System.getenv("SONGS_TEST_PASSWORD").orEmpty().ifEmpty { "e2e-password-123" }
    private val exec = Executors.newSingleThreadExecutor()
    private val main = exec.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + main)

    @After fun done() { scope.cancel(); exec.shutdownNow() }

    private fun <T> onMain(f: () -> T): T = runBlocking { withContext(main) { f() } }
    private fun waitFor(what: String, ms: Long = 10_000, f: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (onMain(f)) return; Thread.sleep(20) }
        throw AssertionError("Timed out: $what")
    }

    private inner class Rig {
        val api = SongsApi(base.toHttpUrl(), OkHttpClient.Builder().cookieJar(PersistentCookieJar(MemoryStore())).build())
        val fake = FakeCast(scope)
        val local = FakeEngine()
        var links: suspend (List<Long>) -> CastLinks = { api.castLinks(it) }
        var unreachable = 0
        val cast = CastEngine(fake, { links(it) }, { api.url(it).toString() }, scope).also { fake.engine = it; it.onUnreachable = { unreachable++ } }
        val out = OutputSwitch(local, { local.events = it }, cast, { cast.events = it })
        val songs: List<Track>
        val phone: PlayerSync
        val other: PlayerSync
        private val otherEngine = FakeEngine()

        init {
            runBlocking { api.login("cast@example.com", password) }
            songs = runBlocking { api.tracks(limit = 6).items }
            phone = PlayerSync(api, out, scope, MemoryStore(), { false }, "Phone", "phone").also { out.events = it }
            val api2 = SongsApi(base.toHttpUrl(), OkHttpClient.Builder().cookieJar(PersistentCookieJar(MemoryStore())).build())
            runBlocking { api2.login("cast@example.com", password) }
            other = PlayerSync(api2, otherEngine, scope, MemoryStore(), { false }, "Laptop", "computer").also { otherEngine.events = it }
            onMain { phone.start(); other.start() }
            waitFor("both ready") { phone.ui.value.ready && phone.ui.value.connected && other.ui.value.ready && other.ui.value.connected }
            onMain { phone.setShuffleOff(); phone.playTracks(songs, 0) }
            waitFor("the phone plays") { local.playing && local.track?.id == songs[0].id && phone.isActive && phone.ui.value.state?.track?.id == songs[0].id }
            waitFor("the laptop sees it") { other.ui.value.state?.let { it.is_playing && it.track?.id == songs[0].id && it.queue.size == songs.size } == true }
        }

        fun connect() {
            onMain { local.pos = 12_000; cast.reset(); out.toCast(); cast.onRemoteVolume(fake.vol) }
            waitFor("the speaker plays") { fake.state == CastState.PLAYING && fake.current?.track?.id == songs[0].id }
        }
        fun server() = runBlocking { api.playerState() }
        fun stop() = onMain { runBlocking { phone.cmd("pause") }; phone.stop(); other.stop() }
    }

    private fun PlayerSync.setShuffleOff() = runBlocking {
        cmd("shuffle", kotlinx.serialization.json.buildJsonObject { put("mode", kotlinx.serialization.json.JsonPrimitive("off")) })
        cmd("repeat", kotlinx.serialization.json.buildJsonObject { put("value", kotlinx.serialization.json.JsonPrimitive("off")) })
    }

    private fun rig(f: Rig.() -> Unit) {
        assumeTrue("SONGS_TEST_URL not set", base.isNotEmpty())
        val r = Rig()
        try { r.f() } finally { r.stop() }
    }

    @Test fun theSongCarriesOnOnTheSpeaker() = rig {
        connect()
        assertEquals(Triple(songs[0].id, 12_000L, true), fake.loads.single())
        assertNull(onMain { local.track }, "the phone goes quiet")
        // the speaker opens the links without any login, and gets the song and its cover
        val bare = OkHttpClient()
        for (it in onMain { fake.items }) {
            bare.newCall(Request.Builder().url(it.url).header("Range", "bytes=0-9").build()).execute().use { r ->
                assertEquals(206, r.code); assertEquals(10, r.body!!.bytes().size)
            }
            it.cover?.let { c -> bare.newCall(Request.Builder().url(c).build()).execute().use { r -> assertEquals(200, r.code) } }
        }
        assertEquals(listOf(songs[0].id, songs[1].id), onMain { fake.items.map { it.track.id } }, "the next song waits on the speaker")
        // for everyone else the phone is still the one playing
        assertEquals(phone.ui.value.deviceId, server().active_device_id)
        assertTrue(server().is_playing)
    }

    @Test fun anotherDeviceControlsTheSpeaker() = rig {
        connect()
        onMain { other.togglePlay() }
        waitFor("paused") { fake.state == CastState.PAUSED && !out.playing }
        onMain { other.togglePlay() }
        waitFor("playing again") { fake.state == CastState.PLAYING && out.playing }
        onMain { other.playTracks(songs, 4) }
        waitFor("the song picked on the laptop") { fake.current?.track?.id == songs[4].id && fake.state == CastState.PLAYING }
        onMain { other.next() }
        waitFor("Next") { fake.current?.track?.id == songs[5].id }
        onMain { other.prev() }
        waitFor("Previous") { fake.current?.track?.id == songs[4].id && fake.state == CastState.PLAYING }
        waitFor("the laptop agrees") { other.ui.value.state?.let { it.track?.id == songs[4].id && it.is_playing } == true }
        onMain { other.seekTo(9_000) }
        waitFor("the seek") { fake.pos in 9_000L..10_500L }
        assertEquals(phone.ui.value.deviceId, server().active_device_id)
        assertNull(onMain { local.track })
    }

    @Test fun theNextSongStartsByItselfAndTheQueueIsFollowed() = rig {
        connect()
        onMain { fake.finishSong() }
        waitFor("the server moved on") { server().track?.id == songs[1].id }
        waitFor("the song after it is lined up") { fake.items.map { it.track.id } == listOf(songs[1].id, songs[2].id) }
        assertEquals(1, onMain { fake.loads.size }, "nothing is loaded again: no gap")
        // Play next on the laptop replaces what waits on the speaker
        onMain { other.addToQueue(listOf(songs[5]), true) }
        waitFor("the new next song") { fake.items.map { it.track.id } == listOf(songs[1].id, songs[5].id) }
        onMain { fake.finishSong() }
        waitFor("it plays") { server().track?.id == songs[5].id && fake.current?.track?.id == songs[5].id }
    }

    @Test fun aSongWithoutALinkedNextStillMovesOn() = rig {
        connect()
        onMain { fake.items = fake.items.take(1); fake.finishSong() }   // the link for the next song never came
        waitFor("the next song is sent") { fake.current?.track?.id == songs[1].id && fake.state == CastState.PLAYING }
        waitFor("the server moved on") { server().track?.id == songs[1].id }
    }

    @Test fun theQueueEnds() = rig {
        // off: the server adds similar songs when a queue runs out
        fun autoplay(on: Boolean) = runBlocking { api.patchSettings(mapOf("autoplay" to kotlinx.serialization.json.JsonPrimitive(on))) }
        autoplay(false)
        connect()
        onMain { phone.playTracks(songs, 5) }
        waitFor("the last song") { fake.current?.track?.id == songs[5].id && fake.items.size == 1 && fake.state == CastState.PLAYING }
        waitFor("the server too") { server().track?.id == songs[5].id }
        onMain { fake.finishSong() }
        waitFor("stopped everywhere") { !server().is_playing && !out.playing }
        onMain { phone.togglePlay() }
        waitFor("Play starts it again") { fake.state == CastState.PLAYING && server().is_playing }
        autoplay(true)
    }

    @Test fun theSpeakersOwnButtonsCount() = rig {
        connect()
        waitFor("settled") { out.playing }
        Thread.sleep(200)
        onMain { fake.pos = 15_000; fake.say(CastState.PAUSED) }          // a tap on the speaker
        waitFor("paused everywhere") { !server().is_playing && other.ui.value.state?.is_playing == false }
        onMain { fake.say(CastState.PLAYING) }
        waitFor("playing everywhere") { server().is_playing && other.ui.value.state?.is_playing == true }
        onMain { fake.say(CastState.IDLE, CastIdle.STOPPED) }              // "Hey Google, stop"
        waitFor("stopped everywhere") { !server().is_playing }
        val before = onMain { fake.loads.size }
        onMain { phone.togglePlay() }
        waitFor("Play sends it again") { fake.loads.size == before + 1 && fake.state == CastState.PLAYING }
    }

    @Test fun theSpeakerKeepsItsVolumeWhenItConnects() = rig {
        var shown = -1f
        onMain { cast.onVolume = { shown = it } }
        connect()
        onMain { out.setVolume(1f) }   // the phone's own volume was heard before the speaker's
        assertEquals(0.35f, shown, "the slider shows the speaker's volume")
        // from here the slider moves the speaker
        assertEquals(1f, onMain { fake.vol })
        onMain { cast.reset(); fake.vol = 0.2f; out.setVolume(0.9f) }
        assertEquals(0.2f, onMain { fake.vol }, "a phone at 90% doesn't make a new speaker shout")
    }

    @Test fun aLinkThatRanOutIsReplaced() = rig {
        connect()
        onMain { fake.pos = 21_000; }
        Thread.sleep(1_600)
        onMain { cast.onProgress(); fake.pos = 0; fake.say(CastState.IDLE, CastIdle.ERROR) }
        waitFor("it carries on where it was") { fake.loads.last() == Triple(songs[0].id, 21_000L, true) && fake.state == CastState.PLAYING }
        assertEquals(0, unreachable)
    }

    @Test fun aSpeakerThatCannotReachTheServerStopsAndSaysSo() = rig {
        onMain { fake.refuse = 100; cast.reset(); out.toCast() }
        waitFor("said once") { unreachable == 1 }
        waitFor("paused, not skipped") { !server().is_playing && server().track?.id == songs[0].id }
        assertFalse(onMain { out.playing })
        assertEquals(1, unreachable)
    }

    @Test fun aServerFromBeforeCastingStopsAndSaysSo() = rig {
        links = { throw ApiException(404, "not_found", "Not found.") }
        onMain { local.pos = 12_000; cast.reset(); out.toCast() }
        waitFor("said once") { unreachable == 1 }
        waitFor("paused, not skipped") { !server().is_playing && server().track?.id == songs[0].id }
        assertEquals(12_000L, onMain { out.position() })
        assertEquals(0, onMain { fake.loads.size })
    }

    @Test fun aWeakConnectionKeepsTheSongAndTheLastTapWins() = rig {
        var down = true
        links = { if (down) throw ApiException(0, "network", "down") else api.castLinks(it) }
        onMain { local.pos = 10_000; cast.reset(); out.toCast() }
        waitFor("it says so") { phone.ui.value.weak }
        onMain { cast.seek(20_000); cast.pause() }
        down = false
        waitFor("sent once it can be") { fake.loads.isNotEmpty() }
        assertEquals(Triple(songs[0].id, 20_000L, false), onMain { fake.loads.single() })
    }

    @Test fun losingTheSpeakerPausesOnThePhone() = rig {
        connect()
        onMain { fake.pos = 27_000 }
        Thread.sleep(1_600)
        onMain { out.toPhone() }
        assertEquals(songs[0].id, onMain { local.track?.id })
        assertEquals(27_000L, onMain { local.pos })
        assertFalse(onMain { local.playing }, "the phone doesn't start out loud")
        waitFor("paused everywhere") { !server().is_playing && other.ui.value.state?.is_playing == false }
        onMain { phone.togglePlay() }
        waitFor("Play plays here") { local.playing && server().is_playing }
    }

    @Test fun choosingThePhoneBringsTheMusicBackPlaying() = rig {
        connect()
        onMain { fake.pos = 18_000 }
        Thread.sleep(1_600)
        onMain { out.toPhone(); scope.launch { phone.resumeHere() } }   // what the Connect sheet does
        waitFor("it plays here") { local.playing && local.track?.id == songs[0].id && server().is_playing }
        assertTrue(onMain { local.pos } in 17_000L..21_000L, "from the same place, was ${local.pos}")
        Thread.sleep(1_000)
        assertTrue(onMain { local.playing }, "and keeps playing")
    }
}
