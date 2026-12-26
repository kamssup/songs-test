package com.abinaavk.songs.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Data the Songs server sends (see docs/API_CONTRACT.md). Every field has a default, and unknown fields are
 * ignored, so a newer server that adds fields never breaks an older app.
 */
val SongsJson: Json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
    isLenient = true
    encodeDefaults = true
}

/** Reads ids that the server sends as numbers ("qid": 1) or strings ("qid": "local-x") into a String. */
object FlexibleStringSerializer : KSerializer<String> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("FlexibleString", PrimitiveKind.STRING)
    override fun deserialize(decoder: Decoder): String {
        if (decoder is JsonDecoder) {
            val e = decoder.decodeJsonElement()
            return if (e is JsonPrimitive) e.contentOrNull ?: "" else e.toString()
        }
        return decoder.decodeString()
    }
    override fun serialize(encoder: Encoder, value: String) = encoder.encodeString(value)
}

@Serializable
data class ArtistRef(val id: Long = 0, val name: String = "")

@Serializable
data class AlbumRef(val id: Long = 0, val title: String = "")

@Serializable
data class Track(
    val id: Long = 0,
    val title: String = "",
    val artist: ArtistRef? = null,
    val artists: List<ArtistRef> = emptyList(),
    val album: AlbumRef? = null,
    val album_artist: String? = null,
    val track_no: Int? = null,
    val disc_no: Int? = null,
    val year: Int? = null,
    val genres: List<String> = emptyList(),
    val explicit: Boolean = false,
    val duration_ms: Long = 0,
    val cover_id: Long? = null,
    val color: String? = null,
    val liked: Boolean = false,
    val play_count: Int = 0,
    val has_lyrics: Boolean = false,
    val status: String? = null,
    /** Set on songs inside a playlist: the playlist entry (needed to remove or move it). */
    @Serializable(with = FlexibleStringSerializer::class) val entry_id: String? = null,
    /** Changes when the song's audio files change; part of the stream address, so saved audio never mixes two files. */
    val audio_v: String? = null,
) {
    /** "Artist, Other artist" as shown under a song title. */
    val artistNames: String
        get() = (if (artists.isNotEmpty()) artists.map { it.name } else listOfNotNull(artist?.name))
            .filter { it.isNotBlank() }.joinToString(", ").ifBlank { "Unknown artist" }
}

@Serializable
data class TrackInfo(
    val codec: String? = null,
    val bitrate: Long? = null,
    val sample_rate: Long? = null,
    val channels: Int? = null,
    val licence: String? = null,
    val credit_text: String? = null,
    val source_url: String? = null,
    val composer: String? = null,
    val label: String? = null,
    val lyrics_text: String? = null,
    val lyrics_lrc: String? = null,
)

@Serializable
data class Paged<T>(val total: Int = 0, val items: List<T> = emptyList())

@Serializable
data class Album(
    val id: Long = 0,
    val title: String = "",
    val artist: ArtistRef? = null,
    val album_artist: String? = null,
    val year: Int? = null,
    val cover_id: Long? = null,
    val color: String? = null,
    val track_count: Int = 0,
    val duration_ms: Long = 0,
)

@Serializable
data class Disc(val disc_no: Int = 1, val tracks: List<Track> = emptyList())

@Serializable
data class AlbumDetail(val album: Album = Album(), val discs: List<Disc> = emptyList()) {
    val tracks: List<Track> get() = discs.flatMap { it.tracks }
}

@Serializable
data class Artist(
    val id: Long = 0,
    val name: String = "",
    val image_id: Long? = null,
    val bio: String? = null,
    val track_count: Int = 0,
)

@Serializable
data class ArtistDetail(
    val artist: Artist = Artist(),
    val top_tracks: List<Track> = emptyList(),
    val albums: List<Album> = emptyList(),
    val appears_on: List<Album> = emptyList(),
)

@Serializable
data class Playlist(
    val id: Long = 0,
    val name: String = "",
    val description: String? = null,
    val cover_id: Long? = null,
    val is_smart: Boolean = false,
    val public: Boolean = false,
    val owner_id: Long? = null,
    val owner_name: String? = null,
    val owner_avatar_id: Long? = null,
    /** On a collaborative playlist: the owner and everyone who joined. */
    val members: List<PlaylistMember> = emptyList(),
    val mine: Boolean = true,
    val track_count: Int = 0,
    val duration_ms: Long = 0,
    val updated_at: Double = 0.0,
    /** Collaborative: people who joined from the invite link can add, remove and reorder songs. */
    val collaborative: Boolean = false,
    val member: Boolean = false,
    val member_count: Int = 0,
    val invite_code: String? = null,
    val can_edit_songs: Boolean? = null,
    /** Someone else's public playlist (or a Songs pick) that is in Your Library. */
    val saved: Boolean = false,
    /** One of Songs' own playlists ("Songs picks"). */
    val featured: Boolean = false,
    /** Made on this phone and not on the server yet (offline): its id is negative until it syncs. */
    val local: Boolean = false,
)

