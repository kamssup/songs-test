package com.abinaavk.songs.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Records what the sync asks of the player, like ExoPlayer would. Called only on the sync thread. */
class FakeEngine : AudioEngine {
    override var track: Track? = null
    override var playing = false
    override var advancedAt = 0L
    var pos = 0L
    var vol = -1f
    var upcomingCalls = 0
    /** The song lined up after this one, picked when ExoPlayer would pick it (on load and on upcomingChanged). */
    var queuedNext: Upcoming? = null
    val loads = mutableListOf<Pair<Long, Boolean>>()
    lateinit var events: EngineEvents
    override fun position() = pos
    override fun load(track: Track, positionMs: Long, autoplay: Boolean) {
        this.track = track; pos = positionMs; playing = autoplay; loads.add(track.id to autoplay)
        queuedNext = events.peek()
    }
    override fun play() { playing = true }
    override fun pause() { playing = false }
    override fun seek(ms: Long) { pos = ms }
    override fun stop() { track = null; playing = false; pos = 0 }
    override fun setVolume(volume: Float) { vol = volume }
    override fun upcomingChanged() { upcomingCalls++; queuedNext = if (track == null) null else events.peek() }

    /** What ExoPlayer does when a song ends and the next one was preloaded. */
    fun finishSong() {
        val from = track ?: return
        val next = events.commit()
        if (next == null) { playing = false; events.onEnded(from); return }
        track = next.track; pos = 0; advancedAt = System.currentTimeMillis()
        events.onAdvance(from, next)
    }
}

/**
 * Runs the app's core against a real Songs server. CI starts one with scripts/e2e_server.py and sets SONGS_TEST_URL.
 * Skipped when SONGS_TEST_URL is empty.
 */
