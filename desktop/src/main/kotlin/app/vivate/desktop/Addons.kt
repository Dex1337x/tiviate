package app.vivate.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Vivate Desktop: Stremio-style addons, as on Android: a manifest link adds the addon's catalogs (films, series);
 * a title plays the first direct (http) stream an addon gives for it. Torrent streams are left out on the PC.
 */
object Addons {
    data class Catalog(val base: String, val addon: String, val type: String, val id: String, val name: String, val search: Boolean)
    data class Meta(val id: String, val type: String, val name: String, val poster: String?)
    data class Video(val id: String, val season: Int, val episode: Int, val title: String)

    /** "stremio://x/manifest.json" or ".../manifest.json" → the addon's base link. */
    fun base(link: String) = link.trim().replace(Regex("^stremio://"), "https://").removeSuffix("/manifest.json").removeSuffix("/")

    private fun get(url: String): JSONObject = Loader.http.newCall(Request.Builder().url(url).header("User-Agent", Loader.UA).build()).execute().use { r ->
        check(r.isSuccessful) { "HTTP ${r.code}" }
        JSONObject(r.body.string())
    }

    suspend fun catalogs(links: List<String>): List<Catalog> = withContext(Dispatchers.IO) {
        links.flatMap { link ->
            runCatching {
                val b = base(link)
                val m = get("$b/manifest.json")
                val arr = m.optJSONArray("catalogs") ?: return@runCatching emptyList()
                (0 until arr.length()).map { arr.getJSONObject(it) }.filter { it.optString("type") in setOf("movie", "series") }.map { c ->
                    val extra = c.optJSONArray("extra")
                    val search = extra != null && (0 until extra.length()).any { extra.optJSONObject(it)?.optString("name") == "search" }
                    Catalog(b, m.optString("name", "Addon"), c.getString("type"), c.getString("id"), c.optString("name", c.getString("id")), search)
                }
            }.getOrDefault(emptyList())
        }
    }

    suspend fun titles(c: Catalog, query: String = ""): List<Meta> = withContext(Dispatchers.IO) {
        runCatching {
            val extra = if (query.isBlank()) "" else "/search=" + URLEncoder.encode(query, "UTF-8").replace("+", "%20")
            val arr = get("${c.base}/catalog/${c.type}/${c.id}$extra.json").optJSONArray("metas") ?: return@runCatching emptyList()
            (0 until arr.length()).map { arr.getJSONObject(it) }.map { Meta(it.getString("id"), it.optString("type", c.type), it.optString("name"), it.optString("poster").ifBlank { null }) }
        }.getOrDefault(emptyList())
    }

    suspend fun episodes(base: String, m: Meta): List<Video> = withContext(Dispatchers.IO) {
        runCatching {
            val arr = get("$base/meta/series/${m.id}.json").getJSONObject("meta").optJSONArray("videos") ?: return@runCatching emptyList()
            (0 until arr.length()).map { arr.getJSONObject(it) }.map { Video(it.getString("id"), it.optInt("season"), it.optInt("episode", it.optInt("number")), it.optString("title", it.optString("name"))) }
                .sortedWith(compareBy({ it.season }, { it.episode }))
        }.getOrDefault(emptyList())
    }

    /** The first http(s) stream any addon gives for [type]/[id]; with [p2p], a torrent one too (played as it downloads). */
    suspend fun stream(links: List<String>, type: String, id: String, p2p: Boolean = false): String? = withContext(Dispatchers.IO) {
        var torrent: JSONObject? = null
        for (l in links) {
            val url = runCatching {
                val arr = get("${base(l)}/stream/$type/$id.json").optJSONArray("streams") ?: return@runCatching null
                val all = (0 until arr.length()).map { arr.getJSONObject(it) }
                if (torrent == null) torrent = all.firstOrNull { it.optString("infoHash").isNotBlank() }
                all.firstNotNullOfOrNull { s -> s.optString("url").takeIf { it.startsWith("http") } }
            }.getOrNull()
            if (url != null) return@withContext url
        }
        val t = torrent?.takeIf { p2p } ?: return@withContext null
        val sources = t.optJSONArray("sources")
        val trackers = (0 until (sources?.length() ?: 0)).mapNotNull { sources!!.optString(it).takeIf { s -> s.startsWith("tracker:") }?.removePrefix("tracker:") }
        TorrentStream.open(java.io.File(Store.dir, "cache"), t.getString("infoHash"), t.optInt("fileIdx", -1).takeIf { it >= 0 }, trackers)
    }
}