@Serializable
data class BrowsePlaylists(val featured: List<Playlist> = emptyList(), val public: List<Playlist> = emptyList())

@Serializable
data class PlaylistDetail(
    val playlist: Playlist = Playlist(),
    val tracks: List<Track> = emptyList(),
)

@Serializable
data class Genre(val name: String = "", val count: Int = 0, val color: String? = null)

@Serializable
data class GenreDetail(val name: String = "", val color: String? = null, val total: Int = 0, val items: List<Track> = emptyList())

@Serializable
data class Lyrics(val lrc: String? = null, val text: String? = null)

@Serializable
data class SearchTop(val type: String = "", val item: JsonElement = JsonNull)

@Serializable
data class SearchResult(
    val top: SearchTop? = null,
    val songs: List<Track> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val albums: List<Album> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
)

/** A shelf on Home. Items differ by [kind], so they are decoded on demand. */
@Serializable
data class Shelf(val id: String = "", val title: String = "", val kind: String = "", val items: List<JsonObject> = emptyList()) {
    fun tracks(): List<Track> = items.map { SongsJson.decodeFromJsonElement(Track.serializer(), it) }
    fun albums(): List<Album> = items.map { SongsJson.decodeFromJsonElement(Album.serializer(), it) }
    fun artists(): List<Artist> = items.map { SongsJson.decodeFromJsonElement(Artist.serializer(), it) }
    fun cards(): List<HomeCard> = items.map { SongsJson.decodeFromJsonElement(HomeCard.serializer(), it) }
}

/** A playlist-like card on Home: All songs, Liked Songs, a mix or a playlist. */
@Serializable
data class HomeCard(
    @Serializable(with = FlexibleStringSerializer::class) val id: String = "",
    val type: String? = null,
    val name: String? = null,
    val title: String? = null,
    val track_count: Int = 0,
    val cover_id: Long? = null,
    val cover_ids: List<Long> = emptyList(),
    val color: String? = null,
) {
    val label: String get() = (name ?: title ?: "").ifBlank { "Playlist" }
}

@Serializable
data class Home(val greeting: String = "", val shelves: List<Shelf> = emptyList())

@Serializable
data class PlaylistMember(val id: Long = 0, val name: String = "", val avatar_id: Long? = null)

@Serializable
data class User(
    val id: Long = 0,
    val email: String = "",
    val display_name: String = "",
    val avatar_id: Long? = null,
    val role: String = "user",
    val google_linked: Boolean = false,
    val has_password: Boolean = false,
) {
    val isAdmin: Boolean get() = role == "admin"
}

@Serializable
data class MeResponse(val user: User? = null)

@Serializable
data class AndroidRelease(
    val version_code: Int = 0,
    val version_name: String = "",
    val size: Long = 0,
    val sha256: String = "",
    val notes: String = "",
    val url: String = "",
    /** The oldest app version this server still works with; older apps must update. */
    val min_version_code: Int = 0,
)

@Serializable
data class AuthConfig(
    val registration: String = "closed",
    val google: Boolean = false,
    val setup_needed: Boolean = false,
    val transcoding: Boolean = false,
    val downloads: Boolean = true,
    /** Missing on servers from before the Android app (treated as 0). */
    val api_version: Int = 0,
    val android: AndroidRelease? = null,
    /** Years whose Wrapped an admin has opened (empty: Wrapped stays hidden). */
    val wrapped_years: List<Int> = emptyList(),
    /** Smaller formats the server sends on request ("opus": its streaming copies); empty on older servers. */
    val stream_formats: List<String> = emptyList(),
)

/** GET /api/version: one Songs version for the server, the website and the app. */
@Serializable
data class VersionInfo(
    val version: String = "",
    val date: String? = null,
    val whats_new: List<String> = emptyList(),
    val site_built_at: Double? = null,
    val android: AndroidRelease? = null,
)

@Serializable
data class RadioResult(val seed_id: Long = 0, val name: String = "", val items: List<Track> = emptyList())

@Serializable
data class InvitePreview(
    val id: Long = 0, val name: String = "", val owner_name: String? = null, val track_count: Int = 0,
    val cover_id: Long? = null, val member_count: Int = 0, val mine: Boolean = false, val joined: Boolean = false,
)

