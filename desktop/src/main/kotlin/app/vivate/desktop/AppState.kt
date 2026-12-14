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
const val RECENT = "\u0001recent"

enum class Screen { LIVE, GUIDE, MOVIES, SERIES, MULTI, ADDONS, SPORTS }

/** The whole app's state: sources, channels, guide, what plays and what the screen shows. */
class AppState(private val scope: CoroutineScope) {
    var config by mutableStateOf(Store.load())
        private set
    var channels by mutableStateOf<List<Channel>>(emptyList())
        private set
    var guide by mutableStateOf(Guide(emptyMap(), emptyMap()))
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    var screen by mutableStateOf(Screen.LIVE)
    var group by mutableStateOf(config.lastGroup ?: ALL)
    var current by mutableStateOf<Channel?>(null)
        private set
    var playingVod by mutableStateOf<String?>(null)
    var selected by mutableStateOf(0)
    var fullscreen by mutableStateOf(false)
    /** Vivate: the guide was opened from fullscreen video (Back can go straight back to it). */
    var guideFromVideo by mutableStateOf(false)

    /** Vivate: the key of a film or series of the playlist in use, for My Library, watched and hidden. */
    fun vodKey(v: Vod) = "${active?.id}|${if (v.series) "s" else "m"}${v.id}"
    fun toggle(list: (Config) -> List<String>, set: (Config, List<String>) -> Config, key: String) =
        update { c -> val l = list(c); set(c, if (key in l) l - key else l + key) }
    /** Vivate: a short message over the video (sound, subtitles, sleep timer…), and when it was shown. */
    var toast by mutableStateOf<Pair<String, Long>?>(null)
    fun say(text: String) { toast = text to System.currentTimeMillis() }
    /** Sleep timer: playback stops at this time (ms), or 0. */
    var sleepAt by mutableStateOf(0L)
    fun cycleSleep() {
        val steps = listOf(0, 15, 30, 60, 90, 120)
        val left = if (sleepAt == 0L) 0 else ((sleepAt - System.currentTimeMillis()) / 60_000).toInt()
        val next = steps.firstOrNull { it > left + 1 } ?: 0
        sleepAt = if (next == 0) 0 else System.currentTimeMillis() + next * 60_000L
        say(if (next == 0) "Sleep timer off" else "Stops in $next minutes")
    }
    var showSettings by mutableStateOf(config.sources.isEmpty())
    var search by mutableStateOf("")
    var typedNumber by mutableStateOf("")
        private set
    var banner by mutableStateOf(0L) // when the zap banner was last asked for
    /** The time the lists show (now/next and progress), moved on twice a minute: one redraw, not one per row. */
    var minute by mutableStateOf(System.currentTimeMillis())
        private set
    var logoVersion by mutableStateOf(0)
        private set

    var movies by mutableStateOf<List<Vod>>(emptyList())
        private set
    var series by mutableStateOf<List<Vod>>(emptyList())
        private set

    init {
        LogoFolder.index(config.logoFolder)
        scope.launch { while (true) { delay(30_000); minute = System.currentTimeMillis() } }
        scope.launch { while (true) { delay(10_000); saveProgress() } }
        // Vivate: the guide again every few hours (Settings → Channels → Update the guide every).
        scope.launch { while (true) { delay(config.guideEveryHours.coerceAtLeast(1) * 3_600_000L); active?.let { s -> if (channels.isNotEmpty()) loadGuide(s, channels) } } }
        // Reminders: a minute before the programme starts.
        scope.launch {
            while (true) {
                delay(15_000)
                val now = System.currentTimeMillis()
                val due = config.reminders.filter { (it.split('|').getOrNull(2)?.toLongOrNull() ?: Long.MAX_VALUE) <= now + 60_000L }
                if (due.isNotEmpty()) {
                    update { it.copy(reminders = it.reminders - due.toSet()) }
                    due.lastOrNull()?.split('|', limit = 4)?.let { (src, key, _, title) ->
                        if (src == active?.id) channels.firstOrNull { it.key == key }?.let { ch -> reminderDue = ch to title }
                    }
                }
            }
        }
        scope.launch { Player.state.collect { if (it.error != null && playingVod != null) tryNextArchive() } }
        scope.launch { while (true) { delay(5_000); if (sleepAt in 1..System.currentTimeMillis()) { sleepAt = 0; saveProgress(); Player.stop(); fullscreen = false } } }
    }