@Composable
fun AddonsScreen(app: AppState) {
    val scope = rememberCoroutineScope()
    val links = app.config.addons
    var catalogs by remember(links) { mutableStateOf<List<Addons.Catalog>>(emptyList()) }
    var chosen by remember { mutableStateOf<Addons.Catalog?>(null) }
    var titles by remember { mutableStateOf<List<Addons.Meta>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var series by remember { mutableStateOf<Pair<Addons.Catalog, Addons.Meta>?>(null) }
    var episodes by remember { mutableStateOf<List<Addons.Video>>(emptyList()) }
    LaunchedEffect(links) { catalogs = Addons.catalogs(links); chosen = catalogs.firstOrNull() }
    LaunchedEffect(chosen, query) {
        val c = chosen ?: return@LaunchedEffect
        if (query.isNotBlank()) kotlinx.coroutines.delay(400)
        titles = if (query.isBlank()) Addons.titles(c) else catalogs.filter { it.search }.flatMap { Addons.titles(it, query) }.distinctBy { it.type + it.id }
    }
    fun play(type: String, id: String, title: String) = scope.launch {
        app.say("Looking for a stream…")
        val url = runCatching { Addons.stream(links, type, id, app.config.p2p) }.getOrElse { app.say(it.message ?: "Couldn't start it"); return@launch }
        if (url == null) app.say("No direct stream for this title") else app.playUrl(title, url, "addon|$type|$id", null)
    }
    if (links.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Add an addon in Settings → Addons (a manifest.json or stremio:// link).", style = TextStyle(color = C.TextSecondary, fontSize = 16.sp))
        }
        return
    }
    val s = series
    if (s != null) {
        LaunchedEffect(s) { episodes = Addons.episodes(s.first.base, s.second) }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("← ${s.second.name}", Modifier.clickable { series = null }, style = TextStyle(color = C.Accent, fontSize = 20.sp, fontWeight = FontWeight.SemiBold))
            if (episodes.isEmpty()) Text("Loading episodes…", style = TextStyle(color = C.TextSecondary, fontSize = 15.sp))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(episodes, key = { it.id }) { e ->
                    Text("S${e.season} E${e.episode} · ${e.title}", Modifier.fillMaxWidth().clip(C.small).background(C.Surface).clickable { play("series", e.id, "${s.second.name} S${e.season}E${e.episode}") }.padding(12.dp),
                        style = TextStyle(color = C.Text, fontSize = 15.sp))
                }
            }
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Addons", Modifier.weight(1f), style = TextStyle(color = C.Accent, fontSize = 20.sp, fontWeight = FontWeight.SemiBold))
            Box(Modifier.width(300.dp).background(C.Surface, C.small).padding(horizontal = 12.dp, vertical = 8.dp)) {
                if (query.isEmpty()) Text("Search films and series", style = TextStyle(color = C.TextSecondary, fontSize = 14.sp))
                BasicTextField(query, { query = it }, singleLine = true, textStyle = TextStyle(color = C.Text, fontSize = 14.sp), cursorBrush = SolidColor(C.Accent), modifier = Modifier.fillMaxWidth())
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(catalogs, key = { it.base + it.type + it.id }) { c ->
                val on = c == chosen && query.isBlank()
                Text("${c.name} · ${c.addon}", Modifier.clip(C.small).background(if (on) C.Accent else C.Surface).clickable { chosen = c; query = "" }.padding(horizontal = 14.dp, vertical = 8.dp),
                    style = TextStyle(color = if (on) Color.White else C.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold))
            }
        }
        LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(titles, key = { it.type + it.id }) { m ->
                var f by remember(m.id) { mutableStateOf(false) }
                Column(Modifier.clip(C.small).onFocusChanged { f = it.isFocused }.border(3.dp, if (f) C.Accent else Color.Transparent, C.small).clickable {
                    if (m.type == "series") series = (chosen ?: catalogs.first()) to m else play("movie", m.id, m.name)
                }) {
                    Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(C.small).background(C.Raised), contentAlignment = Alignment.Center) {
                        val img = rememberImage(m.poster, 300)
                        if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        else Text(m.name.take(2).uppercase(), style = TextStyle(color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold))
                    }
                    Text((if (query.isNotBlank()) (if (m.type == "series") "Series · " else "Film · ") else "") + m.name, Modifier.padding(top = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.Text, fontSize = 13.sp))
                }
            }
        }
    }
}
