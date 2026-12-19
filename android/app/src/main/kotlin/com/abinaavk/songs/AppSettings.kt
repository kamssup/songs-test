package com.abinaavk.songs

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** This phone's own settings. Autoplay is also saved on the server (the website shares it). */
class AppSettings(private val store: PrefsStore) {
    data class Values(
        /** system, light or dark */
        val theme: String = "system",
        /** auto, high, normal or low ("auto" uses less data on mobile networks, like the website) */
        val quality: String = "auto",
        val autoplay: Boolean = true,
        /** Download songs only on Wi-Fi */
        val wifiOnlyDownloads: Boolean = false,
        val checkUpdates: Boolean = true,
    )

    private val _values = MutableStateFlow(load())
    val values: StateFlow<Values> = _values.asStateFlow()
    val current: Values get() = _values.value

    private fun load() = Values(
        theme = store.get("set.theme") ?: "system",
        quality = store.get("set.quality") ?: "auto",
        autoplay = store.get("set.autoplay") != "false",
        wifiOnlyDownloads = store.get("set.wifiOnly") == "true",
        checkUpdates = store.get("set.checkUpdates") != "false",
    )

    private fun update(key: String, value: String, f: (Values) -> Values) {
        store.put(key, value)
        _values.value = f(_values.value)
    }

    fun setTheme(v: String) = update("set.theme", v) { it.copy(theme = v) }
    fun setQuality(v: String) = update("set.quality", v) { it.copy(quality = v) }
    fun setAutoplay(v: Boolean) = update("set.autoplay", v.toString()) { it.copy(autoplay = v) }
    fun setWifiOnly(v: Boolean) = update("set.wifiOnly", v.toString()) { it.copy(wifiOnlyDownloads = v) }
    fun setCheckUpdates(v: Boolean) = update("set.checkUpdates", v.toString()) { it.copy(checkUpdates = v) }
}