    val active: Source? get() = config.sources.firstOrNull { it.id == config.activeId } ?: config.sources.firstOrNull()

    private val favoriteSet by derivedStateOf { config.favorites.toHashSet() }
    private val hiddenSet by derivedStateOf { config.hiddenGroups.toHashSet() }
    private val byKey by derivedStateOf { channels.associateBy { it.key } }

    /** Groups in playlist order with their sizes (hidden ones left out). */
    val groups by derivedStateOf {
        val src = active?.id
        channels.groupBy { it.group }.filterKeys { "$src|$it" !in hiddenSet }.map { (g, list) -> g to list.size }
    }
    val allGroups by derivedStateOf { channels.map { it.group }.distinct() }

    val favoriteCount by derivedStateOf { val src = active?.id; config.favorites.count { it.startsWith("$src|") } }

    val shown by derivedStateOf {
        val src = active?.id
        val q = search.trim()
        if (q.isNotEmpty()) {
            val words = fold(q).split(' ').filter { it.isNotEmpty() }
            return@derivedStateOf channels.filter { c -> val n = fold(c.name); words.all { it in n } }
        }
        val visible = if (hiddenSet.isEmpty()) channels else channels.filter { "$src|${it.group}" !in hiddenSet }
        // Vivate: Settings → Channels → Sort channels.
        fun sorted(l: List<Channel>) = when (config.sortChannels) {
            "NAME" -> l.sortedBy { fold(it.name) }
            "NUMBER" -> l.sortedBy { it.number }
            else -> l
        }
        when (group) {
            ALL -> sorted(visible)
            FAVORITES -> config.favorites.mapNotNull { f -> if (!f.startsWith("$src|")) null else byKey[f.substringAfter('|')] }
            RECENT -> config.recent.mapNotNull { f -> if (!f.startsWith("$src|")) null else byKey[f.substringAfter('|')] }
            else -> sorted(visible.filter { it.group == group })
        }
    }

    /** The number shown for a channel: its own, or its place in the group when "Number every group from 1" is on. */
    fun numberOf(c: Channel, index: Int): Int = if (config.numberEachGroup && group != ALL && search.isBlank()) index + 1 else c.number

    fun update(transform: (Config) -> Config) {
        config = transform(config)
        Store.save(config)
    }

    fun isFavorite(c: Channel) = "${active?.id}|${c.key}" in favoriteSet

    fun toggleFavorite(c: Channel) {
        val k = "${active?.id}|${c.key}"
        update { it.copy(favorites = if (k in it.favorites) it.favorites - k else it.favorites + k) }
    }

    fun toggleHidden(g: String) {
        val k = "${active?.id}|$g"
        update { it.copy(hiddenGroups = if (k in it.hiddenGroups) it.hiddenGroups - k else it.hiddenGroups + k) }
        if (group == g) group = ALL
    }
    fun isHidden(g: String) = "${active?.id}|$g" in hiddenSet

    fun pickGroup(g: String) {
        group = g
        selected = 0
        search = ""
        update { it.copy(lastGroup = g) }
    }

    /** The logo to show: logos folder first, then (by choice) the guide's icon, then the playlist's. */
    fun logoOf(c: Channel): String? {
        LogoFolder.find(c)?.let { return it }
        val guideIcon = c.epgId?.lowercase()?.let { guide.icons[it] }
        return if (config.guideLogosFirst) guideIcon ?: c.logo else c.logo ?: guideIcon
    }

    private var loadJob: Job? = null

