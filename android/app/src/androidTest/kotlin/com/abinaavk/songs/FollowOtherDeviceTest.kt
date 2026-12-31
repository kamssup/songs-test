package com.abinaavk.songs

import android.Manifest
import android.os.Build
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.UiDevice
import com.abinaavk.songs.core.MemoryStore
import com.abinaavk.songs.core.PersistentCookieJar
import com.abinaavk.songs.core.SongsApi
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith

/**
 * The phone plays with the screen off while another device of the same listener changes the song: ExoPlayer must play
 * the new one, and the music must stay on the phone. Same server and arguments as [SmokeTest].
 */
@RunWith(AndroidJUnit4::class)
class FollowOtherDeviceTest {
    @get:Rule val permissions: TestRule = if (Build.VERSION.SDK_INT >= 33) GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS) else TestRule { s, _ -> s }

    private val args = InstrumentationRegistry.getArguments()
    private val server = args.getString("songsServer") ?: "http://10.0.2.2:8765"
    private val password = args.getString("songsPassword") ?: "e2e-password-123"
    private val email = "remote@example.com"
    private val graph get() = ApplicationProvider.getApplicationContext<SongsApp>().graph
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private fun <T> onMain(f: () -> T): T {
        var out: Result<T>? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { out = runCatching(f) }
        return out!!.getOrThrow()
    }

    private fun waitFor(label: String, ms: Long = 15_000, what: () -> Boolean): Long {
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < ms) {
            if (runCatching { what() }.getOrDefault(false)) return System.currentTimeMillis() - t0
            Thread.sleep(50)
        }
        val now = onMain { "phone=${graph.player.engine.track?.title} exoPlaying=${graph.player.exo.isPlaying} pos=${graph.player.exo.currentPosition} active=${graph.player.ui.value.isActive}" }
        val s = runCatching { runBlocking { graph.api.playerState() } }.getOrNull()
        throw AssertionError("Timed out: $label. $now server=${s?.track?.title} playing=${s?.is_playing} active=${s?.active_device_id}")
    }

    private fun sounding(id: Long) = onMain { graph.player.engine.track?.id == id && graph.player.exo.isPlaying }

    @Test fun aSongChangedOnAnotherDevicePlaysHereWithTheScreenOff() {
        ActivityScenario.launch(MainActivity::class.java).use {
            if (onMain { graph.user.value } != null) { onMain { graph.signOut() }; waitFor("signed out") { onMain { graph.user.value } == null } }
            onMain { graph.setServer(server) }
            val user = runBlocking { graph.api.login(email, password) }!!
            onMain { graph.signedIn(user) }
            waitFor("player ready", 30_000) { onMain { graph.player.ui.value.ready && graph.player.ui.value.connected } }
            val songs = runBlocking { graph.api.tracks(limit = 6).items }
            onMain { graph.player.sync!!.playTracks(songs.take(3), 0) }
            waitFor("the phone plays", 30_000) { sounding(songs[0].id) && onMain { graph.player.ui.value.isActive } }
            val me = onMain { graph.player.ui.value.deviceId }

            device.pressHome()
            device.sleep()
            try {
                Thread.sleep(3_000)
                val web = SongsApi(server.toHttpUrl(), OkHttpClient.Builder().cookieJar(PersistentCookieJar(MemoryStore())).build())
                runBlocking { web.login(email, password) }
                val webId = runBlocking { web.registerDevice(null, "Chrome on Linux", "computer").device_id }

                // a song tapped on the website
                runBlocking {
                    web.command(webId, "play", buildJsonObject {
                        put("follow_active", JsonPrimitive(true)); put("index", JsonPrimitive(1))
                        put("track_ids", JsonArray(songs.drop(3).map { JsonPrimitive(it.id) }))
                    })
                }
                val took = waitFor("the tapped song plays on the phone") { sounding(songs[4].id) }
                android.util.Log.i("SongsTiming", "START-TIME app $took ms: song tapped on another device until it plays on this phone, screen off")
                assertEquals(me, runBlocking { web.playerState() }.active_device_id)

                // Next, then Previous, on the website
                runBlocking { web.command(webId, "next") }
                waitFor("Next is followed") { sounding(songs[5].id) }
                runBlocking { web.command(webId, "prev") }
                waitFor("Previous is followed") { sounding(songs[4].id) }

                // the song ends by itself, and someone goes straight back to it
                onMain { graph.player.exo.seekTo(graph.player.exo.duration - 1_500) }
                waitFor("the next song starts") { sounding(songs[5].id) }
                waitFor("the server knows") { runBlocking { web.playerState() }.track?.id == songs[5].id }
                runBlocking { web.command(webId, "prev") }
                waitFor("back to the song that ended", 3_000) { sounding(songs[4].id) }
                assertEquals(me, runBlocking { web.playerState() }.active_device_id)
            } finally {
                device.wakeUp()
                onMain { graph.player.sync?.pause() }
            }
        }
    }
}
