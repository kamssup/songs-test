package com.abinaavk.songs.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Someone in a Jam, as GET /api/jam and the "jam" realtime event list them. */
@Serializable
data class JamMember(
    val id: Long = 0,
    val name: String = "",
    val host: Boolean = false,
    val online: Boolean = true,
    val you: Boolean = false,
    val avatar_id: Long? = null,
)

/**
 * A Jam (listen together) as this person sees it: GET/POST /api/jam, POST /api/jam/join and the "jam" event.
 * `{"active": false}` when they are not in one.
 */
@Serializable
data class JamInfo(
    val active: Boolean = false,
    val code: String = "",
    val link: String = "",
    /** "host" (only the host controls playback) or "everyone" */
    val control: String = "host",
    val host_user_id: Long? = null,
    val you_are_host: Boolean = false,
    val can_control: Boolean = true,
    val members: List<JamMember> = emptyList(),
    val max_members: Int = 12,
    val version: Long = 0,
) {
    val hostName: String? get() = members.firstOrNull { it.host }?.name?.ifBlank { null }
    val everyoneControls: Boolean get() = control == "everyone"

    companion object {
        /** Reads a "jam" event's data. Null when it isn't a Jam object; an inactive Jam reads as `active = false`. */
        fun parse(data: String): JamInfo? = runCatching { SongsJson.decodeFromString(serializer(), data) }.getOrNull()
    }
}

/** Jam codes and invite links. Codes are 6 letters and digits (the server never uses 0, O, 1 or I). */
object JamCode {
    const val LENGTH = 6
    private val CODE = Regex("^[A-Z2-9]{6}$")

    /** "abc-234", " ABC 234 " -> "ABC234". Null when it can't be a Jam code. */
    fun normalize(raw: String?): String? {
        val c = raw.orEmpty().replace(Regex("[\\s-]"), "").uppercase()
        return c.takeIf { CODE.matches(it) }
    }

    /** What a person may type in the code box: letters and digits, upper case, at most 6. */
    fun typed(raw: String): String = raw.filter { it.isLetterOrDigit() && it.code < 128 }.uppercase().take(LENGTH)

    /**
     * The code in an invite link: https://songs.example.com/jam/ABC234 or songs://jam/ABC234 (any scheme whose
     * "host" is jam). Null for any other link.
     */
    fun fromLink(link: String?): String? {
        val s = link?.trim().orEmpty()
        val m = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*)://([^/?#]*)(/[^?#]*)?").find(s) ?: return null
        val scheme = m.groupValues[1].lowercase()
        val host = m.groupValues[2].lowercase()
        val parts = m.groupValues[3].split('/').filter { it.isNotEmpty() }
        val raw = when {
            scheme == "http" || scheme == "https" -> if (parts.size == 2 && parts[0].equals("jam", true)) parts[1] else null
            host == "jam" -> parts.singleOrNull()
            else -> null
        }
        return normalize(raw)
    }

    /** "ABC234" -> "A B C 2 3 4", for showing a code big and easy to read out loud. */
    fun spaced(code: String): String = code.toList().joinToString(" ")
}

/**
 * Recent searches, shared by the website and the app in the account's settings under [KEY]: a JSON list of up to
 * [MAX] strings, newest first, with no duplicates (ignoring case).
 */
object RecentSearches {
    const val KEY = "recentSearches"
    const val MAX = 8

    /** Puts [query] first (dropping an older copy, ignoring case). Blank queries change nothing. */
    fun add(list: List<String>, query: String): List<String> {
        val q = query.trim().replace(Regex("\\s+"), " ").take(200)
        if (q.isEmpty()) return list
        return (listOf(q) + list.filterNot { it.equals(q, ignoreCase = true) }).take(MAX)
    }

    fun remove(list: List<String>, query: String): List<String> = list.filterNot { it.equals(query.trim(), ignoreCase = true) }

    /** Cleans a list from the server or storage: strings only, trimmed, no blanks or duplicates, at most [MAX]. */
    fun clean(list: List<String>): List<String> {
        val out = ArrayList<String>()
        for (raw in list) {
            val q = raw.trim()
            if (q.isNotEmpty() && out.none { it.equals(q, ignoreCase = true) }) out += q
            if (out.size == MAX) break
        }
        return out
    }

    /** The list in a settings value. Null when the value is missing or not a list (keep what you have). */
    fun fromJson(value: JsonElement?): List<String>? {
        val arr = value as? JsonArray ?: return null
        return clean(arr.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull })
    }

    fun toJson(list: List<String>): JsonArray = JsonArray(list.map { JsonPrimitive(it) })
}