class LiveServerTest {
    private val base = System.getenv("SONGS_TEST_URL").orEmpty()
    private val password = System.getenv("SONGS_TEST_PASSWORD").orEmpty().ifEmpty { "e2e-password-123" }
    private val exec = Executors.newSingleThreadExecutor()
    private val main = exec.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + main)

    @Before fun need() = assumeTrue("SONGS_TEST_URL not set", base.isNotEmpty())

    @After fun done() { scope.cancel(); exec.shutdownNow() }

    private fun client(store: KeyValueStore = MemoryStore()) = OkHttpClient.Builder().cookieJar(PersistentCookieJar(store)).build()
    private fun api(store: KeyValueStore = MemoryStore()) = SongsApi(base.toHttpUrl(), client(store))

    private suspend fun signedIn(email: String): SongsApi = api().also { assertEquals(email, it.login(email, password)?.email) }

    private fun <T> onMain(block: suspend () -> T): T = runBlocking { withContext(main) { block() } }

    private fun waitFor(what: String, timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (onMain { cond() }) return
            Thread.sleep(50)
        }
        throw AssertionError("Timed out waiting for: $what")
    }

    @Test fun signInAndBrowse() = runBlocking<Unit> {
        val anon = api()
        val cfg = anon.config()
        assertTrue(cfg.api_version >= Compat.MIN_SERVER_API, "server api_version ${cfg.api_version}")
        assertEquals(Compat.Status.OK, Compat.check(cfg, 1))
        assertFailsWith<ApiException> { anon.home() }.also { assertEquals(401, it.status) }
        assertFailsWith<ApiException> { anon.login("admin@example.com", "wrong") }.also { assertEquals(401, it.status) }

        val a = signedIn("user@example.com")
        val me = a.me()
        assertEquals("user", me?.role)
        val home = a.home()
        assertTrue(home.shelves.isNotEmpty())
        val all = a.tracks(limit = 500)
        assertTrue(all.total >= 5)
        val albums = a.albums()
        val album = a.album(albums.items.first().id)
        assertTrue(album.tracks.isNotEmpty())
        val artist = a.artist(a.artists().items.first().id)
        assertTrue(artist.top_tracks.isNotEmpty())
        val genre = a.genres().first()
        assertTrue(a.genre(genre.name).items.isNotEmpty())
        assertTrue(a.search("a").songs.isNotEmpty())
        val withLyrics = all.items.first { it.has_lyrics }
        assertTrue(Lrc.parse(a.lyrics(withLyrics.id).lrc).isNotEmpty())
        assertNotNull(a.trackInfo(withLyrics.id))
        a.stats("all"); a.activity()
        home.shelves.firstOrNull { it.kind == "mixes" }?.cards()?.firstOrNull()?.let { assertTrue(a.mix(it.id).isNotEmpty()) }
    }

    @Test fun otherAppsWhileNavidromeIsOff() = runBlocking<Unit> {
        val a = signedIn("user@example.com")
        val o = a.otherApps()
        assertTrue(o.url.endsWith("/navidrome"), o.url)
        assertEquals(false, o.ready)
        assertNull(o.username)
        assertFailsWith<ApiException> { a.newOtherAppsPassword() }.also { assertEquals(409, it.status) }
    }

    @Test fun likesPlaylistsAndSettings() = runBlocking<Unit> {
        val a = signedIn("likes@example.com")
        val t = a.tracks(limit = 3).items
        a.like(t[0].id, true)
        assertTrue(a.likes().items.any { it.id == t[0].id })
        a.like(t[0].id, false)
        assertTrue(a.likes().items.none { it.id == t[0].id })

        val p = a.createPlaylist("Android test")
        a.addToPlaylist(p.id, t.map { it.id })
        var d = a.playlist(p.id)
        assertEquals(t.map { it.id }, d.tracks.map { it.id })
        a.movePlaylistEntry(p.id, d.tracks[2].entry_id!!, beforeId = d.tracks[0].entry_id, afterId = null)
        d = a.playlist(p.id)
        assertEquals(t[2].id, d.tracks[0].id)
        a.removeFromPlaylist(p.id, d.tracks[0].entry_id!!)
        assertEquals(2, a.playlist(p.id).tracks.size)
        a.renamePlaylist(p.id, "Renamed", null)
        assertTrue(a.playlists().any { it.name == "Renamed" })
        a.deletePlaylist(p.id)
        assertTrue(a.playlists().none { it.id == p.id })

        a.send("PUT", "api/settings", buildJsonObject { put("theme", JsonPrimitive("dark")) })
        a.patchSettings(mapOf("autoplay" to JsonPrimitive(false)))
        val s = a.settings()
        assertEquals("dark", s["theme"]?.jsonPrimitive?.content)
        assertEquals("false", s["autoplay"]?.jsonPrimitive?.content)
        a.patchSettings(mapOf("autoplay" to JsonPrimitive(true)))
    }

    @Test fun cookieSurvivesRestart() = runBlocking<Unit> {
        val store = MemoryStore()
        api(store).login("user@example.com", password)
        assertEquals("user@example.com", api(store).me()?.email)
        api(store).logout()
        assertFailsWith<ApiException> { api(store).me() }
    }

    @Test fun playAdvanceQueueAndRemoteControl() {
        val store = MemoryStore()
        val a = runBlocking { signedIn("remote@example.com") }
        val engine = FakeEngine()
        val sync = PlayerSync(a, engine, scope, store, { false }, "Test phone", "phone")
        engine.events = sync
        onMain { sync.start() }
        waitFor("ready") { sync.ui.value.ready && sync.ui.value.connected }
        val me = sync.ui.value.deviceId!!
        assertEquals(me, store.get(PlayerSync.KEY_ID))

        // start from a known state (earlier runs may have left shuffle or repeat on)
        onMain { runBlocking { sync.cmd("shuffle", buildJsonObject { put("value", JsonPrimitive(false)) }); sync.cmd("repeat", buildJsonObject { put("value", JsonPrimitive("off")) }) } }
        val album = runBlocking { a.album(a.albums().items.first { it.track_count >= 3 }.id) }
        onMain { sync.playContext(PlayContext("album", album.album.id.toString(), album.album.title), 0, album.tracks) }
        waitFor("first song loads") { engine.track?.id == album.tracks[0].id && engine.playing }
        // the song starts on the phone at once; the server's answer follows and makes this phone the active one
        waitFor("server answers") { sync.ui.value.isActive && sync.ui.value.state?.queue?.size == album.tracks.size }
        assertEquals(album.tracks[0].id, onMain { engine.track?.id })

        // Gapless move to the next song: the server must follow the device, not jump back.
        onMain { engine.finishSong() }
        waitFor("server follows the advance") { runBlocking { a.playerState() }.track?.id == album.tracks[1].id }
        Thread.sleep(600)
        assertEquals(album.tracks[1].id, onMain { engine.track?.id })
        assertEquals(1, onMain { engine.loads.size }, "no reload after a gapless advance")

        // Next on the phone starts the song here at once and lines up the one after it, not the song it just started.
        onMain { sync.next() }
        assertEquals(album.tracks[2].id, onMain { engine.track?.id })
        onMain { assertEquals(sync.peek()?.qid, engine.queuedNext?.qid, "the song lined up after Next") }
        waitFor("server follows Next") { runBlocking { a.playerState() }.track?.id == album.tracks[2].id }

        // Pause and resume
        onMain { sync.togglePlay() }
        waitFor("paused on server") { !runBlocking { a.playerState() }.is_playing }
        assertTrue(!onMain { engine.playing })
        onMain { sync.togglePlay() }
        waitFor("playing on server") { runBlocking { a.playerState() }.is_playing }

        // Queue: add, move, remove, then jump to a queued song
        val extra = runBlocking { a.tracks(limit = 100).items.first { t -> album.tracks.none { it.id == t.id } } }
        onMain { sync.addToQueue(listOf(extra), playNext = true) }
        waitFor("queued next") { sync.ui.value.state!!.queue.getOrNull(sync.ui.value.state!!.queue_index + 1)?.track?.id == extra.id }
        val qid = onMain { sync.ui.value.state!!.queue.last().qid }
        onMain { sync.removeFromQueue(qid) }
        waitFor("removed") { sync.ui.value.state!!.queue.none { it.qid == qid } }
        val target = onMain { sync.ui.value.state!!.queue.first { it.track.id == extra.id }.qid }
        onMain { sync.jumpTo(target) }
        waitFor("jumped") { engine.track?.id == extra.id }

        // A second device (the website) acts as a remote: the phone follows its commands.
        val web = runBlocking { signedIn("remote@example.com") }
        val webId = runBlocking { web.registerDevice(null, "Chrome on Windows", "computer").device_id }
        runBlocking { web.command(webId, "seek", buildJsonObject { put("position_ms", JsonPrimitive(20_000)) }) }
        waitFor("seek from the other device") { engine.pos in 19_000..23_000 }
        runBlocking { web.command(webId, "volume", buildJsonObject { put("value", JsonPrimitive(30)); put("target_device_id", JsonPrimitive(me)) }) }
        waitFor("volume from the other device") { engine.vol in 0.29f..0.31f }

        // Transfer away: the phone stops; transfer back: it plays again from the live position.
        onMain { sync.transferTo(webId) }
        waitFor("stopped after transfer") { engine.track == null && !sync.ui.value.isActive }
        runBlocking { withContext(main) { sync.resumeHere() } }
        waitFor("playing here again") { engine.track != null && engine.playing && sync.ui.value.isActive }

        // Shuffle and repeat reach the server
        onMain { sync.toggleShuffle(); sync.cycleRepeat() }
        waitFor("shuffle + repeat") { runBlocking { a.playerState() }.let { it.shuffle && it.repeat == "all" } }
        settled(sync, a)

        // Repeat One lines up the playing song again at once: the server's answer, already matching this phone's
        // state, can't do it, so the player would otherwise move on to the song it had lined up before.
        onMain {
            sync.cycleRepeat()
            assertEquals("one", sync.ui.value.state?.repeat)
            assertEquals(sync.ui.value.state?.queue?.get(sync.ui.value.state!!.queue_index)?.qid, engine.queuedNext?.qid, "Repeat One lines up this song")
        }
        waitFor("repeat one") { runBlocking { a.playerState() }.repeat == "one" }
        settled(sync, a)

        // The end of the queue with repeat off reports the end (and autoplay may add songs).
        onMain { sync.cycleRepeat() }
        waitFor("repeat off") { runBlocking { a.playerState() }.repeat == "off" }
        onMain { sync.stop() }
        assertNull(onMain { engine.track })
    }

    /** Waits until this phone has the server's newest state, so a late answer can't undo the next step. */
    private fun settled(sync: PlayerSync, a: SongsApi) {
        val v = runBlocking { a.playerState() }.version
        waitFor("phone has the server's state") { (sync.ui.value.state?.version ?: -1L) >= v }
    }

    @Test fun jamListenTogether() {
        val store = MemoryStore()
        val host = runBlocking { signedIn("admin@example.com") }
        val engine = FakeEngine()
        val sync = PlayerSync(host, engine, scope, store, { false }, "Host phone", "phone")
        engine.events = sync
        onMain { sync.start() }
        waitFor("ready") { sync.ui.value.ready && sync.ui.value.connected }
        runCatching { runBlocking { host.leaveJam() } }   // an earlier run may have left a Jam open
        val tracks = runBlocking { host.tracks(limit = 4).items }
        onMain { sync.playTracks(tracks, 0) }
        waitFor("host plays") { engine.track?.id == tracks[0].id }
        waitFor("the server has the song") { sync.ui.value.isActive && sync.ui.value.state?.track?.id == tracks[0].id }

        val started = onMain { sync.startJam() }
        assertTrue(started.active && started.you_are_host)
        assertNotNull(JamCode.normalize(started.code))
        assertEquals(started.code, sync.ui.value.jam?.code)
        waitFor("jam context") { sync.ui.value.state?.context?.type == "jam" }

        // A guest joins with the code typed in lower case; the host hears about it through the "jam" event.
        val guest = runBlocking { signedIn("likes@example.com") }
        val guestDevice = runBlocking { guest.registerDevice(null, "Guest laptop", "computer").device_id }
        runCatching { runBlocking { guest.leaveJam() } }
        assertEquals(422, assertFailsWith<ApiException> { runBlocking { guest.joinJam(guestDevice, "nope") } }.status)
        val joined = runBlocking { guest.joinJam(guestDevice, started.code.lowercase()) }
        assertTrue(joined.active && !joined.you_are_host && !joined.can_control)
        assertEquals(2, joined.members.size)
        waitFor("host sees the guest") { sync.ui.value.jam?.members?.size == 2 }
        assertEquals(tracks[0].id, runBlocking { guest.playerState() }.track?.id)

        // Guests can't pause or shuffle until the host lets everyone control playback; repeat is off during a Jam.
        assertEquals(403, assertFailsWith<ApiException> { runBlocking { guest.command(guestDevice, "pause") } }.status)
        assertEquals(403, assertFailsWith<ApiException> { runBlocking { guest.command(guestDevice, "shuffle", buildJsonObject { put("mode", JsonPrimitive("on")) }) } }.status)
        assertEquals(409, assertFailsWith<ApiException> { runBlocking { host.command(sync.ui.value.deviceId!!, "repeat", buildJsonObject { put("value", JsonPrimitive("all")) }) } }.status)
        // the host's shuffle is the Jam's
        assertEquals("on", runBlocking { host.command(sync.ui.value.deviceId!!, "shuffle", buildJsonObject { put("mode", JsonPrimitive("on")) }) }?.shuffleMode)
        onMain { sync.setJamControl(true) }
        assertTrue(runBlocking { guest.jam() }.can_control)

        runBlocking { guest.leaveJam() }
        waitFor("host sees the guest leave") { sync.ui.value.jam?.members?.size == 1 }
        assertFalse(onMain { sync.leaveJam() }.active)
        assertNull(sync.ui.value.jam)
        assertFalse(runBlocking { host.jam() }.active)

        // The waveform seek bar: 80 bars from 0 to 100, or none when the server has no ffmpeg.
        runBlocking { host.waveform(tracks[0].id) }?.let { bars ->
            assertEquals(80, bars.size)
            assertTrue(bars.all { it in 0..100 })
        }
        onMain { sync.stop() }
    }

    @Test fun offlineModePlaysDownloadedSongsOnly() {
        val store = MemoryStore()
        val a = runBlocking { signedIn("contrib@example.com") }
        val tracks = runBlocking { a.tracks(limit = 4).items }
        val downloaded = setOf(tracks[0].id, tracks[2].id)
        val engine = FakeEngine()
        // A server address that refuses connections: the sync falls back to local playback.
        val dead = SongsApi("http://127.0.0.1:9/".toHttpUrl(), client())
        val sync = PlayerSync(dead, engine, scope, store, { it in downloaded }, "Offline phone", "phone")
        engine.events = sync
        onMain { sync.start() }
        waitFor("local mode") { sync.ui.value.local && sync.ui.value.ready }
        onMain { sync.playTracks(tracks, 1) }
        waitFor("plays a downloaded song") { engine.track?.id == tracks[2].id }
        onMain { engine.finishSong() }
        waitFor("queue ends (only two saved)") { !engine.playing || engine.track?.id == tracks[0].id }
        onMain { sync.stop() }
    }

    @Test fun chunkedUploadIsForAdminsOnly() = runBlocking<Unit> {
        val fixtures = File(System.getenv("SONGS_TEST_FIXTURES").orEmpty())
        assumeTrue("SONGS_TEST_FIXTURES not set", fixtures.isDirectory)
        val file = fixtures.listFiles()!!.filter { it.extension == "mp3" }.maxByOrNull { it.length() }!!
        // a unique tail so the server's duplicate check doesn't refuse a file sent by an earlier run
        val bytes = file.readBytes() + ByteArray(256).also { java.util.Random().nextBytes(it) }
        val src = object : UploadSource {
            override val name = "android-upload.mp3"
            override val size = bytes.size.toLong()
            override val resumeKey = "android-upload|${bytes.size}"
            override fun open(offset: Long) = ByteArrayInputStream(bytes, offset.toInt(), bytes.size - offset.toInt())
        }
        val admin = signedIn("admin@example.com")
        val limits = admin.uploadLimits()
        assertTrue(limits.extensions.contains(".mp3"))
        val store = MemoryStore()
        var last = 0L
        val id = ChunkedUploader(admin, store).send(src, "api/admin/uploads", onProgress = { last = it })
        assertEquals(bytes.size.toLong(), last)
        val done = admin.finishAdminUpload(id)
        assertNotNull(done.job_id)
        val job = admin.job(done.job_id!!)
        assertTrue(job.state in setOf("queued", "running", "done"), job.state)

        // listeners can't upload songs any more (contributing was removed in 1.7.4)
        val user = signedIn("contrib@example.com")
        val refused = runCatching { ChunkedUploader(user, MemoryStore()).send(src) }.exceptionOrNull()
        assertNotNull(refused)
    }

    @Test fun aLateHeartbeatNeverUndoesANewerSeek() = runBlocking<Unit> {
        val a = signedIn("likes@example.com")
        val dev = a.registerDevice(null, "Seek phone", "phone").device_id
        val t = a.tracks(limit = 2).items
        val s0 = a.command(dev, "play", buildJsonObject {
            put("track_ids", JsonArray(t.map { JsonPrimitive(it.id) })); put("index", JsonPrimitive(0)); put("target_device_id", JsonPrimitive(dev))
        })!!
        val before = s0.control_id
        assertNotNull(before)
        val qid = JsonPrimitive(s0.queue[s0.queue_index].qid.toLong())
        // the server keeps positions within the song, and the test songs are short: work in parts of its length
        val dur = t[0].duration_ms
        assertTrue(dur >= 6_000, "test song too short: $dur ms")
        val seekTo = dur * 6 / 10
        val later = dur * 8 / 10
        val s1 = a.command(dev, "seek", buildJsonObject { put("position_ms", JsonPrimitive(seekTo)) })!!
        assertTrue(s1.control_id!! > before!!)
        // the heartbeat recorded at 1 s, before the seek, arrives after it
        a.heartbeat(dev, 1_000, true, t[0].id, qid, before)
        val kept = a.playerState().position_ms
        assertTrue(kept >= seekTo, "rolled back to $kept ms, seek was $seekTo ms")
        // one made after it counts
        a.heartbeat(dev, later, true, t[0].id, qid, s1.control_id)
        val moved = a.playerState().position_ms
        assertTrue(moved >= later, "at $moved ms, reported $later ms")
        a.command(dev, "pause")
    }

    /** Two devices of one listener, both running the app's real sync code against the server. */
    private inner class TwoDevices(email: String) {
        val a = runBlocking { signedIn(email) }
        val phoneEngine = FakeEngine()
        val phone = PlayerSync(a, phoneEngine, scope, MemoryStore(), { false }, "Phone", "phone").also { phoneEngine.events = it }
        val otherEngine = FakeEngine()
        val other = PlayerSync(runBlocking { signedIn(email) }, otherEngine, scope, MemoryStore(), { false }, "Tablet", "tablet").also { otherEngine.events = it }
        val songs = runBlocking { a.tracks(limit = 6).items }
        fun server() = runBlocking { a.playerState() }

        init {
            onMain { phone.start(); other.start() }
            waitFor("both ready") { phone.ui.value.ready && phone.ui.value.connected && other.ui.value.ready && other.ui.value.connected }
            onMain { runBlocking {
                phone.cmd("shuffle", buildJsonObject { put("mode", JsonPrimitive("off")) })
                phone.cmd("repeat", buildJsonObject { put("value", JsonPrimitive("off")) })
                phone.cmd("pause")
            } }
        }

        /** The phone plays songs[0] and both devices know it. */
        fun playOnPhone() {
            onMain { phone.playTracks(songs.take(3), 0) }
            waitFor("the phone plays") { phoneEngine.playing && phoneEngine.track?.id == songs[0].id && phone.isActive && phone.ui.value.state?.track?.id == songs[0].id }
            waitFor("the other device sees it") { other.ui.value.state?.let { it.track?.id == songs[0].id && it.is_playing && it.active_device_id == phone.ui.value.deviceId } == true }
        }

        fun stop() = onMain { runBlocking { phone.cmd("pause") }; phone.stop(); other.stop() }
    }

    @Test fun aSongPickedOnAnotherDevicePlaysOnThePhone() {
        val d = TwoDevices("remote@example.com")
        d.playOnPhone()
        // tapped in a list, on the device that isn't playing
        onMain { d.other.playTracks(d.songs, 4) }
        waitFor("the phone changes song") { d.phoneEngine.track?.id == d.songs[4].id && d.phoneEngine.playing }
        assertEquals(d.phone.ui.value.deviceId, d.server().active_device_id, "the music stays on the phone")
        assertNull(onMain { d.otherEngine.track }, "the other device stays silent")
        // Shuffle on the other device: the same
        onMain { d.other.shuffleTracks(d.songs) }
        waitFor("shuffled on the phone") { d.phone.ui.value.state?.shuffle == true && d.phoneEngine.track?.id == d.phone.ui.value.state?.track?.id }
        assertEquals(d.phone.ui.value.deviceId, d.server().active_device_id)
        assertNull(onMain { d.otherEngine.track })
        // Nothing playing any more: a tap plays where it is tapped
        onMain { runBlocking { d.phone.cmd("pause") } }
        waitFor("the pause is seen") { d.other.ui.value.state?.is_playing == false }
        onMain { d.other.playTracks(d.songs, 1) }
        waitFor("plays on the tapped device") { d.otherEngine.track?.id == d.songs[1].id && d.phoneEngine.track == null }
        onMain { runBlocking { d.other.cmd("pause") } }
        d.stop()
    }

    @Test fun previousOnAnotherDeviceRightAfterASongChangeReachesThePhone() {
        val d = TwoDevices("remote@example.com")
        d.playOnPhone()
        onMain { d.phoneEngine.finishSong() }     // songs[0] ends, the phone moves on to songs[1]
        waitFor("everyone is on the second song") { d.other.ui.value.state?.track?.id == d.songs[1].id }
        onMain { d.other.prev() }
        waitFor("the server goes back") { d.other.ui.value.state?.track?.id == d.songs[0].id }
        waitFor("the phone goes back too", 3_000) { d.phoneEngine.track?.id == d.songs[0].id && d.phoneEngine.playing }
        d.stop()
    }

    @Test fun thePhoneFollowsEverySkipFromAnotherDevice() {
        val d = TwoDevices("remote@example.com")
        d.playOnPhone()
        for (want in listOf(1, 2)) {
            onMain { d.other.next() }
            waitFor("song $want on the phone", 3_000) { d.phoneEngine.track?.id == d.songs[want].id && d.phoneEngine.playing }
        }
        onMain { d.other.prev() }
        waitFor("back to the second song", 3_000) { d.phoneEngine.track?.id == d.songs[1].id }
        d.stop()
    }

    @Test fun androidReleaseEndpoint() = runBlocking<Unit> {
        val a = signedIn("user@example.com")
        // The test server has no APK, so there is no release (and that's not an error).
        val rel = a.androidRelease()
        if (rel != null) assertTrue(rel.version_code > 0 && rel.sha256.length == 64)
    }
}
