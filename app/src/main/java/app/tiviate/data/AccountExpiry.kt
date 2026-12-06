package app.tiviate.data

import app.tiviate.data.db.PlaylistType
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Tiviate Mod: the provider accounts' state, asked of each Xtream account at start and every 6 hours: the one that
 * runs out soonest (for the side menu), and the accounts that can't play now (expired, banned, disabled), which the
 * player skips straight to a backup account for.
 */
object AccountExpiry {
    data class Soonest(val playlistName: String, val atMs: Long)

    private val _soonest = MutableStateFlow<Soonest?>(null)
    val soonest: StateFlow<Soonest?> = _soonest

    private val _unusable = MutableStateFlow<Set<Long>>(emptySet())
    /** Playlist ids whose account says it can't play (expired, banned, disabled). */
    val unusable: StateFlow<Set<Long>> = _unusable

    suspend fun run(graph: app.tiviate.AppGraph) {
        delay(5_000) // after the start-up work
        while (true) {
            runCatching { refresh(graph) }
            delay(6 * 3_600_000L)
        }
    }

    suspend fun refresh(graph: app.tiviate.AppGraph) {
        val now = System.currentTimeMillis()
        val found = ArrayList<Soonest>()
        val bad = HashSet<Long>()
        for (p in graph.db.playlists().all()) {
            if (!p.enabled || p.type != PlaylistType.XTREAM) continue
            val a = graph.playlists.xtreamAccount(p.id) ?: continue
            val exp = a.expiresAtMs?.takeIf { it > 0 }
            if (exp != null) found += Soonest(p.name, exp)
            val status = a.status.orEmpty().lowercase()
            if ((exp != null && exp < now) || status.contains("expired") || status.contains("banned") || status.contains("disabled")) bad += p.id
        }
        _soonest.value = found.minByOrNull { it.atMs }
        _unusable.value = bad
    }
}
