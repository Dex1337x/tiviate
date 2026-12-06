package app.vivate.desktop

import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import java.io.File

/**
 * Backups in the Android app's format ("app": "Vivate", "format": 1), so one file moves between phone, TV and PC:
 * playlists (Xtream and M3U links) and favourites go both ways. Android-only parts of a backup (groups, profiles,
 * settings) are skipped here.
 */
object Backup {
    private val moshi = Moshi.Builder().build()
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)).indent(" ")

    fun export(config: Config, file: File) {
        val ids = config.sources.mapIndexed { i, s -> s.id to (i + 1L) }.toMap()
        val playlists = config.sources.mapIndexed { i, s ->
            val xtream = s.kind == "xtream"
            mapOf(
                "id" to ids[s.id], "name" to s.name,
                "type" to when (s.kind) { "xtream" -> "XTREAM"; "file" -> "M3U_FILE"; else -> "M3U_URL" },
                "url" to if (xtream) null else s.url,
                "xtreamServer" to if (xtream) s.url else null,
                "xtreamUser" to if (xtream) s.user else null,
                "xtreamPass" to if (xtream) s.pass else null,
                "preferHls" to 0, "userAgent" to s.userAgent.ifBlank { null }, "epgUrl" to s.epgUrl.ifBlank { null },
                "detectedEpgUrl" to null, "lastSyncAt" to null, "lastError" to null,
                "enabled" to 1, "loadLive" to 1, "loadMovies" to 1, "loadSeries" to 1, "sortIndex" to i,
                "namePrefixes" to null, "nameSuffixes" to null, "serverTimezone" to null,
            )
        }
        val now = System.currentTimeMillis()
        val favorites = config.favorites.mapIndexedNotNull { i, f ->
            val pid = ids[f.substringBefore('|')] ?: return@mapIndexedNotNull null
            mapOf("playlistId" to pid, "stableKey" to f.substringAfter('|'), "addedAt" to now, "position" to i)
        }
        val tables = mapOf(
            "playlist" to playlists, "favorite" to favorites,
            "history" to emptyList<Any>(), "group_pref" to emptyList<Any>(), "custom_group" to emptyList<Any>(),
            "custom_group_member" to emptyList<Any>(), "profile" to emptyList<Any>(), "kids_group" to emptyList<Any>(),
            "epg_source" to emptyList<Any>(),
        )
        val root = mapOf(
            "app" to "Vivate", "format" to 1, "version" to "desktop", "createdAt" to now,
            "tables" to tables, "channels" to emptyList<Any>(),
        )
        file.writeText(mapAdapter.toJson(root))
    }

    /** Returns the sources and favourites found; throws with a readable message for a file that isn't a backup. */
    fun read(file: File): Pair<List<Source>, List<String>> {
        val root = mapAdapter.fromJson(file.readText()) ?: error("This file is empty")
        require(root["app"] in setOf("Vivate", "Tiviate")) { "Not a Vivate backup" }
        @Suppress("UNCHECKED_CAST")
        val tables = root["tables"] as? Map<String, Any?> ?: error("This backup has no playlists")
        @Suppress("UNCHECKED_CAST")
        fun rows(name: String) = (tables[name] as? List<Map<String, Any?>>).orEmpty()
        val newIds = HashMap<Long, String>()
        val sources = rows("playlist").mapNotNull { p ->
            val oldId = (p["id"] as? Number)?.toLong() ?: return@mapNotNull null
            val name = p["name"] as? String ?: "Playlist"
            val s = when (p["type"]) {
                "XTREAM" -> Source(newId(), name, "xtream", url = p["xtreamServer"] as? String ?: return@mapNotNull null,
                    user = p["xtreamUser"] as? String ?: "", pass = p["xtreamPass"] as? String ?: "")
                "M3U_URL" -> Source(newId(), name, "m3u", url = p["url"] as? String ?: return@mapNotNull null)
                "M3U_FILE" -> (p["url"] as? String)?.takeIf { File(it).isFile }?.let { Source(newId(), name, "file", url = it) }
                else -> null // Stalker portals and phone-only files aren't supported on PC yet
            }?.copy(epgUrl = p["epgUrl"] as? String ?: "", userAgent = p["userAgent"] as? String ?: "")
            s?.also { newIds[oldId] = it.id }
        }
        val favorites = rows("favorite").mapNotNull { f ->
            val pid = newIds[(f["playlistId"] as? Number)?.toLong()] ?: return@mapNotNull null
            "$pid|${f["stableKey"] as? String ?: return@mapNotNull null}"
        }
        if (sources.isEmpty()) error("No playlists in this backup that the PC version can use")
        return sources to favorites
    }

    private fun newId() = java.util.UUID.randomUUID().toString()
}
