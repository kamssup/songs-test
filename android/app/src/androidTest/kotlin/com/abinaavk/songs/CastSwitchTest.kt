package com.abinaavk.songs

import android.Manifest
import android.content.ComponentName
import android.os.Build
import androidx.media3.common.DeviceInfo
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.abinaavk.songs.playback.PlaybackService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

/**
 * The sound moves to a speaker and back. The emulator has no Google Play services, so no real speaker: this checks
 * that the app runs without them, and what the notification and lock screen (a media controller) see. What a speaker
 * does is in CastTest (core). Same server and arguments as [SmokeTest].
 */
@RunWith(AndroidJUnit4::class)
class CastSwitchTest {
    @get:Rule val permissions: TestRule = if (Build.VERSION.SDK_INT >= 33) GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS) else TestRule { s, _ -> s }

    private val args = InstrumentationRegistry.getArguments()
    private val server = args.getString("songsServer") ?: "http://10.0.2.2:8765"
    private val password = args.getString("songsPassword") ?: "e2e-password-123"
    private val app = ApplicationProvider.getApplicationContext<SongsApp>()
    private val graph get() = app.graph

    private fun <T> onMain(f: () -> T): T {
        var out: Result<T>? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { out = runCatching(f) }
        return out!!.getOrThrow()
    }

    private fun waitFor(label: String, ms: Long = 15_000, what: () -> Boolean) {
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < ms) {
            if (runCatching { what() }.getOrDefault(false)) return
            Thread.sleep(50)
        }
        throw AssertionError("Timed out: $label. " + onMain { "casting=${graph.player.output.casting} playing=${graph.player.output.playing} exo=${graph.player.exo.isPlaying} pos=${graph.player.output.position()}" })
    }

    @Test fun theControlsFollowTheSoundToASpeakerAndBack() {
        ActivityScenario.launch(MainActivity::class.java).use {
            if (onMain { graph.user.value } != null) { onMain { graph.signOut() }; waitFor("signed out") { onMain { graph.user.value } == null } }
            onMain { graph.setServer(server) }
            val user = runBlocking { graph.api.login("cast@example.com", password) }!!
            onMain { graph.signedIn(user) }
            waitFor("player ready", 30_000) { onMain { graph.player.ui.value.ready && graph.player.ui.value.connected } }
            // looking for speakers on a phone that can't: no crash, none offered
            onMain { graph.player.cast.look(true) }
            Thread.sleep(1_000)
            onMain { graph.player.cast.look(false) }
            assertEquals(emptyList<Any>(), graph.player.cast.ui.value.speakers)

            val songs = runBlocking { graph.api.tracks(limit = 3).items }
            onMain { graph.player.sync!!.playTracks(songs, 0) }
            waitFor("the phone plays", 30_000) { onMain { graph.player.exo.isPlaying && graph.player.exo.currentPosition > 500 } }
            val controller = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync().get(15, TimeUnit.SECONDS)
            waitFor("the controls show the phone") { onMain { controller.deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_LOCAL && controller.isPlaying } }

            onMain { graph.player.cast.engine.reset(); graph.player.cast.onSwitch(true) }
            waitFor("the phone is silent") { onMain { !graph.player.exo.isPlaying && graph.player.exo.mediaItemCount == 0 } }
            waitFor("the controls show the speaker") { onMain { controller.deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE } }
            assertEquals(songs[0].title, onMain { controller.mediaMetadata.title.toString() })
            assertEquals(true, onMain { controller.playWhenReady })
            onMain { controller.pause() }
            waitFor("Pause on the lock screen pauses the speaker") { onMain { !graph.player.output.playing } && !runBlocking { graph.api.playerState() }.is_playing }
            onMain { controller.play() }
            waitFor("and Play plays it") { onMain { graph.player.output.playing } && runBlocking { graph.api.playerState() }.is_playing }
            onMain { controller.seekToNext() }
            waitFor("and Next is the next song") { onMain { controller.mediaMetadata.title.toString() } == songs[1].title }

            onMain { graph.player.cast.onSwitch(false) }
            waitFor("the controls show the phone again") { onMain { controller.deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_LOCAL } }
            Thread.sleep(1_500)
            assertFalse("the phone doesn't start by itself", onMain { graph.player.exo.isPlaying })
            onMain { controller.play() }
            waitFor("Play goes on here") { onMain { graph.player.exo.isPlaying && graph.player.engine.track?.id == songs[1].id } }
            onMain { graph.player.sync?.pause(); controller.release() }
        }
    }
}
