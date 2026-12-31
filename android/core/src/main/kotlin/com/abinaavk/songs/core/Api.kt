package com.abinaavk.songs.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** An error from the server ([status] > 0) or the network ([status] == 0). [message] is safe to show to a person. */
class ApiException(
    val status: Int,
    val code: String,
    override val message: String,
    val body: ApiErrorBody? = null,
) : IOException(message) {
    val isNetwork: Boolean get() = status == 0
    val isAuth: Boolean get() = status == 401
    /** Not an answer to the request itself: too many at once, a timeout or a fault on the server. Worth trying again. */
    val isPassing: Boolean get() = status == 408 || status == 429 || status >= 500
}

/** Where the app keeps small strings (the session cookie). Android backs it with private SharedPreferences. */
interface KeyValueStore {
    fun get(key: String): String?
    fun put(key: String, value: String?)
}

class MemoryStore : KeyValueStore {
    private val m = HashMap<String, String>()
    @Synchronized override fun get(key: String) = m[key]
    @Synchronized override fun put(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value }
}

/**
 * Keeps the server's cookies (the `gs_session` login cookie) across app restarts. Cookies are stored per host and
 * sent back only to that host, as a browser would.
 */
class PersistentCookieJar(private val store: KeyValueStore) : CookieJar {
    private val key = "cookies.v1"

    @Synchronized
    private fun all(): MutableList<Cookie> {
        val raw = store.get(key) ?: return mutableListOf()
        return raw.lines().mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) return@mapNotNull null
            val url = line.substring(0, tab).toHttpUrlOrNull() ?: return@mapNotNull null
            Cookie.parse(url, line.substring(tab + 1))
        }.toMutableList()
    }

    @Synchronized
    private fun write(list: List<Cookie>) {
        val now = System.currentTimeMillis()
        val keep = list.filter { it.persistent.not() || it.expiresAt > now }
        store.put(key, if (keep.isEmpty()) null else keep.joinToString("\n") { "https://${it.domain}/\t$it" })
    }

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val list = all()
        for (c in cookies) {
            list.removeAll { it.name == c.name && it.domain == c.domain && it.path == c.path }
            if (c.expiresAt > System.currentTimeMillis()) list.add(c)
        }
        write(list)
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        return all().filter { it.expiresAt > now && it.matches(url) }
    }

    @Synchronized
    fun clear() = store.put(key, null)

    @Synchronized
    fun hasSession(host: String): Boolean = all().any { it.name == "gs_session" && it.domain.equals(host, true) }
}

/** Turns what a person types ("songs.example.com", "http://10.0.0.5:8004/") into the server's base URL. */
fun normalizeServerUrl(input: String): HttpUrl? {
    var s = input.trim()
    if (s.isEmpty()) return null
    if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) s = "https://$s"
    val u = s.toHttpUrlOrNull() ?: return null
    if (u.host.isBlank()) return null
    val path = u.encodedPath.trimEnd('/')
    return u.newBuilder().encodedPath(if (path.isEmpty()) "/" else "$path/").query(null).fragment(null).build()
}

suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }
        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) cont.resume(response) else response.close()
        }
    })
}

/**
 * The Songs HTTP API. Browser-style writes need the `X-Request: GaiaSongs` header (the server's CSRF guard);
 * the session cookie comes from the [PersistentCookieJar] in [client].
 */
class SongsApi(val base: HttpUrl, val client: OkHttpClient) {
    /** This device's player id, sent with writes so the live-sync event can say which device made a change. */
    @Volatile var deviceId: String? = null

    /** Library reads kept on the phone (see [ResponseCache]); set by the app for the signed-in account. */
    @Volatile var cache: ResponseCache? = null

    /** Library changes made on this phone and not on the server yet; every library read shows them (offline first). */
    @Volatile var outbox: Outbox? = null

    /** Whether the last read came from the phone's copy because the server couldn't be reached. */
    @Volatile var lastReadOffline: Boolean = false

