package app.vivate.desktop

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val FAVORITES = "\u0001favorites"
const val ALL = "\u0001all"

/** The whole app's state: sources, channels, guide, what plays and what the screen shows. */
class AppState(private val scope: CoroutineScope) {
    var config by mutableStateOf(Store.load())
        private set
    var channels by mutableStateOf<List<Channel>>(emptyList())
        private set
    var guide by mutableStateOf<Map<String, List<Programme>>>(emptyMap())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    var group by mutableStateOf(config.lastGroup ?: ALL)
    var current by mutableStateOf<Channel?>(null)
        private set
    var selected by mutableStateOf(0)
    var fullscreen by mutableStateOf(false)
    var showSettings by mutableStateOf(config.sources.isEmpty())
    var search by mutableStateOf("")
    var typedNumber by mutableStateOf("")
        private set

    val active: Source? get() = config.sources.firstOrNull { it.id == config.activeId } ?: config.sources.firstOrNull()

    val groups by derivedStateOf {
        channels.groupBy { it.group }.map { (g, list) -> g to list.size }
    }

    val shown by derivedStateOf {
        val src = active?.id
        val base = when (group) {
            ALL -> channels
            FAVORITES -> channels.filter { "$src|${it.key}" in config.favorites }
            else -> channels.filter { it.group == group }
        }
        val q = search.trim()
        if (q.isEmpty()) base else {
            val words = fold(q).split(' ').filter { it.isNotEmpty() }
            base.filter { c -> val n = fold(c.name); words.all { it in n } }
        }
    }

    fun update(transform: (Config) -> Config) {
        config = transform(config)
        Store.save(config)
    }

    fun isFavorite(c: Channel) = "${active?.id}|${c.key}" in config.favorites

    fun toggleFavorite(c: Channel) {
        val k = "${active?.id}|${c.key}"
        update { it.copy(favorites = if (k in it.favorites) it.favorites - k else it.favorites + k) }
    }

    fun pickGroup(g: String) {
        group = g
        selected = 0
        update { it.copy(lastGroup = g) }
    }

    private var loadJob: Job? = null

    /** Loads the active source's channels, then its guide in the background. */
    fun reload() {
        val s = active ?: run { channels = emptyList(); return }
        loadJob?.cancel()
        loadJob = scope.launch {
            loading = true
            error = null
            val result = withContext(Dispatchers.IO) { runCatching { Loader.channels(s) } }
            loading = false
            result.onFailure { error = "Couldn't load ${s.name}: ${it.message ?: it.javaClass.simpleName}" }
            val list = result.getOrDefault(emptyList())
            channels = list
            if (group != ALL && group != FAVORITES && list.none { it.group == group }) group = ALL
            val last = config.lastChannel?.let { k -> list.firstOrNull { "${s.id}|${it.key}" == k } }
            if (last != null && current == null) { play(last); selected = shown.indexOf(last).coerceAtLeast(0) }
            loadGuide(s, list)
        }
    }

    private fun loadGuide(s: Source, list: List<Channel>) {
        val url = Loader.guideUrl(s) ?: return
        val ids = list.mapNotNull { it.epgId?.takeIf { id -> id.isNotBlank() } }.toSet()
        if (ids.isEmpty()) return
        scope.launch {
            val g = withContext(Dispatchers.IO) { runCatching { Loader.guide(url, ids) }.getOrNull() }
            if (g != null && active?.id == s.id) guide = g
        }
    }

    fun programmes(c: Channel): List<Programme> = c.epgId?.lowercase()?.let { guide[it] }.orEmpty()

    fun nowNext(c: Channel, now: Long): Pair<Programme?, Programme?> {
        val list = programmes(c)
        val i = list.indexOfFirst { it.start <= now && now < it.stop }
        return if (i < 0) null to list.firstOrNull { it.start > now } else list[i] to list.getOrNull(i + 1)
    }

    fun play(c: Channel) {
        current = c
        Player.play(c)
        update { it.copy(lastChannel = "${active?.id}|${c.key}") }
    }

    /** Next or previous channel in the list on screen, going round at the ends. */
    fun zap(forward: Boolean) {
        val list = shown
        if (list.isEmpty()) return
        val i = list.indexOf(current)
        val next = if (i < 0) 0 else (i + if (forward) 1 else -1).mod(list.size)
        selected = next
        play(list[next])
    }

    fun move(delta: Int) {
        val n = shown.size
        if (n == 0) return
        selected = (selected + delta).mod(n)
    }

    fun activate() {
        val c = shown.getOrNull(selected) ?: return
        if (c == current) fullscreen = !fullscreen else play(c)
    }

    private var numberJob: Job? = null

    /** Number keys: typed digits pick the channel with that number after a short pause. */
    fun digit(d: Char) {
        typedNumber = (typedNumber + d).takeLast(5)
        numberJob?.cancel()
        numberJob = scope.launch {
            delay(1_300)
            val n = typedNumber.toIntOrNull()
            typedNumber = ""
            val c = channels.firstOrNull { it.number == n } ?: return@launch
            if (c !in shown) { group = ALL; search = "" }
            selected = shown.indexOf(c).coerceAtLeast(0)
            play(c)
        }
    }

    fun setActive(id: String) {
        if (id == active?.id) return
        Player.stop()
        current = null
        guide = emptyMap()
        group = ALL
        selected = 0
        update { it.copy(activeId = id, lastGroup = ALL) }
        reload()
    }

    fun addSource(s: Source) {
        update { it.copy(sources = it.sources + s, activeId = s.id) }
        current = null
        guide = emptyMap()
        group = ALL
        reload()
    }

    /** Adds the playlists and favourites of a backup (Android or PC); returns a message for the viewer. */
    fun restore(file: java.io.File): String = runCatching {
        val (sources, favs) = Backup.read(file)
        update { c -> c.copy(sources = c.sources + sources, favorites = (c.favorites + favs).distinct(), activeId = c.activeId ?: sources.first().id) }
        reload()
        "Restored ${sources.size} playlist(s) and ${favs.size} favourite(s)."
    }.getOrElse { it.message ?: "Couldn't read that backup" }

    fun backup(file: java.io.File): String = runCatching { Backup.export(config, file); "Saved to ${file.name}" }.getOrElse { it.message ?: "Couldn't save" }

    fun removeSource(id: String) {
        val wasActive = active?.id == id
        update { c -> c.copy(sources = c.sources.filter { it.id != id }, favorites = c.favorites.filterNot { it.startsWith("$id|") }, activeId = if (c.activeId == id) null else c.activeId) }
        if (wasActive) { Player.stop(); current = null; guide = emptyMap(); reload() }
    }

    companion object {
        fun fold(s: String): String = java.text.Normalizer.normalize(s.lowercase().replace('ł', 'l'), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
    }
}
