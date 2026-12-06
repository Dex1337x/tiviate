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

    fun of(key: String?): String = when {
        key == null -> LIVE
        key.startsWith("addon:") -> ADDON
        key.startsWith("movie:") || key.startsWith("episode:") || key.startsWith("recording:") -> VOD
        else -> LIVE
    }

    /** The player chosen for [kind], or null to follow the main Player setting. Addons use VLC unless changed. */
    fun choice(prefs: SharedPreferences, kind: String): PlayerChoice? {
        val stored = prefs.getString("player_for_$kind", if (kind == ADDON) PlayerChoice.VLC.name else null) ?: return null
        if (stored == "SAME") return null
        return runCatching { PlayerChoice.valueOf(stored) }.getOrNull()
    }

    fun set(prefs: SharedPreferences, kind: String, choice: PlayerChoice?) {
        prefs.edit().putString("player_for_$kind", choice?.name ?: "SAME").apply()
    }

    /** Forgets the player each channel or title fell back to, so every one starts again from its kind's player. */
    fun forgetRemembered(prefs: SharedPreferences) {
        val keep = listOf("engine_enabled_", "player_for_", "vlc_hw_")
        prefs.edit().apply { prefs.all.keys.filter { k -> keep.none { k.startsWith(it) } }.forEach { remove(it) } }.apply()
    }
}
