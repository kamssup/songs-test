package com.abinaavk.songs.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.abinaavk.songs.MainActivity
import com.abinaavk.songs.R
import com.abinaavk.songs.core.Track
import com.abinaavk.songs.graph
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

/**
 * Keeps music playing in the background and shows the notification, lock screen and Bluetooth controls.
 * The player itself lives in [PlayerHolder] for the life of the app; this service only publishes it.
 * The notification also has a heart that likes or unlikes the song playing.
 */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private var heartJob: Job? = null
    private var playerJob: Job? = null
    private var watched: Player? = null
    /** The song in the notification, so the heart follows it. */
    private val trackId = MutableStateFlow<Long?>(null)
    private val songWatch = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { trackId.value = currentTrack()?.id }
        override fun onTimelineChanged(timeline: Timeline, reason: Int) { trackId.value = currentTrack()?.id }
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        val holder = graph.player
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(MainActivity.EXTRA_OPEN_PLAYER, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // Covers need the login cookie, so the notification loads them through the app's HTTP client.
        val bitmaps = CacheBitmapLoader(
            DataSourceBitmapLoader(MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor()), OkHttpDataSource.Factory(graph.http))
        )
        session = MediaSession.Builder(this, holder.sessionPlayer.value)
            .setSessionActivity(open)
            .setBitmapLoader(bitmaps)
            .setCallback(Callback())
            .setMediaButtonPreferences(heartButton())
            .build()
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_stat_songs) })
        // the speaker's player while casting, the phone's otherwise
        playerJob = graph.scope.launch {
            holder.sessionPlayer.collect { p ->
                watched?.removeListener(songWatch)
                watched = p
                p.addListener(songWatch)
                session?.player = p
                trackId.value = currentTrack()?.id
            }
        }
        // a new song, or a like from the app, the website or another device: redraw the heart
        heartJob = graph.scope.launch {
            combine(trackId, graph.likeVersion) { id, _ -> id }.collect { session?.setMediaButtonPreferences(heartButton()) }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** The song this phone is playing (the notification shows it), if any. */
    private fun currentTrack(): Track? = (graph.player.sessionPlayer.value.currentMediaItem?.localConfiguration?.tag as? Entry)?.track

    private fun heartButton(): List<CommandButton> {
        val t = currentTrack() ?: return emptyList()
        val liked = graph.isLiked(t)
        return listOf(
            CommandButton.Builder(if (liked) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
                .setDisplayName(if (liked) "Remove from Liked Songs" else "Add to Liked Songs")
                .setSessionCommand(if (liked) UNLIKE else LIKE)
                .build()
        )
    }

    private inner class Callback : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
            MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(LIKE).add(UNLIKE).build())
                .setMediaButtonPreferences(heartButton())
                .build()

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle,
        ): ListenableFuture<SessionResult> {
            val t = currentTrack()
            val action = customCommand.customAction
            if (t != null && (action == ACTION_LIKE || action == ACTION_UNLIKE)) {
                // the button says what it does, so a double tap can't flip the like back
                graph.like(t, action == ACTION_LIKE, quiet = true)
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the app away while paused ends the service; while playing (or waiting for a weak connection),
        // music carries on.
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        running = false
        heartJob?.cancel()
        heartJob = null
        playerJob?.cancel()
        watched?.removeListener(songWatch)
        watched = null
        session?.release()
        session = null
        super.onDestroy()
    }

    companion object {
        /** Whether the media service is running: then it shows the notification and keeps playback alive by itself. */
        @Volatile var running = false
            private set

        private const val ACTION_LIKE = "songs.like"
        private const val ACTION_UNLIKE = "songs.unlike"
        private val LIKE = SessionCommand(ACTION_LIKE, Bundle.EMPTY)
        private val UNLIKE = SessionCommand(ACTION_UNLIKE, Bundle.EMPTY)
    }
}
