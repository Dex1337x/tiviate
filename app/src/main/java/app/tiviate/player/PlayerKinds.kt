package app.tiviate.player

import android.content.SharedPreferences
import app.tiviate.data.PlayerChoice

/**
 * Vivate: which player (and VLC hardware or software decoding) each kind of source uses. Live channels follow the
 * main Player setting; playlist films and series and addon sources can each have their own, because they often carry
 * audio (AC3, DTS, EAC3) or containers (MKV) that one player handles better than another.
 */
object PlayerKinds {
    const val LIVE = "live"
    const val VOD = "vod"
    const val ADDON = "addon"

    // Films and episodes reach the engine as "vod:<item key>" (PlayerController.playVod).
    fun of(raw: String?): String = when (val key = raw?.removePrefix("vod:")) {
        null -> LIVE
        else -> when {
            key.startsWith("addon:") -> ADDON
            key.startsWith("movie:") || key.startsWith("episode:") || key.startsWith("recording:") -> VOD
            raw!!.startsWith("vod:") -> VOD
            else -> LIVE
        }
    }

    /**
     * The player chosen for [kind], or null to follow the main Player setting. Films and series from addons start on
     * Media3: it uses the box's own HEVC, HDR and Dolby decoders, which 4K files need (VLC crashed on 4K HDR there).
     */
    fun choice(prefs: SharedPreferences, kind: String): PlayerChoice? {
        val stored = prefs.getString("player_for_$kind", if (kind == ADDON) PlayerChoice.MEDIA3.name else null) ?: return null
        if (stored == "SAME") return null
        return runCatching { PlayerChoice.valueOf(stored) }.getOrNull()
    }

    /** True when the viewer picked a player for [kind] themselves. */
    fun chosen(prefs: SharedPreferences, kind: String) = prefs.contains("player_for_$kind")

    /** 4K files (by their name): 2160p, 4K or UHD. */
    fun is4k(url: String?): Boolean = url != null && Regex("(?i)(2160p|\\b4k\\b|\\buhd\\b)").containsMatchIn(java.net.URLDecoder.decode(url, "UTF-8"))

    /** Once: films and episodes forget the player they last used, so the 4K/Media3 defaults apply to them. */
    fun migrate(prefs: SharedPreferences) {
        if (prefs.getBoolean("migrated_vod_players2", false)) return
        prefs.edit().apply {
            prefs.all.keys.filter { it.startsWith("vod:") || it.startsWith("addon:") || it.startsWith("movie:") || it.startsWith("episode:") }.forEach { remove(it) }
            putBoolean("migrated_vod_players2", true)
        }.apply()
    }

    fun set(prefs: SharedPreferences, kind: String, choice: PlayerChoice?) {
        prefs.edit().putString("player_for_$kind", choice?.name ?: "SAME").apply()
    }

    /** Forgets the player each channel or title fell back to, so every one starts again from its kind's player. */
    fun forgetRemembered(prefs: SharedPreferences) {
        val keep = listOf("engine_enabled_", "player_for_", "vlc_hw_", "migrated_")
        prefs.edit().apply { prefs.all.keys.filter { k -> keep.none { k.startsWith(it) } }.forEach { remove(it) } }.apply()
    }
}
