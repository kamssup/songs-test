package com.abinaavk.songs.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.abinaavk.songs.MainActivity
import com.abinaavk.songs.R
import com.abinaavk.songs.graph
import com.google.common.util.concurrent.MoreExecutors
import java.util.concurrent.Executors

/**
 * Keeps music playing in the background and shows the notification, lock screen and Bluetooth controls.
 * The player itself lives in [PlayerHolder] for the life of the app; this service only publishes it.
 */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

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
        session = MediaSession.Builder(this, holder.sessionPlayer)
            .setSessionActivity(open)
            .setBitmapLoader(bitmaps)
            .build()
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_stat_songs) })
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the app away while paused ends the service; while playing, music carries on.
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        running = false
        session?.release()
        session = null
        super.onDestroy()
    }

    companion object {
        /** Whether the media service is running: then it shows the notification and keeps playback alive by itself. */
        @Volatile var running = false
            private set
    }
}