    /** Loads the active source's channels, then its guide and films in the background. */
    fun reload() {
        val s = active ?: run { channels = emptyList(); return }
        loadJob?.cancel()
        loadJob = scope.launch {
            loading = true
            error = null
            val result = withContext(Dispatchers.IO) { runCatching { Loader.channels(s) } }
            loading = false
            result.onFailure { error = "Couldn't load ${s.name}: ${it.message ?: it.javaClass.simpleName}" }
            // Vivate: "Tidier channel names" drops country tags like "UK:", "|PL|", "[DE]".
            val list = result.getOrDefault(emptyList()).let { l -> if (config.tidyNames) l.map { it.copy(name = tidy(it.name)) } else l }
            channels = list
            if (group !in setOf(ALL, FAVORITES, RECENT) && list.none { it.group == group }) group = ALL
            val last = config.lastChannel?.let { k -> list.firstOrNull { "${s.id}|${it.key}" == k } }
            if (last != null && current == null && config.playLastOnStart) {
                play(last)
                selected = shown.indexOf(last).coerceAtLeast(0)
                if (config.startFullscreen) fullscreen = true
            }
            if (config.loadGuide) loadGuide(s, list)
            if (config.loadMovies && s.kind == "xtream") {
                launch { val m = withContext(Dispatchers.IO) { runCatching { Loader.vod(s, false) }.getOrDefault(emptyList()) }; if (active?.id == s.id) movies = m }
                launch { val m = withContext(Dispatchers.IO) { runCatching { Loader.vod(s, true) }.getOrDefault(emptyList()) }; if (active?.id == s.id) series = m }
            } else { movies = emptyList(); series = emptyList() }
        }
    }

    /** Vivate: guide (EPG) loading state for Settings: "" when fine, else what went wrong. */
    var guideStatus by mutableStateOf("")

    private fun loadGuide(s: Source, list: List<Channel>) {
        // Guide links for all playlists come first, then the playlist's own.
        val urls = (config.guides.map { it.trim() }.filter { it.isNotEmpty() } + Loader.guideUrls(s, config.onlyMyGuides)).distinct()
        if (urls.isEmpty()) { guideStatus = "No guide link: add one under Settings → Playlists → TV guide"; return }
        val ids = list.mapNotNull { it.epgId?.takeIf { id -> id.isNotBlank() } }.toSet()
        if (ids.isEmpty()) { guideStatus = "The playlist's channels have no guide ids (tvg-id)"; return }
        scope.launch {
            val progs = HashMap<String, List<Programme>>()
            val icons = HashMap<String, String>()
            val errors = ArrayList<String>()
            for (u in urls) {
                val g = withContext(Dispatchers.IO) { runCatching { Loader.guide(u, ids) } }
                g.onSuccess { r -> r.programmes.forEach { (k, v) -> progs.putIfAbsent(k, v) }; r.icons.forEach { (k, v) -> icons.putIfAbsent(k, v) } }
                    .onFailure { errors += u.substringAfter("://").substringBefore('/') + ": " + (it.message ?: "failed") }
            }
            if (active?.id == s.id) {
                guide = Guide(progs, icons)
                guideStatus = if (errors.isEmpty()) "${progs.size} channels with listings" else "${progs.size} channels with listings · " + errors.joinToString("; ")
            }
        }
    }

    /** Vivate: saves changes to a playlist (name, links, guide links, user agent), then reloads it. */
    fun updateSource(s: Source) {
        update { c -> c.copy(sources = c.sources.map { if (it.id == s.id) s else it }) }
        if (active?.id == s.id) reload()
    }

    fun programmes(c: Channel): List<Programme> = c.epgId?.lowercase()?.let { guide.programmes[it] }.orEmpty()

