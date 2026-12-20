package com.abinaavk.songs

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.core.content.getSystemService
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.abinaavk.songs.core.KeyValueStore

class SongsApp : Application(), ImageLoaderFactory {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        graph = AppGraph(this)
        val nm = getSystemService<NotificationManager>()
        if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL_TRANSFERS, "Downloads", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CHANNEL_UPDATES, "App updates", NotificationManager.IMPORTANCE_DEFAULT))
            nm.createNotificationChannel(NotificationChannel(CHANNEL_PLAYBACK, "Playing from another device", NotificationManager.IMPORTANCE_HIGH))
        }
    }

    /** Covers load through the same HTTP client as the API, so they work with the login cookie. */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient { graph.http }
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.15).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("covers")).maxSizeBytes(AppSettings.coverCacheBytes(graph.prefs)).build() }
        .respectCacheHeaders(false)
        .crossfade(true)
        .build()

    companion object {
        const val CHANNEL_TRANSFERS = "transfers"
        const val CHANNEL_UPDATES = "updates"
        const val CHANNEL_PLAYBACK = "remote_play"
        lateinit var instance: SongsApp
            private set
    }
}

val Context.graph: AppGraph get() = (applicationContext as SongsApp).graph

/** Small strings in private SharedPreferences (never backed up; see data_extraction_rules.xml). */
class PrefsStore(private val prefs: SharedPreferences) : KeyValueStore {
    override fun get(key: String): String? = prefs.getString(key, null)
    override fun put(key: String, value: String?) {
        prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }
}
