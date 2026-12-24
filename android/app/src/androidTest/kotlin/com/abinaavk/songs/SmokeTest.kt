package com.abinaavk.songs

import android.Manifest
import android.os.Build
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.abinaavk.songs.core.JamCode
import com.abinaavk.songs.core.RecentSearches
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith

/**
 * Signs in to a test Songs server and plays music on a real Android system (CI: an emulator, with the server from
 * scripts/e2e_server.py on the host, reached at 10.0.2.2). Checks what the server and ExoPlayer say, not only the UI.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class SmokeTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val permissions: TestRule = if (Build.VERSION.SDK_INT >= 33) GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS) else TestRule { s, _ -> s }

    @get:Rule val rules: RuleChain = RuleChain.outerRule(permissions).around(compose)

    private val args = InstrumentationRegistry.getArguments()
    private val server = args.getString("songsServer") ?: "http://10.0.2.2:8765"
    private val password = args.getString("songsPassword") ?: "e2e-password-123"
    private val ctx: SongsApp get() = ApplicationProvider.getApplicationContext()
    private val graph get() = ctx.graph

    private fun <T> onMain(f: () -> T): T {
        var out: Result<T>? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { out = runCatching(f) }
        return out!!.getOrThrow()
    }

    /** Waits for [what]; on timeout fails with [label] and what the app, the player and the server looked like. */
    private fun waitFor(label: String, ms: Long = 20_000, what: () -> Boolean) {
        try {
            compose.waitUntil(ms) { runCatching { what() }.getOrDefault(false) }
        } catch (e: Throwable) {
            throw AssertionError("Timed out: $label. ${describe()}", e)
        }
    }

    private fun describe(): String = runCatching {
        val local = onMain {
            val ui = graph.player.ui.value
            val exo = graph.player.exo
            "user=${graph.user.value?.email} ready=${ui.ready} connected=${ui.connected} local=${ui.local} device=${ui.deviceId} " +
                "active=${ui.state?.active_device_id} track=${ui.state?.track?.title} serverPlaying=${ui.state?.is_playing} " +
                "engineTrack=${graph.player.engine.track?.title} exoState=${exo.playbackState} pwr=${exo.playWhenReady} " +
                "exoPlaying=${exo.isPlaying} exoError=${exo.playerError?.errorCodeName}:${exo.playerError?.cause} lastMessage=${graph.lastMessage}"
        }
        val server = runCatching { runBlocking { graph.api.playerState() }.let { "server: active=${it.active_device_id} playing=${it.is_playing} track=${it.track?.title}" } }
            .getOrElse { "server: $it" }
        val loginError = runCatching {
            compose.onAllNodesWithTag("login-error").fetchSemanticsNodes().joinToString { n ->
                n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.joinToString { it.text }
            }
        }.getOrDefault("")
        "$local; $server; loginError=$loginError"
    }.getOrElse { "(state unavailable: $it)" }

    private val device: UiDevice get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    /** Writes how long a step took to songs-shots/start-time.txt; CI prints it with the screenshots. */
    private fun timing(what: String, ms: Long) {
        device.executeShellCommand("mkdir -p /sdcard/Download/songs-shots")
        val line = "START-TIME app $ms ms: $what"
        val f = java.io.File("/sdcard/Download/songs-shots/start-time.txt")
        runCatching { f.appendText(line + "\n") }.onFailure { device.executeShellCommand("sh -c 'echo \"$line\" >> ${f.path}'") }
        android.util.Log.i("SongsTiming", line)
    }

    /** Saves a screenshot to /sdcard/Download/songs-shots (CI pulls them, to check the screens by eye). */
    private fun shot(name: String) {
        dismissSystemDialogs()
        compose.waitForIdle()
        Thread.sleep(700)   // let images and fades finish
        if (dismissSystemDialogs()) Thread.sleep(500)
        device.executeShellCommand("mkdir -p /sdcard/Download/songs-shots")
        device.executeShellCommand("screencap -p /sdcard/Download/songs-shots/$name.png")
    }

    /** A slow emulator sometimes shows "Pixel Launcher isn't responding"; it isn't our app, so wait it out. */
    private fun dismissSystemDialogs(): Boolean {
        var any = false
        repeat(3) {
            if (device.findObject(By.textContains("isn't responding")) == null) return any
            val wait = device.findObject(By.text("Wait")) ?: return any
            wait.click()
            any = true
            device.waitForIdle()
            Thread.sleep(300)
        }
        return any
    }

    @Test
    fun signInPlayBrowseDownloadAndKeepPlayingInBackground() {
        onMain { graph.settings.setTheme("dark") }
        dismissSystemDialogs()
        if (onMain { graph.user.value } != null) { onMain { graph.signOut() }; waitFor("signed out") { onMain { graph.user.value } == null } }

        // Sign in. The app has its server built in; the test points it at the test server instead.
        onMain { graph.setServer(server) }
        waitFor("sign-in screen", 20_000) {
            compose.onAllNodes(hasSetTextAction() and hasText("Email")).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithTag("use-email").fetchSemanticsNodes().isNotEmpty()
        }
        shot("01-login")
        // With Google sign-in on, email and password sit behind "Use email and password instead".
        if (compose.onAllNodesWithTag("use-email").fetchSemanticsNodes().isNotEmpty()) compose.onNodeWithTag("use-email").performClick()
        compose.waitUntilAtLeastOneExists(hasSetTextAction() and hasText("Email"), 10_000)
        compose.onNode(hasSetTextAction() and hasText("Email")).performTextInput("user@example.com")
        compose.onNode(hasSetTextAction() and hasText("Password")).performTextInput(password)
        // The keyboard's Done key signs in, the same as the button, which the keyboard may cover
        compose.onNode(hasSetTextAction() and hasText("Password")).performImeAction()
        waitFor("signed in", 30_000) { onMain { graph.user.value } != null }
        assertEquals("user@example.com", onMain { graph.user.value?.email })
        compose.waitUntilAtLeastOneExists(hasText("Liked Songs"), 30_000)
        waitFor("player ready") { onMain { graph.player.ui.value.ready && graph.player.ui.value.connected } }
        shot("02-home")

        // Play a song from Home: ExoPlayer plays it and the server says this phone is playing
        compose.onNodeWithTag("home-list").performScrollToNode(hasText("Slow Tide"))
        val tapAt = System.currentTimeMillis()
        compose.onAllNodesWithText("Slow Tide").onFirst().performClick()
        waitFor("first song plays", 30_000) { onMain { graph.player.exo.isPlaying } }
        timing("tap a song until it plays (first song, cold)", System.currentTimeMillis() - tapAt)
        val me = onMain { graph.player.ui.value.deviceId }
        // the song starts on the phone at once; the server catches up a moment later
        waitFor("server says this phone plays", 15_000) { runBlocking { graph.api.playerState() }.let { it.active_device_id == me && it.is_playing } }
        val st = runBlocking { graph.api.playerState() }
        assertEquals(describe(), me, st.active_device_id)
        assertTrue(st.is_playing)
        assertEquals("Slow Tide", st.track?.title)
        compose.onNodeWithTag("home-list").performScrollToIndex(0)
        shot("03-home-playing")

        // Open the full player and skip to the next song
        compose.onNodeWithTag("mini-player").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Close player"), 10_000)
        shot("04-player")
        val before = onMain { graph.player.engine.track?.id }
        val nextAt = System.currentTimeMillis()
        compose.onNode(hasContentDescription("Next") and hasAnyAncestor(hasTestTag("now-playing"))).performClick()
        waitFor("next song plays", 20_000) { onMain { graph.player.engine.track?.id } != before && onMain { graph.player.exo.isPlaying } }
        timing("tap Next until the next song plays", System.currentTimeMillis() - nextAt)

        // Pause and play again
        compose.onNode(hasContentDescription("Pause") and hasAnyAncestor(hasTestTag("now-playing"))).performClick()
        waitFor("paused here") { !onMain { graph.player.exo.playWhenReady } }
        waitFor("paused on the server") { !runBlocking { graph.api.playerState() }.is_playing }
        compose.onNode(hasContentDescription("Play") and hasAnyAncestor(hasTestTag("now-playing"))).performClick()
        waitFor("plays again", 20_000) { onMain { graph.player.exo.isPlaying } }

        // Forward 10 and back 10 seconds move the song's time, here and on the server (the songs are 40 seconds long).
        compose.onNodeWithTag("back-10").assertExists()
        val p0 = onMain { graph.player.sync!!.currentPosition() }
        compose.onNodeWithTag("forward-10").performClick()
        waitFor("forward 10 seconds", 10_000) { onMain { graph.player.sync!!.currentPosition() } >= p0 + 8_000 }
        waitFor("forward 10 seconds on the server", 10_000) {
            val st2 = runBlocking { graph.api.playerState() }
            com.abinaavk.songs.core.SyncMath.livePosition(st2, System.currentTimeMillis(), onMain { graph.player.ui.value.skewMs }) >= p0 + 7_000
        }
        val p1 = onMain { graph.player.sync!!.currentPosition() }
        compose.onNode(hasContentDescription("Back 10 seconds") and hasAnyAncestor(hasTestTag("now-playing"))).performClick()
        waitFor("back 10 seconds", 10_000) { onMain { graph.player.sync!!.currentPosition() } <= p1 - 7_000 }
        // The waveform seek bar, when the server has worked out the song's bars (it needs ffmpeg); else the plain bar.
        val playing = onMain { graph.player.ui.value.state?.track?.id }
        if (playing != null) runCatching { waitFor("waveform", 10_000) { onMain { graph.waveforms.cached(playing) } != null } }
        shot("04b-player-seek")

        // Devices sheet and the song menu
        compose.onNode(hasContentDescription("Devices") and hasAnyAncestor(hasTestTag("now-playing"))).performClick()
        compose.waitUntilAtLeastOneExists(hasText("Connect"), 10_000)
        shot("05-devices")
        pressBack()
        compose.waitForIdle()
        compose.onNodeWithTag("queue-btn").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Next up"), 10_000)
        shot("05b-queue")
        pressBack()
        compose.waitForIdle()

        // Jam: start one from the player, see its code and the pill, then leave. The music keeps playing.
        compose.onNodeWithTag("jam-btn").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("jam-start"), 10_000)
        shot("05c-jam-start")
        compose.onNodeWithTag("jam-start").performClick()
        waitFor("Jam started", 15_000) { onMain { graph.player.ui.value.jam }?.code?.length == JamCode.LENGTH }
        val code = onMain { graph.player.ui.value.jam!!.code }
        compose.waitUntilAtLeastOneExists(hasTestTag("jam-code") and hasText(JamCode.spaced(code)), 10_000)
        runBlocking { graph.api.jam() }.let { assertTrue("server has the Jam: $it", it.active && it.code == code && it.you_are_host) }
        shot("05d-jam")
        pressBack()
        compose.waitUntilAtLeastOneExists(hasTestTag("jam-pill"), 10_000)
        shot("05e-player-jam")
        compose.onNodeWithTag("jam-pill").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("jam-leave"), 10_000)
        compose.onNodeWithTag("jam-leave").performScrollTo().performClick()
        waitFor("left the Jam", 15_000) { onMain { graph.player.ui.value.jam } == null }
        assertTrue("server ended the Jam", !runBlocking { graph.api.jam() }.active)
        compose.waitForIdle()
        waitFor("still playing after the Jam", 20_000) { onMain { graph.player.exo.isPlaying } }
        compose.onNodeWithContentDescription("Close player").performClick()
        compose.waitForIdle()

        // Browse every tab
        compose.onNodeWithTag("tab-search").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Browse all"), 10_000)
        shot("06-search")
        // A submitted search shows under Recent searches once the box is cleared, and is saved to the account.
        compose.onNodeWithTag("search-field").performTextInput("Aurora")
        compose.onNodeWithTag("search-field").performImeAction()
        compose.waitUntilAtLeastOneExists(hasText("Aurora Drift"), 15_000)
        waitFor("search remembered") { onMain { graph.recentSearches.value.firstOrNull() } == "Aurora" }
        compose.onNodeWithContentDescription("Clear").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Recent searches"), 10_000)
        compose.waitUntilAtLeastOneExists(hasTestTag("recent-search") and hasText("Aurora"), 10_000)
        waitFor("recent search saved to the account", 15_000) {
            RecentSearches.fromJson(runBlocking { graph.api.settings() }[RecentSearches.KEY])?.firstOrNull() == "Aurora"
        }
        shot("06b-search-recent")
        compose.onNodeWithTag("tab-downloads").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("tab-library").performClick()
        compose.waitUntilAtLeastOneExists(hasText("All songs"), 20_000)
        shot("07-library")
        compose.onNodeWithTag("pill-Songs").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Aurora Drift"), 20_000)

        // Download a song from its menu; it ends up in Downloads
        compose.onNodeWithTag("tab-home").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("home-list"), 20_000)
        compose.onNodeWithTag("home-list").performScrollToIndex(0)
        compose.waitUntilAtLeastOneExists(hasText("Liked Songs"), 20_000)
        compose.onNodeWithTag("home-list").performScrollToNode(hasContentDescription("More for Aurora Drift"))
        compose.onAllNodesWithContentDescription("More for Aurora Drift").onFirst().performClick()
        compose.waitUntilAtLeastOneExists(hasText("Download"), 10_000)
        shot("08-song-menu")
        compose.onNodeWithText("Download").performClick()
        waitFor("download finishes", 60_000) { onMain { graph.downloads.songs.value.values.any { it.track.title == "Aurora Drift" && it.done } } }
        compose.onNodeWithTag("tab-downloads").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Aurora Drift"), 10_000)
        shot("09-downloads")

        // One tap on the heart beside a song likes it
        compose.onAllNodesWithContentDescription("Like Aurora Drift").onFirst().performClick()
        waitFor("liked on the server", 15_000) { runBlocking { graph.api.likes() }.items.any { it.title == "Aurora Drift" } }

        // Library > Liked Songs, then the Library tab goes back to Library itself
        compose.onNodeWithTag("tab-library").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("pill-Playlists"), 20_000)
        compose.onNodeWithTag("pill-Playlists").performClick()
        compose.onAllNodesWithText("Liked Songs").onFirst().performClick()
        compose.waitUntilAtLeastOneExists(hasText("Playlist", substring = true), 10_000)
        compose.waitUntilAtLeastOneExists(hasText("Aurora Drift"), 10_000)
        shot("10-liked")
        compose.onNodeWithTag("tab-library").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("pill-Albums"), 10_000)

        // Back (the system gesture) goes one page back inside the tab, then Home.
        compose.onAllNodesWithText("Liked Songs").onFirst().performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("back"), 10_000)
        pressBack()
        compose.waitUntilAtLeastOneExists(hasTestTag("pill-Albums"), 10_000)
        assertTrue("Back from Liked Songs opened from Library returns to Library", compose.onAllNodesWithTag("back").fetchSemanticsNodes().isEmpty())
        pressBack()
        compose.waitUntilAtLeastOneExists(hasTestTag("home-list"), 10_000)
        // A page opened from Home stays in Home: another tab opens at its first page, and Back from there goes Home.
        compose.onNodeWithTag("home-list").performScrollToIndex(0)
        compose.onAllNodesWithText("Liked Songs").onFirst().performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("back"), 10_000)
        compose.onNodeWithTag("tab-search").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Browse all"), 10_000)
        pressBack()
        compose.waitUntilAtLeastOneExists(hasTestTag("home-list"), 20_000)
        assertTrue("Back from Search goes Home", compose.onAllNodesWithTag("back").fetchSemanticsNodes().isEmpty())
        // Settings opened in Library: Back walks back through Settings into Library.
        compose.onNodeWithTag("tab-library").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("pill-Albums"), 10_000)
        compose.onNodeWithTag("avatar").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("drawer-settings"), 10_000)
        compose.onNodeWithTag("drawer-settings").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Playback"), 10_000)
        compose.onNodeWithText("Playback").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Fade between songs"), 10_000)
        pressBack()
        compose.waitUntilAtLeastOneExists(hasText("Data saving and offline"), 10_000)
        pressBack()
        compose.waitUntilAtLeastOneExists(hasTestTag("pill-Albums"), 10_000)
        // The drawer closes on Back without leaving the page.
        compose.onNodeWithTag("avatar").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("drawer-settings"), 10_000)
        pressBack()
        compose.waitForIdle()
        Thread.sleep(600)
        assertTrue("Back closed the drawer and stayed in Library", compose.onAllNodesWithTag("home-list").fetchSemanticsNodes().isEmpty())

        // Live sync: a like removed and a setting changed on the website show up in the app by themselves.
        val aurora = runBlocking { graph.api.likes() }.items.first { it.title == "Aurora Drift" }
        val mine = onMain { graph.api.deviceId }
        onMain { graph.api.deviceId = null }   // as if from the website
        try {
            runBlocking { graph.api.like(aurora.id, false) }
            runBlocking { graph.api.patchSettings(mapOf("crossfade" to kotlinx.serialization.json.JsonPrimitive(5))) }
        } finally { onMain { graph.api.deviceId = mine } }
        waitFor("unlike from the website reaches the app", 15_000) { onMain { graph.likes[aurora.id] } == false }
        waitFor("fade setting from the website reaches the app", 15_000) { onMain { graph.settings.current.fadeSeconds } == 5 }
        runBlocking { graph.api.like(aurora.id, true) }
        onMain { graph.likes[aurora.id] = true }

        // The profile drawer, Settings and two of its pages
        compose.onNodeWithTag("avatar").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("drawer-settings"), 10_000)
        shot("11-drawer")
        compose.onNodeWithTag("drawer-settings").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Data saving and offline"), 10_000)
        shot("12-settings")
        compose.onNodeWithText("Playback").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Fade between songs"), 10_000)
        shot("13-playback")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Data saving and offline"), 10_000)
        compose.onNodeWithText("Data saving and offline").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Storage"), 10_000)
        Thread.sleep(800)
        shot("14-storage")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Other music apps"), 10_000)
        compose.onNodeWithText("Other music apps").performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasText("Sign in with"), 10_000)
        Thread.sleep(500)
        shot("15-other-apps")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()

        // Leave the app: music keeps playing, with a media session for the lock screen and Bluetooth
        device.pressHome()
        Thread.sleep(6_000)
        assertTrue("still playing in the background. ${describe()}", onMain { graph.player.exo.isPlaying })
        val sessions = device.executeShellCommand("dumpsys media_session")
        assertTrue("media session published", sessions.contains(ApplicationProvider.getApplicationContext<SongsApp>().packageName))
        assertTrue(runBlocking { graph.api.playerState() }.is_playing)
        // Still a foreground service, so Android keeps the notification up and doesn't close Songs
        val services = device.executeShellCommand("dumpsys activity services ${ctx.packageName}/com.abinaavk.songs.playback.PlaybackService")
        assertTrue("media service runs in the foreground", services.contains("isForeground=true"))

        // The notification's heart (what the lock screen and the notification show): it likes the song playing
        val token = androidx.media3.session.SessionToken(ctx, android.content.ComponentName(ctx, com.abinaavk.songs.playback.PlaybackService::class.java))
        val future = androidx.media3.session.MediaController.Builder(ctx, token).buildAsync()
        val controller = future.get(15, java.util.concurrent.TimeUnit.SECONDS)
        try {
            val playing = onMain { graph.player.engine.track }!!
            fun heart() = onMain { controller.mediaButtonPreferences.firstOrNull { it.sessionCommand?.customAction?.startsWith("songs.") == true } }
            waitFor("heart in the notification", 10_000) { heart() != null }
            val wasLiked = onMain { graph.isLiked(playing) }
            assertEquals(if (wasLiked) "songs.unlike" else "songs.like", heart()!!.sessionCommand!!.customAction)
            heart()!!.sessionCommand!!.let { cmd -> onMain { controller.sendCustomCommand(cmd, android.os.Bundle.EMPTY) } }.get(10, java.util.concurrent.TimeUnit.SECONDS)
            waitFor("heart in the notification likes the song on the server", 15_000) {
                runBlocking { graph.api.likes() }.items.any { it.id == playing.id } == !wasLiked
            }
            waitFor("notification heart redrawn", 10_000) { heart()?.sessionCommand?.customAction == if (wasLiked) "songs.like" else "songs.unlike" }
            // and back, so the server is as it was
            heart()!!.sessionCommand!!.let { cmd -> onMain { controller.sendCustomCommand(cmd, android.os.Bundle.EMPTY) } }.get(10, java.util.concurrent.TimeUnit.SECONDS)
            waitFor("heart tapped again undoes it", 15_000) { runBlocking { graph.api.likes() }.items.any { it.id == playing.id } == wasLiked }
        } finally {
            onMain { androidx.media3.session.MediaController.releaseFuture(future) }
        }
    }

    /** System Back once the screen has settled: a Back pressed while a page is still sliding in can be dropped. */
    private fun pressBack() {
        compose.waitForIdle()
        device.waitForIdle()
        device.pressBack()
        compose.waitForIdle()
    }
}