@Serializable
data class QueueEntry(
    @Serializable(with = FlexibleStringSerializer::class) val qid: String = "",
    val track: Track = Track(),
    val source: String? = null,
    /** The song's place in the list it came from (offline queues), so shuffle off can put the list back in order. */
    val o: Int? = null,
)

@Serializable
data class Device(
    val id: String = "",
    val name: String = "",
    val type: String = "computer",
    val online: Boolean = true,
    val volume: Int? = null,
    val active: Boolean = false,
)

@Serializable
data class PlayContext(
    val type: String = "",
    @Serializable(with = FlexibleStringSerializer::class) val id: String = "",
    val title: String? = null,
)

@Serializable
data class PlayerState(
    val active_device_id: String? = null,
    val track: Track? = null,
    val position_ms: Long = 0,
    /** Server time in seconds (fractional) when [position_ms] was true. */
    val server_ts: Double = 0.0,
    val is_playing: Boolean = false,
    val volume: Int = 80,
    val shuffle: Boolean = false,
    /** "off", "on" or "smart" (Smart Shuffle mixes in songs that fit, marked "smart" in the queue). Older servers send only [shuffle]. */
    val shuffle_mode: String? = null,
    val repeat: String = "off",
    val queue: List<QueueEntry> = emptyList(),
    val queue_index: Int = -1,
    val context: PlayContext? = null,
    val devices: List<Device> = emptyList(),
    val version: Long = 0,
    /** Raised by the server only when the position is set on purpose (a seek, play, skip); null on older servers. */
    val seek_id: Long? = null,
    /** Raised on every seek, play, skip, pause or resume; sent back in progress reports so a late one can't undo them.
     *  Null on older servers. */
    val control_id: Long? = null,
    /** The short answer to a routine progress report: nothing changed, so it carries no queue. Never apply it. */
    val unchanged: Boolean = false,
)

@Serializable
data class DeviceRegistration(val device_id: String = "", val name: String? = null)

@Serializable
data class StatItem(
    val id: Long? = null,
    val title: String? = null,
    val name: String? = null,
    val ms: Long = 0,
    val plays: Int = 0,
    val cover_id: Long? = null,
)

@Serializable
data class DayMs(val day: String = "", val ms: Long = 0)

@Serializable
data class Stats(
    val range: String = "week",
    val total_ms: Long = 0,
    val plays: Int = 0,
    val unique_tracks: Int = 0,
    val top_tracks: List<JsonObject> = emptyList(),
    val top_artists: List<JsonObject> = emptyList(),
    val top_genres: List<JsonObject> = emptyList(),
    val by_day: List<DayMs> = emptyList(),
)

@Serializable
data class ActivityItem(val id: Long = 0, val type: String = "", val detail: JsonElement? = null, val created_at: Double = 0.0)

@Serializable
data class UploadLimits(
    val max_upload_mb: Int = 500,
    val chunk_size: Long = 5L * 1024 * 1024,
    val max_chunk: Long = 16L * 1024 * 1024,
    val extensions: List<String> = listOf(".mp3", ".flac", ".wav", ".m4a", ".aac", ".ogg", ".opus"),
)

@Serializable
data class UploadStart(val upload_id: String = "", val chunk_size: Long = 0)

@Serializable
data class UploadProgress(val received: Long = 0, val size: Long = 0)

@Serializable
data class UploadDone(val job_id: Long? = null, val track_id: Long? = null, val submission_id: Long? = null)

@Serializable
data class Job(
    val id: Long = 0,
    /** queued, running, done, failed or cancelled */
    val state: String = "",
    val stage: String? = null,
    val progress: Double? = null,
    val error: String? = null,
    val track_id: Long? = null,
)

@Serializable
data class Session(val id: Long = 0, val device_name: String? = null, val last_seen: Double = 0.0, val current: Boolean = false)

/** Sign-in details for other music apps (Navidrome inside Songs). */
@Serializable
data class OtherApps(val available: Boolean = false, val ready: Boolean = false, val state: String = "off", val url: String = "",
                     val username: String? = null, val password_set_at: Double? = null)

@Serializable
data class OtherAppsPassword(val url: String = "", val username: String = "", val password: String = "")

/** GET /api/tracks/{id}/waveform: the song's loudness, [bars] numbers from 0 to 100. */
@Serializable
data class Waveform(val track_id: Long = 0, val bars: List<Int> = emptyList())

@Serializable
data class ApiErrorBody(val error: String? = null, val message: String? = null, val received: Long? = null)

/** The shuffle mode: "off", "on" or "smart". */
val PlayerState.shuffleMode: String get() = shuffle_mode ?: if (shuffle) "on" else "off"