    fun nowNext(c: Channel, now: Long): Pair<Programme?, Programme?> {
        val list = programmes(c)
        if (list.isEmpty()) return null to null
        // Binary search: a guide holds hundreds of programmes per channel.
        var lo = 0; var hi = list.size - 1; var i = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val p = list[mid]
            when {
                now < p.start -> hi = mid - 1
                now >= p.stop -> lo = mid + 1
                else -> { i = mid; break }
            }
        }
        return if (i < 0) null to list.getOrNull(lo) else list[i] to list.getOrNull(i + 1)
    }

    /** Vivate: the film or episode playing, for Continue watching. */
    private var vodPlaying: VodProgress? = null

    /** Saves where the film or episode is (every 10 s and when something else starts); near the end counts as watched. */
    fun saveProgress() {
        val v = vodPlaying ?: return
        val (pos, len) = Player.position() ?: return
        val finished = pos >= len * 95 / 100
        val baseKey = v.key.substringBefore(":e")
        update { c ->
            val rest = c.progress.filter { it.key != v.key }
            if (finished) c.copy(progress = rest, watched = if (baseKey in c.watched || v.key.contains(":e")) c.watched else c.watched + baseKey)
            else c.copy(progress = (listOf(v.copy(positionMs = pos, durationMs = len, updatedAt = System.currentTimeMillis())) + rest).take(40))
        }
    }

    /** Vivate: a channel waiting for the PIN (its group is locked), and when the PIN was last right. */
    var pinFor by mutableStateOf<Channel?>(null)
    private var unlockedAt = 0L
    fun locked(c: Channel) = config.pinHash != null && "${active?.id}|${c.group}" in config.lockedGroups &&
        System.currentTimeMillis() - unlockedAt > 10 * 60_000L
    fun pinMatches(pin: String) = config.pinHash != null && hashPin(pin, config.pinSalt) == config.pinHash
    fun unlock(pin: String): Boolean = pinMatches(pin).also { if (it) { unlockedAt = System.currentTimeMillis(); pinFor?.let { c -> pinFor = null; play(c) } } }
    fun setPin(pin: String?) {
        val salt = java.util.UUID.randomUUID().toString()
        update { it.copy(pinHash = pin?.let { p -> hashPin(p, salt) }, pinSalt = salt) }
    }

    fun play(c: Channel) {
        if (locked(c)) { pinFor = c; return }
        saveProgress()
        vodPlaying = null
        current = c
        playingVod = null
        Player.play(c.url, c.userAgent, c.referrer, config)
        banner = System.currentTimeMillis()
        val k = "${active?.id}|${c.key}"
        update { it.copy(lastChannel = k, recent = (listOf(k) + it.recent.filter { r -> r != k }).take(30)) }
    }

    fun playUrl(title: String, url: String, key: String? = null, poster: String? = null, startMs: Long = 0) {
        saveProgress()
        playingVod = title
        vodPlaying = key?.let { VodProgress(it, title, poster, url, startMs, 0, System.currentTimeMillis()) }
        Player.play(url, null, null, config, startMs)
        fullscreen = true
    }

    /** Vivate: archive links still to try for the catch-up programme playing (the next one when one fails). */
    private var archiveLinks: List<Pair<String, String>> = emptyList()

    /** Plays an aired programme from the archive: Xtream's timeshift, or the forms other servers use. */
    fun playArchive(c: Channel, p: Programme) {
        if (locked(c)) { pinFor = c; return }
        val xtream = active?.kind == "xtream"
        val urls = app.tiviate.core.catchup.Catchup.urls(if (xtream) "xc" else "auto", null, c.url, p.start, p.stop, System.currentTimeMillis())
        if (urls.isEmpty()) { say("No archive for this channel"); return }
        current = c
        archiveLinks = urls.drop(1).map { "${c.name} · ${p.title}" to it }
        playUrl("${c.name} · ${p.title}", urls.first())
        say("From the archive: ${p.title}")
    }

    /** Called when playback fails: the next archive link, if any; true when one was tried. */
    fun tryNextArchive(): Boolean {
        val (title, url) = archiveLinks.firstOrNull() ?: return false
        archiveLinks = archiveLinks.drop(1)
        playUrl(title, url)
        return true
    }

    /** Vivate: a reminder that is due: the channel and the programme's title (Watch / Dismiss). */
    var reminderDue by mutableStateOf<Pair<Channel, String>?>(null)

    fun remind(c: Channel, p: Programme) {
        val r = "${active?.id}|${c.key}|${p.start}|${p.title.replace("|", " ")}"
        update { cfg -> cfg.copy(reminders = if (r in cfg.reminders) cfg.reminders - r else cfg.reminders + r) }
        say(if (r in config.reminders) "Reminder set: ${p.title}" else "Reminder removed")
    }

    fun record(c: Channel, p: Programme?) {
        val start = p?.start ?: System.currentTimeMillis()
        val end = p?.stop ?: (System.currentTimeMillis() + 3_600_000L)
        say("Recording to " + Recorder.schedule(c, p?.title ?: c.name, start, end, config))
    }

    fun progressOf(key: String) = config.progress.firstOrNull { it.key == key }

    /** Next or previous channel in the list on screen, going round at the ends. */
    fun zap(direction: Boolean) {
        // Vivate: "Swap channel up and down".
        val forward = direction != config.swapUpDown
        val list = shown
        if (list.isEmpty()) return
        val i = list.indexOf(current)
        val next = if (i < 0) 0 else (i + if (forward) 1 else -1).mod(list.size)
        selected = next
        play(list[next])
    }

    /** Back to the channel watched before this one. */
    fun previous() {
        val src = active?.id ?: return
        val prev = config.recent.drop(1).firstOrNull { it.startsWith("$src|") }?.let { byKey[it.substringAfter('|')] } ?: return
        play(prev)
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
            if (n == null) return@launch
            val inGroup = if (config.numberEachGroup && group != ALL) shown.getOrNull(n - 1) else null
            val c = inGroup ?: channels.firstOrNull { it.number == n } ?: return@launch
            if (c !in shown) { group = ALL; search = "" }
            selected = shown.indexOf(c).coerceAtLeast(0)
            play(c)
        }
    }

    fun setActive(id: String) {
        if (id == active?.id) return
        Player.stop()
        current = null
        guide = Guide(emptyMap(), emptyMap())
        group = ALL
        selected = 0
        update { it.copy(activeId = id, lastGroup = ALL) }
        reload()
    }

    fun addSource(s: Source) {
        update { it.copy(sources = it.sources + s, activeId = s.id) }
        current = null
        guide = Guide(emptyMap(), emptyMap())
        group = ALL
        reload()
    }

    fun removeSource(id: String) {
        val wasActive = active?.id == id
        update { c -> c.copy(sources = c.sources.filter { it.id != id }, favorites = c.favorites.filterNot { it.startsWith("$id|") }, activeId = if (c.activeId == id) null else c.activeId) }
        if (wasActive) { Player.stop(); current = null; guide = Guide(emptyMap(), emptyMap()); reload() }
    }

    fun setLogoFolder(path: String?) {
        update { it.copy(logoFolder = path) }
        scope.launch {
            withContext(Dispatchers.IO) { LogoFolder.index(path) }
            logoVersion++
        }
    }

    /** Adds the playlists and favourites of a backup (Android or PC); returns a message for the viewer. */
    fun restore(file: java.io.File): String = runCatching {
        val (sources, favs) = Backup.read(file)
        update { c -> c.copy(sources = c.sources + sources, favorites = (c.favorites + favs).distinct(), activeId = c.activeId ?: sources.first().id) }
        reload()
        "Restored ${sources.size} playlist(s) and ${favs.size} favourite(s)."
    }.getOrElse { it.message ?: "Couldn't read that backup" }

    fun backup(file: java.io.File): String = runCatching { Backup.export(config, file); "Saved to ${file.name}" }.getOrElse { it.message ?: "Couldn't save" }

    companion object {
        private val marks = Regex("\\p{M}+")
        fun fold(s: String): String = java.text.Normalizer.normalize(s.lowercase().replace('ł', 'l'), java.text.Normalizer.Form.NFD).replace(marks, "")
    }
}

fun hashPin(pin: String, salt: String): String =
    java.security.MessageDigest.getInstance("SHA-256").digest((salt + ":" + pin).toByteArray()).joinToString("") { "%02x".format(it) }

/** "UK: BBC One", "|PL| TVP 1", "[DE] ZDF", "PL - Polsat" → the name without the country tag. */
fun tidy(name: String): String =
    name.replace(Regex("""^\s*(\[[A-Za-z]{2,4}]|\|[A-Za-z]{2,4}\||[A-Z]{2,4}\s*[:|\-–])\s*"""), "").trim().ifBlank { name }
