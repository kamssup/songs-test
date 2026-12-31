package com.abinaavk.songs.core

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Library changes made on this phone, kept until the server has them: likes, new playlists, renames, public or
 * private, songs added, removed or moved, playlists deleted, and playlists added to or taken out of Your Library.
 *
 * The app is offline first. A change goes into this list straight away and shows at once: every library read
 * ([SongsApi.call], from the server or from the phone's copy) passes through [overlay], which lays the changes still
 * waiting on top of the answer. [flush] sends them to the server in the order they were made whenever there is a
 * connection; one the server refuses (the playlist was deleted elsewhere) is dropped and reported.
 *
 * A playlist made offline gets a negative id. Its later changes use that id; when the server has made it, the real
 * id is remembered ([rewrite]) so open screens and later changes reach the real playlist.
 */
class Outbox(private val store: KeyValueStore, private val key: String = "outbox", private val clock: () -> Long = System::currentTimeMillis) {
    private val lock = Any()
    private val sending = Mutex()
    private var ops: MutableList<JsonObject> = load()
    private var aliases: MutableMap<Long, Long> = loadAliases()
    private var localSeq = 0

    /** Bumped on every change to the list, so screens can reload. */
    @Volatile var version = 0
        private set

    private fun load(): MutableList<JsonObject> = runCatching {
        store.get(key)?.let { SongsJson.parseToJsonElement(it).jsonArray.map { e -> e.jsonObject }.toMutableList() }
    }.getOrNull() ?: mutableListOf()

    private fun loadAliases(): MutableMap<Long, Long> = runCatching {
        store.get("$key.alias")?.let { a -> SongsJson.parseToJsonElement(a).jsonObject.mapNotNull { (k, v) -> k.toLongOrNull()?.let { it to v.jsonPrimitive.content.toLong() } }.toMap().toMutableMap() }
    }.getOrNull() ?: mutableMapOf()

    private fun save() {
        store.put(key, if (ops.isEmpty()) null else JsonArray(ops).toString())
        store.put("$key.alias", if (aliases.isEmpty()) null else JsonObject(aliases.map { (k, v) -> k.toString() to JsonPrimitive(v) }.toMap()).toString())
        version++
    }

    val size: Int get() = synchronized(lock) { ops.size }
    val isEmpty: Boolean get() = size == 0
    fun snapshot(): List<JsonObject> = synchronized(lock) { ops.toList() }

    /** Forgets everything (another account signed in). */
    fun clear() = synchronized(lock) { ops.clear(); aliases.clear(); save() }

    // ------------------------------------------------------------------ making changes
    private fun obj(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { (k, v) -> k to toJson(v) })
    private fun toJson(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is JsonElement -> v
        is Boolean -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is String -> JsonPrimitive(v)
        is List<*> -> JsonArray(v.map { toJson(it) })
        else -> JsonPrimitive(v.toString())
    }

    private fun trackJson(t: Track): JsonElement = SongsJson.encodeToJsonElement(Track.serializer(), t)
    private fun newEntry() = "local-${clock().toString(36)}-${localSeq++}"
    private fun idOf(o: JsonObject) = o["id"]?.jsonPrimitive?.longOrNull
    private fun opOf(o: JsonObject) = o["op"]?.jsonPrimitive?.contentOrNull

    private fun add(o: JsonObject) = synchronized(lock) { ops.add(o); save() }

    fun like(track: Track, liked: Boolean) = synchronized(lock) {
        // only the last tap on a song counts
        ops.removeAll { opOf(it) == "like" && it["track"]?.jsonPrimitive?.longOrNull == track.id }
        ops.add(obj("op" to "like", "track" to track.id, "liked" to liked, "t" to trackJson(track.copy(liked = liked))))
        save()
    }

    /** A new playlist, with [tracks] in it; returns its (negative) id on this phone. */
    fun createPlaylist(name: String, tracks: List<Track> = emptyList()): Long = synchronized(lock) {
        val id = -clock().coerceAtLeast(1) - localSeq++
        ops.add(obj("op" to "create", "id" to id, "name" to name, "at" to clock(),
            "tracks" to tracks.map { trackJson(it) }, "entries" to tracks.map { newEntry() }))
        save()
        id
    }

    fun rename(id: Long, name: String) = add(obj("op" to "rename", "id" to id, "name" to name))
    fun setPublic(id: Long, on: Boolean) = add(obj("op" to "public", "id" to id, "on" to on))

    fun addTracks(id: Long, tracks: List<Track>) {
        if (tracks.isEmpty()) return
        add(obj("op" to "add", "id" to id, "tracks" to tracks.map { trackJson(it) }, "entries" to tracks.map { newEntry() }))
    }

    fun removeEntry(id: Long, entry: String) = synchronized(lock) {
        if (entry.startsWith("local-")) {
            // a song added on this phone and not sent yet: take it out of that change instead
            val i = ops.indexOfFirst { (opOf(it) == "add" || opOf(it) == "create") && it["entries"]?.jsonArray?.any { e -> e.jsonPrimitive.content == entry } == true }
            if (i >= 0) {
                val o = ops[i]
                val entries = o["entries"]!!.jsonArray
                val k = entries.indexOfFirst { it.jsonPrimitive.content == entry }
                val tracks = o["tracks"]!!.jsonArray
                val next = JsonObject(o + mapOf("entries" to JsonArray(entries.filterIndexed { j, _ -> j != k }),
                    "tracks" to JsonArray(tracks.filterIndexed { j, _ -> j != k })))
                if (opOf(o) == "add" && next["tracks"]!!.jsonArray.isEmpty()) ops.removeAt(i) else ops[i] = next
                save()
                return@synchronized
            }
        }
        ops.add(obj("op" to "remove", "id" to id, "entry" to entry))
        save()
    }

    fun move(id: Long, entry: String, before: String?, after: String?) = add(obj("op" to "move", "id" to id, "entry" to entry, "before" to before, "after" to after))

    fun delete(id: Long) = synchronized(lock) {
        if (id < 0 && aliases[id] == null) {
            // made on this phone and never sent: forget it and everything done to it
            ops.removeAll { idOf(it) == id }
        } else ops.add(obj("op" to "delete", "id" to id))
        save()
    }

    /** Adds [playlist] (someone's public playlist or a Songs pick) to Your Library, or takes it out. */
    fun setSaved(playlist: Playlist, on: Boolean) = synchronized(lock) {
        ops.removeAll { opOf(it) == "save" && idOf(it) == playlist.id }
        ops.add(obj("op" to "save", "id" to playlist.id, "on" to on,
            "playlist" to SongsJson.encodeToJsonElement(Playlist.serializer(), playlist.copy(saved = on, mine = false))))
        save()
    }

    // ------------------------------------------------------------------ reading through the changes
    private val playlistPath = Regex("^api/playlists/(-?\\d+)$")
    private val playlistAny = Regex("^api/playlists/(-\\d+)(.*)$")

    /** A playlist made offline that the server has made since: its real address. */
    fun rewrite(path: String): String {
        val p = path.removePrefix("/")
        val m = playlistAny.find(p) ?: return path
        val real = synchronized(lock) { aliases[m.groupValues[1].toLong()] } ?: return path
        return "api/playlists/$real${m.groupValues[2]}"
    }

    /** What only this phone can answer: a playlist made offline and not on the server yet. */
    fun answer(path: String): String? {
        val m = playlistPath.find(path.removePrefix("/")) ?: return null
        val id = m.groupValues[1].toLong()
        if (id >= 0) return null
        val made = synchronized(lock) { ops.firstOrNull { opOf(it) == "create" && idOf(it) == id } } ?: return null
        val base = JsonObject(mapOf("playlist" to newPlaylist(made), "tracks" to entriesOf(made)))
        return overlay(path, base.toString())
    }

    private fun newPlaylist(made: JsonObject): JsonObject {
        val tracks = made["tracks"]?.jsonArray.orEmpty()
        return obj("id" to idOf(made), "name" to made["name"], "mine" to true, "local" to true, "track_count" to tracks.size,
            "cover_id" to tracks.firstNotNullOfOrNull { (it as? JsonObject)?.get("cover_id")?.takeIf { c -> c !is JsonNull } },
            "updated_at" to (made["at"]?.jsonPrimitive?.longOrNull ?: clock()) / 1000.0)
    }

    private fun entriesOf(o: JsonObject): JsonArray {
        val tracks = o["tracks"]?.jsonArray.orEmpty()
        val entries = o["entries"]?.jsonArray.orEmpty()
        return JsonArray(tracks.mapIndexed { i, t -> JsonObject(t.jsonObject + ("entry_id" to (entries.getOrNull(i) ?: JsonNull))) })
    }

    /** The server's (or the saved) answer to a library read with the changes still waiting laid on top. */
    fun overlay(path: String, body: String): String {
        val pending = snapshot()
        if (pending.isEmpty()) return body
        val p = path.removePrefix("/")
        return runCatching {
            when {
                p == "api/playlists" -> overlayList(SongsJson.parseToJsonElement(body).jsonArray, pending).toString()
                playlistPath.matches(p) -> overlayPlaylist(playlistPath.find(p)!!.groupValues[1].toLong(), SongsJson.parseToJsonElement(body).jsonObject, pending).toString()
                p.startsWith("api/likes?") -> overlayLikes(p, SongsJson.parseToJsonElement(body).jsonObject, pending).toString()
                else -> body
            }
        }.getOrDefault(body)
    }

    private fun sameId(a: Long?, b: Long?): Boolean = a != null && b != null && (a == b || aliases[a] == b || aliases[b] == a)

    private fun overlayList(list: JsonArray, pending: List<JsonObject>): JsonArray {
        val out = list.map { it.jsonObject }.toMutableList()
        fun edit(id: Long?, f: (JsonObject) -> JsonObject?) {
            val i = out.indexOfFirst { sameId(idOf(it), id) }
            if (i < 0) return
            val n = f(out[i])
            if (n == null) out.removeAt(i) else out[i] = n
        }
        for (o in pending) {
            val id = idOf(o)
            when (opOf(o)) {
                "create" -> if (out.none { sameId(idOf(it), id) }) out.add(0, newPlaylist(o))
                "rename" -> edit(id) { JsonObject(it + mapOf("name" to o["name"]!!)) }
                "public" -> edit(id) { JsonObject(it + mapOf("public" to o["on"]!!, "is_public" to o["on"]!!)) }
                "delete" -> edit(id) { null }
                "add" -> edit(id) { JsonObject(it + ("track_count" to JsonPrimitive(count(it) + (o["tracks"]?.jsonArray?.size ?: 0)))) }
                "remove" -> edit(id) { JsonObject(it + ("track_count" to JsonPrimitive((count(it) - 1).coerceAtLeast(0)))) }
                "save" -> {
                    val on = o["on"]?.jsonPrimitive?.booleanOrNull == true
                    val i = out.indexOfFirst { sameId(idOf(it), id) }
                    if (on && i < 0) o["playlist"]?.jsonObject?.let { out.add(0, JsonObject(it + ("saved" to JsonPrimitive(true)))) }
                    if (!on && i >= 0 && out[i]["mine"]?.jsonPrimitive?.booleanOrNull == false && out[i]["collaborative"]?.jsonPrimitive?.booleanOrNull != true) out.removeAt(i)
                }
            }
        }
        return JsonArray(out)
    }

    private fun count(o: JsonObject) = o["track_count"]?.jsonPrimitive?.longOrNull?.toInt() ?: 0

    private fun overlayPlaylist(id: Long, detail: JsonObject, pending: List<JsonObject>): JsonObject {
        var pl = detail["playlist"]?.jsonObject ?: return detail
        val tracks = detail["tracks"]?.jsonArray?.map { it.jsonObject }?.toMutableList() ?: mutableListOf()
        fun entry(t: JsonObject) = t["entry_id"]?.let { if (it is JsonNull) null else it.jsonPrimitive.content }
        for (o in pending) {
            if (!sameId(idOf(o), id)) continue
            when (opOf(o)) {
                "rename" -> pl = JsonObject(pl + mapOf("name" to o["name"]!!, "title" to o["name"]!!))
                "public" -> pl = JsonObject(pl + mapOf("public" to o["on"]!!, "is_public" to o["on"]!!))
                "save" -> pl = JsonObject(pl + ("saved" to o["on"]!!))
                "add" -> tracks.addAll(entriesOf(o).map { it.jsonObject })
                "remove" -> tracks.removeAll { entry(it) == o["entry"]?.jsonPrimitive?.contentOrNull }
                "move" -> {
                    val e = o["entry"]?.jsonPrimitive?.contentOrNull
                    val i = tracks.indexOfFirst { entry(it) == e }
                    if (i >= 0) {
                        val t = tracks.removeAt(i)
                        val before = (o["before"] as? JsonPrimitive)?.contentOrNull
                        val after = (o["after"] as? JsonPrimitive)?.contentOrNull
                        val at = when {
                            before != null -> tracks.indexOfFirst { entry(it) == before }.takeIf { it >= 0 }
                            after != null -> tracks.indexOfFirst { entry(it) == after }.takeIf { it >= 0 }?.plus(1)
                            else -> null
                        } ?: tracks.size
                        tracks.add(at.coerceIn(0, tracks.size), t)
                    }
                }
            }
        }
        pl = JsonObject(pl + ("track_count" to JsonPrimitive(tracks.size)))
        return JsonObject(detail + mapOf("playlist" to pl, "tracks" to JsonArray(tracks)))
    }

    private fun overlayLikes(path: String, page: JsonObject, pending: List<JsonObject>): JsonObject {
        val likes = pending.filter { opOf(it) == "like" }
        if (likes.isEmpty()) return page
        val first = Regex("[?&]offset=0(&|$)").containsMatchIn(path) || !path.contains("offset=")
        val items = page["items"]?.jsonArray?.map { it.jsonObject }?.toMutableList() ?: return page
        var total = page["total"]?.jsonPrimitive?.longOrNull?.toInt() ?: items.size
        for (o in likes) {
            val tid = o["track"]?.jsonPrimitive?.longOrNull
            val on = o["liked"]?.jsonPrimitive?.booleanOrNull == true
            val had = items.indexOfFirst { idOf(it) == tid }
            if (!on && had >= 0) { items.removeAt(had); total-- }
            if (on && had < 0 && first) { o["t"]?.jsonObject?.let { items.add(0, it); total++ } }
        }
        return JsonObject(page + mapOf("items" to JsonArray(items), "total" to JsonPrimitive(total.coerceAtLeast(items.size))))
    }

    // ------------------------------------------------------------------ sending
    /** What one [flush] did: changes sent, and messages for changes the server refused (they were dropped). */
    data class Result(val sent: Int, val refused: List<String>, val waiting: Int)

    /** Counts a failed try of [o]. False once it failed [MAX_TRIES] times, so one bad change can't hold up the rest. */
    private fun keepFor(o: JsonObject): Boolean = synchronized(lock) {
        val tries = (o["tries"]?.jsonPrimitive?.longOrNull ?: 0) + 1
        val i = ops.indexOfFirst { it === o }
        if (i >= 0) { ops[i] = JsonObject(o + ("tries" to JsonPrimitive(tries))); save() }
        tries < MAX_TRIES
    }

    /** Sends the waiting changes in order. Stops at the first network failure or passing fault on the server (they stay
     *  for the next try). */
    suspend fun flush(api: SongsApi): Result = sending.withLock {
        var sent = 0
        val refused = mutableListOf<String>()
        while (true) {
            val o = synchronized(lock) { ops.firstOrNull() } ?: break
            try {
                send(api, o)
                sent++
            } catch (e: ApiException) {
                if (e.isNetwork) break
                if (e.isAuth) throw e
                if (e.isPassing && keepFor(o)) break
                // gone or not allowed any more: the server's answer wins
                if (!(opOf(o) == "delete" && e.status == 404)) refused.add(e.message)
            }
            synchronized(lock) { if (ops.firstOrNull()?.minus("tries") == o.minus("tries")) ops.removeAt(0); save() }
        }
        Result(sent, refused, size)
    }

    private fun real(id: Long): Long = synchronized(lock) { aliases[id] } ?: id

    private suspend fun send(api: SongsApi, o: JsonObject) {
        val id = idOf(o)?.let { real(it) }
        fun ids(): List<Long> = o["tracks"]?.jsonArray?.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.longOrNull }.orEmpty()
        when (opOf(o)) {
            "like" -> api.like(o["track"]!!.jsonPrimitive.longOrNull!!, o["liked"]?.jsonPrimitive?.booleanOrNull == true)
            "create" -> {
                val made = api.createPlaylistWith(o["name"]!!.jsonPrimitive.content, ids())
                synchronized(lock) { aliases[idOf(o)!!] = made.id; if (aliases.size > 200) aliases.remove(aliases.keys.first()) }
            }
            "rename" -> if (id!! > 0) api.renamePlaylist(id, o["name"]!!.jsonPrimitive.content, null)
            "public" -> if (id!! > 0) api.setPublic(id, o["on"]?.jsonPrimitive?.booleanOrNull == true)
            "delete" -> if (id!! > 0) api.deletePlaylist(id)
            "add" -> if (id!! > 0) api.addToPlaylist(id, ids())
            "remove" -> {
                val e = o["entry"]!!.jsonPrimitive.content
                if (id!! > 0 && !e.startsWith("local-")) api.removeFromPlaylist(id, e)
            }
            "move" -> {
                val e = o["entry"]!!.jsonPrimitive.content
                val b = (o["before"] as? JsonPrimitive)?.contentOrNull
                val a = (o["after"] as? JsonPrimitive)?.contentOrNull
                // songs added offline have their real entry numbers only once the playlist reloads: skip those moves
                if (id!! > 0 && !e.startsWith("local-") && b?.startsWith("local-") != true && a?.startsWith("local-") != true) api.movePlaylistEntry(id, e, b, a)
            }
            "save" -> if (id!! > 0) api.savePlaylist(id, o["on"]?.jsonPrimitive?.booleanOrNull == true)
        }
    }

    private companion object { const val MAX_TRIES = 10 }
}
