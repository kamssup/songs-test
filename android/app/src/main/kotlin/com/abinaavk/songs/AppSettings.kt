package com.abinaavk.songs

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** This phone's own settings. Autoplay is also saved on the server (the website shares it). */
class AppSettings(private val store: PrefsStore) {
    data class Values(
        /** system, light or dark */
        val theme: String = "system",
        /** Streaming quality on Wi-Fi: high, normal or low */
        val wifiQuality: String = "high",
        /** Streaming quality on mobile data: high, normal or low. Low by default (since 1.7.16): about 20 MB an hour. */
        val cellQuality: String = "low",
        /** Quality of new downloads: high or normal */
        val downloadQuality: String = "high",
        val autoplay: Boolean = true,
        /** Download songs only on Wi-Fi (on by default since 1.7.16, like most music apps) */
        val wifiOnlyDownloads: Boolean = true,
        val checkUpdates: Boolean = true,
        /** Seconds to fade out the end and fade in the start of each song (0 = off) */
        val fadeSeconds: Int = 0,
        val skipSilence: Boolean = false,
        val monoAudio: Boolean = false,
        /** Lowest quality everywhere and smaller covers */
        val dataSaver: Boolean = false,
        /** Use only downloads, as if there were no connection */
        val offlineMode: Boolean = false,
        /** Plays aren't added to stats until this time (ms since epoch; 0 = off) */
        val privateUntil: Long = 0,
        val reduceMotion: Boolean = false,
        /** Space for saved covers, in MB */
        val coverCacheMb: Int = 200,
        /** Keep the screen on while the full player is open */
        val keepScreenOn: Boolean = false,
    ) {
        val privateSession: Boolean get() = privateUntil > System.currentTimeMillis()
    }

    private val _values = MutableStateFlow(load())
    val values: StateFlow<Values> = _values.asStateFlow()
    val current: Values get() = _values.value

    private fun load(): Values {
        // Before 1.2 there was one "quality" setting (auto, high, normal, low).
        val oldQuality = store.get("set.quality")?.takeIf { it in QUALITIES }
        return Values(
            theme = store.get("set.theme") ?: "system",
            wifiQuality = store.get("set.wifiQuality") ?: oldQuality ?: "high",
            // Mobile data defaults to Low: "normal" asked for the same 128 kbps copy as High, about 55 MB an hour.
            cellQuality = store.get("set.cellQuality") ?: oldQuality ?: "low",
            downloadQuality = store.get("set.downloadQuality") ?: "high",
            autoplay = store.get("set.autoplay") != "false",
            wifiOnlyDownloads = store.get("set.wifiOnly") != "false",
            checkUpdates = store.get("set.checkUpdates") != "false",
            fadeSeconds = store.get("set.fade")?.toIntOrNull()?.coerceIn(0, 12) ?: 0,
            skipSilence = store.get("set.skipSilence") == "true",
            monoAudio = store.get("set.mono") == "true",
            dataSaver = store.get("set.dataSaver") == "true",
            offlineMode = store.get("set.offline") == "true",
            privateUntil = store.get("set.privateUntil")?.toLongOrNull() ?: 0,
            reduceMotion = store.get("set.reduceMotion") == "true",
            coverCacheMb = store.get("set.coverCache")?.toIntOrNull()?.coerceIn(50, 2000) ?: 200,
            keepScreenOn = store.get("set.keepScreenOn") == "true",
        )
    }

    private fun update(key: String, value: String, f: (Values) -> Values) {
        store.put(key, value)
        _values.value = f(_values.value)
    }

    fun setTheme(v: String) = update("set.theme", v) { it.copy(theme = v) }
    fun setWifiQuality(v: String) = update("set.wifiQuality", v) { it.copy(wifiQuality = v) }
    fun setCellQuality(v: String) = update("set.cellQuality", v) { it.copy(cellQuality = v) }
    fun setDownloadQuality(v: String) = update("set.downloadQuality", v) { it.copy(downloadQuality = v) }
    fun setAutoplay(v: Boolean) = update("set.autoplay", v.toString()) { it.copy(autoplay = v) }
    fun setWifiOnly(v: Boolean) = update("set.wifiOnly", v.toString()) { it.copy(wifiOnlyDownloads = v) }
    fun setCheckUpdates(v: Boolean) = update("set.checkUpdates", v.toString()) { it.copy(checkUpdates = v) }
    fun setFadeSeconds(v: Int) { val s = v.coerceIn(0, 12); update("set.fade", s.toString()) { it.copy(fadeSeconds = s) } }
    fun setSkipSilence(v: Boolean) = update("set.skipSilence", v.toString()) { it.copy(skipSilence = v) }
    fun setMonoAudio(v: Boolean) = update("set.mono", v.toString()) { it.copy(monoAudio = v) }
    fun setDataSaver(v: Boolean) = update("set.dataSaver", v.toString()) { it.copy(dataSaver = v) }
    fun setOfflineMode(v: Boolean) = update("set.offline", v.toString()) { it.copy(offlineMode = v) }
    fun setPrivateSession(on: Boolean) {
        val until = if (on) System.currentTimeMillis() + PRIVATE_MS else 0L
        update("set.privateUntil", until.toString()) { it.copy(privateUntil = until) }
    }
    /** A private session's end time from the account (started or stopped on the website). */
    fun setPrivateUntil(until: Long) = update("set.privateUntil", until.toString()) { it.copy(privateUntil = until) }
    fun setReduceMotion(v: Boolean) = update("set.reduceMotion", v.toString()) { it.copy(reduceMotion = v) }
    fun setCoverCacheMb(v: Int) { val mb = v.coerceIn(50, 2000); update("set.coverCache", mb.toString()) { it.copy(coverCacheMb = mb) } }
    fun setKeepScreenOn(v: Boolean) = update("set.keepScreenOn", v.toString()) { it.copy(keepScreenOn = v) }

    companion object {
        val QUALITIES = listOf("high", "normal", "low")
        /** A private session ends by itself after six hours. */
        const val PRIVATE_MS = 6 * 60 * 60 * 1000L

        /** The saved cover space, read before the image loader starts (it can't change while the app runs). */
        fun coverCacheBytes(store: PrefsStore): Long = (store.get("set.coverCache")?.toIntOrNull()?.coerceIn(50, 2000) ?: 200) * 1024L * 1024L
    }
}