    private fun cacheable(method: String, path: String): Boolean {
        if (method != "GET") return false
        val p = path.removePrefix("/")
        return !(p.startsWith("api/player") || p.startsWith("api/realtime") || p.startsWith("api/devices") ||
            p.startsWith("api/jam") || p.startsWith("api/app/") || p.startsWith("api/admin") || p.contains("/stream"))
    }

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    fun url(path: String): HttpUrl {
        val p = path.removePrefix("/")
        return requireNotNull((base.toString() + p).toHttpUrlOrNull()) { "Bad path $path" }
    }

    fun streamUrl(trackId: Long, quality: String, format: String? = null, version: String? = null): String =
        url("api/tracks/$trackId/stream?quality=${enc(quality)}" + (format?.let { "&format=${enc(it)}" } ?: "") +
            (version?.let { "&v=${enc(it)}" } ?: "")).toString()
    fun coverUrl(id: Long?, size: Int = 300): String? = id?.let { url("api/covers/$it?size=$size").toString() }

    // ------------------------------------------------------------------ plumbing
    /** Network and body reads run on [Dispatchers.IO]: Android stops any app that reads a socket on the main thread. */
    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        try { block() } catch (e: IOException) {
            if (e is ApiException) throw e
            throw ApiException(0, "network", "Can't reach the server. Check your connection.")
        }
    }

    private suspend fun raw(method: String, path: String, body: RequestBody? = null): Response = io { rawIo(method, path, body) }

    private suspend fun rawIo(method: String, path: String, body: RequestBody?): Response {
        val b = Request.Builder().url(url(path)).header("Accept", "application/json")
        if (method != "GET") {
            b.header("X-Request", "GaiaSongs")
            deviceId?.let { b.header("X-Device-Id", it) }
        }
        b.method(method, body ?: if (method == "GET" || method == "DELETE") null else ByteArray(0).toRequestBody(null))
        val res = try {
            client.newCall(b.build()).await()
        } catch (e: IOException) {
            if (e is ApiException) throw e
            throw ApiException(0, "network", "Can't reach the server. Check your connection.")
        }
        if (!res.isSuccessful) {
            val text = runCatching { res.body?.string() }.getOrNull().orEmpty()
            res.close()
            val err = runCatching { SongsJson.decodeFromString(ApiErrorBody.serializer(), text) }.getOrNull()
            // A stopped or restarting server is answered for by the proxy in front of it (nginx 502 to 504, Cloudflare
            // 520 to 530), without the server's own error message: that is no connection, like on the website.
            if (err?.error == null && (res.code in 502..504 || res.code in 520..530)) throw ApiException(0, "network", "The server can't be reached right now.")
            throw ApiException(res.code, err?.error ?: "http_${res.code}", err?.message ?: defaultMessage(res.code), err)
        }
        return res
    }

    private fun defaultMessage(code: Int) = when (code) {
        401 -> "You were signed out. Sign in again."
        403 -> "You don't have permission to do that."
        404 -> "That wasn't found on the server."
        413 -> "That's too large for the server."
        429 -> "Too many tries. Wait a moment and try again."
        in 500..599 -> "The server had a problem. Try again in a moment."
        else -> "Something went wrong (HTTP $code)."
    }

    suspend fun <T> call(method: String, path0: String, ser: KSerializer<T>, body: JsonElement? = null): T {
        val box = outbox
        val path = box?.rewrite(path0) ?: path0
        val rb = body?.let { SongsJson.encodeToString(JsonElement.serializer(), it).toRequestBody(jsonType) }
        val c = cache?.takeIf { cacheable(method, path) }
        if (method == "GET" && box != null) {
            // a playlist made on this phone and not on the server yet: only the phone can answer
            box.answer(path)?.let { return SongsJson.decodeFromString(ser, it) }
        }
        if (kotlin.coroutines.coroutineContext[CacheOnly] != null) {
            val saved = c?.let { withContext(Dispatchers.IO) { it.get(path) } } ?: throw ApiException(0, "not_saved", "Not saved on this phone.")
            return SongsJson.decodeFromString(ser, box?.overlay(path, saved) ?: saved)
        }
        val (code, text) = try {
            io { rawIo(method, path, rb).use { res -> res.code to res.body?.string().orEmpty() } }.also { lastReadOffline = false }
        } catch (e: ApiException) {
            // no connection: answer from the phone's copy when there is one
            val saved = if (c != null && e.isNetwork) withContext(Dispatchers.IO) { c.get(path) } else null
            if (saved == null) throw e
            lastReadOffline = true
            200 to saved
        }
        if (c != null && code == 200 && !lastReadOffline && text.isNotBlank()) withContext(Dispatchers.IO) { c.put(path, text) }
        // the changes still waiting to reach the server, on top of its answer (or of the saved one)
        val shown = if (method == "GET" && box != null && text.isNotBlank()) box.overlay(path, text) else text
        return try {
            SongsJson.decodeFromString(ser, shown.ifBlank { "{}" })
        } catch (e: Exception) {
            throw ApiException(code, "bad_response", "The server sent something this app doesn't understand. Is it a Songs server?")
        }
    }

    suspend fun send(method: String, path: String, body: JsonElement? = null) {
        val rb = body?.let { SongsJson.encodeToString(JsonElement.serializer(), it).toRequestBody(jsonType) }
        io { rawIo(method, path, rb).close() }
    }

    suspend fun get(path: String): JsonElement = call("GET", path, JsonElement.serializer())

    // ------------------------------------------------------------------ auth
    suspend fun config() = call("GET", "api/auth/config", AuthConfig.serializer())
    suspend fun me(): User? = call("GET", "api/me", MeResponse.serializer()).user
    suspend fun login(email: String, password: String): User? =
        call("POST", "api/auth/login", MeResponse.serializer(), buildJsonObject { put("email", email); put("password", password) }).user
    suspend fun register(email: String, password: String, displayName: String, invite: String?): User? =
        call("POST", "api/auth/register", MeResponse.serializer(), buildJsonObject {
            put("email", email); put("password", password); put("display_name", displayName)
            if (!invite.isNullOrBlank()) put("invite", invite)
        }).user
    suspend fun logout() = send("POST", "api/auth/logout")
    suspend fun requestReset(email: String) = send("POST", "api/auth/reset/request", buildJsonObject { put("email", email) })
    /** Finishes "Continue with Google": swaps the one-time code from the browser for a session on this device. */
    suspend fun appLoginExchange(code: String, verifier: String, deviceName: String): User? =
        call("POST", "api/auth/app/exchange", MeResponse.serializer(), buildJsonObject {
            put("code", code); put("verifier", verifier); put("device_name", deviceName)
        }).user
    suspend fun sessions() = call("GET", "api/me/sessions", ListSerializer(Session.serializer()))
    /** Signs another device out (ends that session on the server). */
    suspend fun endSession(id: Long) = send("DELETE", "api/me/sessions/$id")
    suspend fun otherApps() = call("GET", "api/me/navidrome", OtherApps.serializer())
    suspend fun newOtherAppsPassword() = call("POST", "api/me/navidrome/password", OtherAppsPassword.serializer())
    suspend fun turnOffOtherApps() = send("DELETE", "api/me/navidrome")
    suspend fun updateProfile(displayName: String) = send("PATCH", "api/me", buildJsonObject { put("display_name", displayName) })

    /** Sets the profile picture: [image] (JPEG, PNG, WebP or GIF) cropped to the square at [x], [y] with side [size],
     *  as fractions of the image's width (x, size) and height (y). Returns the account with its new picture. */
    suspend fun uploadAvatar(image: ByteArray, mime: String, x: Double, y: Double, size: Double): User? {
        val body = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
            .addFormDataPart("file", "avatar", image.toRequestBody(mime.toMediaType()))
            .addFormDataPart("crop_x", x.toString()).addFormDataPart("crop_y", y.toString()).addFormDataPart("crop_size", size.toString())
            .build()
        val text = io { rawIo("POST", "api/me/avatar", body).use { it.body?.string().orEmpty() } }
        return SongsJson.decodeFromString(MeResponse.serializer(), text).user
    }

    /** Back to initials. */
    suspend fun removeAvatar(): User? = call("DELETE", "api/me/avatar", MeResponse.serializer()).user
    suspend fun changePassword(current: String, new: String) =
        send("POST", "api/me/password", buildJsonObject { put("current", current); put("new", new) })

    // ------------------------------------------------------------------ library
    suspend fun home() = call("GET", "api/home", Home.serializer())
    suspend fun tracks(offset: Int = 0, limit: Int = 100, sort: String? = null, order: String? = null, q: String? = null, liked: Boolean = false): Paged<Track> {
        val qs = buildString {
            append("api/tracks?offset=$offset&limit=$limit")
            if (sort != null) append("&sort=${enc(sort)}")
            if (order != null) append("&order=${enc(order)}")
            if (!q.isNullOrBlank()) append("&q=${enc(q)}")
            if (liked) append("&liked=1")
        }
        return call("GET", qs, Paged.serializer(Track.serializer()))
    }
    suspend fun track(id: Long) = call("GET", "api/tracks/$id", Track.serializer())
    suspend fun trackInfo(id: Long): TrackInfo? = (get("api/tracks/$id") as? JsonObject)?.get("info")?.let {
        runCatching { SongsJson.decodeFromJsonElement(TrackInfo.serializer(), it) }.getOrNull()
    }
    suspend fun albums(offset: Int = 0, limit: Int = 200, sort: String? = null) =
        call("GET", "api/albums?offset=$offset&limit=$limit" + (sort?.let { "&sort=${enc(it)}" } ?: ""), Paged.serializer(Album.serializer()))
    suspend fun album(id: Long) = call("GET", "api/albums/$id", AlbumDetail.serializer())
    suspend fun artists(offset: Int = 0, limit: Int = 200) = call("GET", "api/artists?offset=$offset&limit=$limit", Paged.serializer(Artist.serializer()))
    suspend fun artist(id: Long) = call("GET", "api/artists/$id", ArtistDetail.serializer())
    suspend fun genres() = call("GET", "api/genres", ListSerializer(Genre.serializer()))
    suspend fun genre(name: String) = call("GET", "api/genres/${encPath(name)}", GenreDetail.serializer())
    suspend fun search(q: String) = call("GET", "api/search?q=${enc(q)}", SearchResult.serializer())
    suspend fun lyrics(id: Long) = call("GET", "api/tracks/$id/lyrics", Lyrics.serializer())
    suspend fun likes(offset: Int = 0, limit: Int = 500) = call("GET", "api/likes?offset=$offset&limit=$limit", Paged.serializer(Track.serializer()))

    /** Songs by id, 500 per request: fresh names and covers for the songs saved on this phone. */
    suspend fun tracksByIds(ids: List<Long>): List<Track> = ids.chunked(500).flatMap { ch ->
        call("GET", "api/tracks?ids=${ch.joinToString(",")}&limit=500", Paged.serializer(Track.serializer())).items
    }

    /** Every liked song, newest first, page by page (the server sends at most 500 at a time). */
    suspend fun allLikes(): List<Track> = pageAll { off -> likes(off, 500).let { it.items to it.total } }

    /** Every song in a genre, page by page. */
    suspend fun genreAll(name: String): GenreDetail {
        var first: GenreDetail? = null
        val items = pageAll { off ->
            val g = call("GET", "api/genres/${encPath(name)}?offset=$off&limit=500", GenreDetail.serializer())
            if (first == null) first = g
            g.items to g.total
        }
        return (first ?: GenreDetail(name = name)).copy(items = items, total = items.size)
    }

    /** Every album, A to Z, page by page. */
    suspend fun allAlbums(sort: String? = "title"): List<Album> = pageAll { off -> albums(off, 500, sort).let { it.items to it.total } }

    /** Every artist, page by page. */
    suspend fun allArtists(): List<Artist> = pageAll { off -> artists(off, 1000).let { it.items to it.total } }

    private suspend fun <T> pageAll(max: Int = 50_000, page: suspend (offset: Int) -> Pair<List<T>, Int>): List<T> {
        val out = ArrayList<T>()
        while (out.size < max) {
            val (items, total) = page(out.size)
            out += items
            if (items.isEmpty() || out.size >= total) break
        }
        return out
    }
    suspend fun like(id: Long, liked: Boolean) = send(if (liked) "POST" else "DELETE", "api/tracks/$id/like")
    suspend fun mix(id: String): List<Track> {
        val el = get("api/mixes/${encPath(id)}") as? JsonObject ?: return emptyList()
        val items = el["tracks"] ?: el["items"] ?: return emptyList()
        return SongsJson.decodeFromJsonElement(ListSerializer(Track.serializer()), items)
    }
    suspend fun radio(id: Long) = call("GET", "api/tracks/$id/radio", RadioResult.serializer())
    suspend fun version() = call("GET", "api/version", VersionInfo.serializer())
    /** Wrapped for a year as raw JSON (the screen reads what it needs); null when it isn't open. */
    suspend fun wrapped(year: Int): JsonObject? = get("api/wrapped?year=$year") as? JsonObject
    suspend fun history(trackId: Long, msPlayed: Long, completed: Boolean) = send("POST", "api/history", buildJsonObject {
        put("track_id", trackId); put("ms_played", msPlayed); put("completed", completed)
    })
    suspend fun stats(range: String) = call("GET", "api/stats?range=${enc(range)}", Stats.serializer())
    suspend fun activity(offset: Int = 0, limit: Int = 50) = call("GET", "api/activity?offset=$offset&limit=$limit", ListSerializer(ActivityItem.serializer()))

    // ------------------------------------------------------------------ playlists
    suspend fun playlists() = call("GET", "api/playlists", ListSerializer(Playlist.serializer()))
    suspend fun playlist(id: Long) = call("GET", "api/playlists/$id", PlaylistDetail.serializer())
    suspend fun createPlaylist(name: String, description: String = "") =
        call("POST", "api/playlists", Playlist.serializer(), buildJsonObject { put("name", name); put("description", description) })
    suspend fun renamePlaylist(id: Long, name: String, description: String?) = send("PATCH", "api/playlists/$id", buildJsonObject {
        put("name", name); if (description != null) put("description", description)
    })
    suspend fun deletePlaylist(id: Long) = send("DELETE", "api/playlists/$id")
    suspend fun createPlaylistWith(name: String, trackIds: List<Long>) = call("POST", "api/playlists", Playlist.serializer(), buildJsonObject {
        put("name", name); put("track_ids", kotlinx.serialization.json.JsonArray(trackIds.map { JsonPrimitive(it) }))
    })
    suspend fun setPublic(id: Long, on: Boolean) = call("PATCH", "api/playlists/$id", Playlist.serializer(), buildJsonObject { put("is_public", on) })
    /** Adds someone's public playlist (or a Songs pick) to Your Library, or takes it out again. */
    suspend fun savePlaylist(id: Long, on: Boolean) = send(if (on) "POST" else "DELETE", "api/playlists/$id/save")
    suspend fun browsePlaylists() = call("GET", "api/playlists/browse", BrowsePlaylists.serializer())
    suspend fun setCollaborative(id: Long, on: Boolean) = call("PATCH", "api/playlists/$id", Playlist.serializer(), buildJsonObject { put("collaborative", on) })
    suspend fun newInvite(id: Long) = call("POST", "api/playlists/$id/invite", Playlist.serializer())
    suspend fun invitePreview(code: String) = call("GET", "api/playlists/invite/${encPath(code)}", InvitePreview.serializer())
    suspend fun joinPlaylist(code: String) = call("POST", "api/playlists/join", Playlist.serializer(), buildJsonObject { put("code", code) })
    suspend fun leavePlaylist(id: Long) = send("POST", "api/playlists/$id/leave")
    suspend fun addToPlaylist(id: Long, trackIds: List<Long>) = send("POST", "api/playlists/$id/tracks", buildJsonObject {
        put("track_ids", kotlinx.serialization.json.JsonArray(trackIds.map { JsonPrimitive(it) }))
    })
    suspend fun removeFromPlaylist(id: Long, entryId: String) = send("DELETE", "api/playlists/$id/tracks/${encPath(entryId)}")
    suspend fun movePlaylistEntry(id: Long, entryId: String, beforeId: String?, afterId: String?) =
        send("PATCH", "api/playlists/$id/tracks/${encPath(entryId)}", buildJsonObject {
            if (beforeId != null) put("before_id", idValue(beforeId))
            if (afterId != null) put("after_id", idValue(afterId))
        })

    // ------------------------------------------------------------------ settings (shared with the website)
    suspend fun settings(): JsonObject = (get("api/settings") as? JsonObject) ?: JsonObject(emptyMap())
    /** Changes some keys of the settings blob and keeps the others, so the website's settings survive. */
    suspend fun patchSettings(changes: Map<String, JsonElement>): JsonObject = settingsLock.withLock {
        val merged = JsonObject(settings() + changes)
        call("PUT", "api/settings", JsonObject.serializer(), merged)
    }
    /** One settings change at a time, so two changes made together can't undo each other. */
    private val settingsLock = Mutex()

    // ------------------------------------------------------------------ player and devices
    suspend fun registerDevice(id: String?, name: String, type: String) = call("POST", "api/devices/register", DeviceRegistration.serializer(),
        buildJsonObject { if (id != null) put("id", id); put("name", name); put("type", type) })
    /** [trackId] and [qid] name the song and queue entry the position is about, so a late heartbeat can't move the next song;
     *  [controlId] is the last seek, pause or resume this phone has seen, so a late heartbeat can't undo a newer one. */
    suspend fun heartbeat(deviceId: String, positionMs: Long?, playing: Boolean?, trackId: Long? = null, qid: JsonPrimitive? = null,
                          controlId: Long? = null, rs: String? = null, seq: Long? = null) = send("POST", "api/devices/${encPath(deviceId)}/heartbeat", buildJsonObject {
        if (positionMs != null) put("position_ms", positionMs)
        if (playing != null) put("playing", playing)
        if (trackId != null) put("track_id", trackId)
        if (qid != null) put("qid", qid)
        if (controlId != null) put("control_id", controlId)
        // numbered within this app start, so a heartbeat delivered after a newer one can't move the position back
        if (rs != null && seq != null) { put("rs", rs); put("seq", seq) }
    })
    suspend fun renameDevice(deviceId: String, name: String) = send("PATCH", "api/devices/${encPath(deviceId)}", buildJsonObject { put("name", name) })
    suspend fun playerState() = call("GET", "api/player/state", PlayerState.serializer())
    suspend fun command(deviceId: String, cmd: String, args: JsonObject = JsonObject(emptyMap())): PlayerState? {
        val body = JsonObject(args + mapOf("device_id" to JsonPrimitive(deviceId), "cmd" to JsonPrimitive(cmd)))
        val el = call("POST", "api/player/command", JsonElement.serializer(), body)
        val o = el as? JsonObject ?: return null
        val st = (o["state"] as? JsonObject) ?: o
        if (!st.containsKey("queue") && !st.containsKey("track") && !st.containsKey("active_device_id")) return null
        return runCatching { SongsJson.decodeFromJsonElement(PlayerState.serializer(), st) }.getOrNull()
    }

    /** Opens the realtime stream (Server-Sent Events). Pings come every 10 s, so a 35 s read timeout spots a dead link. */
    fun realtime(deviceId: String, listener: EventSourceListener): EventSource {
        val c = client.newBuilder().readTimeout(35, TimeUnit.SECONDS).retryOnConnectionFailure(false).build()
        val req = Request.Builder().url(url("api/realtime?device_id=${enc(deviceId)}"))
            .header("Accept", "text/event-stream").build()
        return EventSources.createFactory(c).newEventSource(req, listener)
    }

    // ------------------------------------------------------------------ Jam (listen together)
    suspend fun jam() = call("GET", "api/jam", JamInfo.serializer())
    /** Starts a Jam from this person's queue, playing on [deviceId]. */
    suspend fun startJam(deviceId: String?) = call("POST", "api/jam", JamInfo.serializer(), buildJsonObject {
        if (deviceId != null) put("device_id", deviceId)
    })
    suspend fun joinJam(deviceId: String?, code: String) = call("POST", "api/jam/join", JamInfo.serializer(), buildJsonObject {
        if (deviceId != null) put("device_id", deviceId)
        put("code", code)
    })
    suspend fun leaveJam() = call("POST", "api/jam/leave", JamInfo.serializer(), JsonObject(emptyMap()))
    /** Host only: "host" (only the host controls playback) or "everyone". */
    suspend fun setJamControl(control: String) = call("POST", "api/jam/control", JamInfo.serializer(), buildJsonObject { put("control", control) })

    /** The song's loudness as 80 bars (0..100), or null when the server has none (no ffmpeg, or an older server). */
    suspend fun waveform(trackId: Long): List<Int>? = try {
        call("GET", "api/tracks/$trackId/waveform", Waveform.serializer()).bars.takeIf { it.isNotEmpty() }
    } catch (e: ApiException) {
        if (e.status == 404) null else throw e
    }

    /** Links to songs that a Chromecast can play without signing in. */
    suspend fun castLinks(trackIds: List<Long>): CastLinks = call("POST", "api/cast/links", CastLinks.serializer(), buildJsonObject {
        put("track_ids", JsonArray(trackIds.map { JsonPrimitive(it) }))
    })

    // ------------------------------------------------------------------ uploads
    suspend fun uploadLimits() = call("GET", "api/uploads/limits", UploadLimits.serializer())
    suspend fun startUpload(base: String, filename: String, size: Long) = call("POST", base, UploadStart.serializer(),
        buildJsonObject { put("filename", filename); put("size", size) })
    suspend fun uploadStatus(base: String, id: String) = call("GET", "$base/${encPath(id)}", UploadProgress.serializer())
    suspend fun putChunk(base: String, id: String, offset: Long, bytes: ByteArray, count: Int): UploadProgress {
        val body = bytes.toRequestBody("application/octet-stream".toMediaType(), 0, count)
        val text = io { rawIo("PUT", "$base/${encPath(id)}?offset=$offset", body).use { res -> res.body?.string().orEmpty() } }
        return runCatching { SongsJson.decodeFromString(UploadProgress.serializer(), text) }.getOrDefault(UploadProgress(offset + count))
    }
    suspend fun cancelUpload(base: String, id: String) = send("DELETE", "$base/${encPath(id)}")
    suspend fun finishAdminUpload(id: String) = call("POST", "api/admin/uploads/${encPath(id)}/complete", UploadDone.serializer(), JsonObject(emptyMap()))
    suspend fun job(id: Long) = call("GET", "api/jobs/$id", Job.serializer())

    // ------------------------------------------------------------------ app updates
    suspend fun androidRelease(): AndroidRelease? = runCatching { call("GET", "api/app/android", AndroidRelease.serializer()) }
        .getOrElse { if (it is ApiException && it.status == 404) null else throw it }
        ?.takeIf { it.version_code > 0 }

    companion object {
        fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
        fun encPath(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        private fun idValue(s: String): JsonPrimitive = s.toLongOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(s)
    }
}
