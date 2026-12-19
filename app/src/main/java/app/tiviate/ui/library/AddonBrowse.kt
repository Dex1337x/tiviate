package app.tiviate.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.runtime.collectAsState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.tv.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import app.tiviate.data.addons.Addons
import app.tiviate.ui.LocalGraph
import app.tiviate.ui.LocalNavigator
import app.tiviate.ui.Screen
import app.tiviate.ui.components.ActionButton
import app.tiviate.ui.components.FocusSurface
import app.tiviate.ui.components.RemoteImage
import app.tiviate.ui.components.TvTextField
import app.tiviate.ui.t
import app.tiviate.ui.theme.Tokens
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import androidx.compose.ui.focus.focusRequester

/**
 * Vivate: Movies or Series from the installed addons: their catalogs as chips, a poster grid, and search across
 * every searchable catalog. A title opens [AddonDetailsScreen].
 */
@Composable
fun AddonBrowse(series: Boolean, modifier: Modifier = Modifier) {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val type = if (series) "series" else "movie"
    val catalogs = remember(Addons.installed, type) {
        Addons.installed.flatMap { a -> a.catalogs.filter { it.type == type && !it.searchOnly }.map { a to it } }
    }
    val mem = AddonMemory.forType(type)
    var chosen by remember(type, catalogs) { mutableStateOf(catalogs.firstOrNull { (a, c) -> a.manifestUrl + c.id == mem.catalog } ?: catalogs.firstOrNull()) }
    var query by remember(type) { mutableStateOf(mem.query) }
    var titles by remember(type) { mutableStateOf(mem.titles) }
    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState(mem.firstItem)
    // Remembered for Back: catalog, search, titles and scroll place.
    LaunchedEffect(chosen, query) { mem.catalog = chosen?.let { (a, c) -> a.manifestUrl + c.id }; mem.query = query }
    LaunchedEffect(titles) { mem.titles = titles }
    LaunchedEffect(gridState) { androidx.compose.runtime.snapshotFlow { gridState.firstVisibleItemIndex }.collect { mem.firstItem = it } }
    var page by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val first = remember { androidx.compose.ui.focus.FocusRequester() }

    var firstLoad by remember(type) { mutableStateOf(mem.titles != null) }
    LaunchedEffect(chosen, query) {
        if (firstLoad) { firstLoad = false; return@LaunchedEffect } // coming back: keep what was there
        page = 0
        if (query.isBlank()) {
            titles = null
            titles = runCatching { chosen?.let { (a, c) -> Addons.catalog(graph.http, a, c) }.orEmpty() }.getOrDefault(emptyList())
            return@LaunchedEffect
        }
        // Vivate: search every addon at once; each one's results show as it answers (best matches first), and a
        // slow or broken addon (8 s at most) never holds up or wipes out the others. What was found for the last
        // letters stays on screen until new results come.
        kotlinx.coroutines.delay(450)
        val q = query.trim()
        val fuzzy = app.tiviate.data.FuzzyTitle.Query(q)
        // Vivate: a search looks through films and series alike (this tab's kind first when scores tie).
        val pairs = Addons.installed.flatMap { a -> a.catalogs.filter { (it.type == "movie" || it.type == "series") && it.searchable }.map { a to it } }
        if (pairs.isEmpty()) { titles = emptyList(); return@LaunchedEffect }
        var found = emptyList<Addons.Meta>()
        var answered = 0
        kotlinx.coroutines.coroutineScope {
            pairs.forEach { (a, c) ->
                launch {
                    val more = runCatching { kotlinx.coroutines.withTimeoutOrNull(8_000) { Addons.catalog(graph.http, a, c, search = q) } }.getOrNull().orEmpty()
                    answered++
                    found = (found + more).distinctBy { it.type + ":" + it.id }
                        .sortedWith(compareByDescending<Addons.Meta> { app.tiviate.data.FuzzyTitle.score(fuzzy, it.name) }.thenBy { if (it.type == type) 0 else 1 })
                    if (found.isNotEmpty() || answered == pairs.size) titles = found
                }
            }
        }
    }

    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (catalogs.isEmpty()) {
            Text(
                t("None of your addons has a catalog of this kind. Add addons in Settings → Addons."),
                style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.BodySize),
            )
            return@Column
        }
        // Continue watching: films and episodes started from addons, newest first (unfinished ones).
        val recent by remember(type) { graph.db.vod().recentProgress(-2L, "addon:$type:%") }.collectAsState(emptyList())
        val going = recent.filter { !it.finished && it.positionMs > 60_000 }
            .distinctBy { if (type == "series") it.itemKey.removePrefix("addon:$type:").substringBefore(':') else it.itemKey }
        // Vivate: hold OK (or long-press) on a Continue watching title to take it off the row.
        var removing by remember { mutableStateOf<Pair<String, String>?>(null) }
        var held by remember { mutableStateOf<(() -> Unit)?>(null) }
        removing?.let { (title, pattern) ->
            val scope = rememberCoroutineScope()
            app.tiviate.ui.player.ChoiceDialog(
                title,
                listOfNotNull(
                    held?.let { open -> app.tiviate.ui.player.Choice(if (type == "series") t("Choose episode") else t("Choose source"), true) { removing = null; open() } },
                    app.tiviate.ui.player.Choice(t("Remove from Continue watching"), false) { removing = null; scope.launch { graph.db.vod().deleteProgress(-2L, pattern) } },
                    app.tiviate.ui.player.Choice(t("Cancel"), false) { removing = null },
                ),
                tag = "remove_continue",
                onDismiss = { removing = null },
            )
        }
        // Vivate: the rows above scroll away with the titles (they used to push the grid off a TV screen).
        val header: @androidx.compose.runtime.Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (going.isNotEmpty() && query.isBlank()) {
                    Text(t("Continue watching"), style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(going, key = { it.itemKey }) { p ->
                            val raw = p.itemKey.removePrefix("addon:$type:")
                            // Episodes are "<show id>:<season>:<episode>"; the show opens on its page.
                            val id = if (type == "series" && raw.count { it == ':' } >= 2) raw.substringBeforeLast(':').substringBeforeLast(':') else raw
                            FocusSurface(
                                onClick = { nav.push(Screen.AddonDetails(type, id, p.title.substringBefore(" · "), p.poster)) },
                                onLongClick = {
                                    held = { nav.push(Screen.AddonDetails(type, id, p.title.substringBefore(" · "), p.poster)) }
                                    removing = p.title to (if (type == "series") "addon:$type:$id%" else p.itemKey)
                                },
                                modifier = Modifier.width(150.dp), container = Tokens.Surface, shape = Tokens.SmallShape,
                            ) {
                                Column {
                                    Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(Tokens.Raised)) { RemoteImage(p.poster, Modifier.fillMaxSize()) }
                                    Box(Modifier.fillMaxWidth().height(3.dp).background(Tokens.Raised)) {
                                        Box(Modifier.fillMaxHeight().fillMaxWidth((p.positionMs.toFloat() / p.durationMs.coerceAtLeast(1)).coerceIn(0f, 1f)).background(Tokens.Cyan))
                                    }
                                    Text(p.title, Modifier.padding(8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = Tokens.CaptionSize))
                                }
                            }
                        }
                    }
                }
                TvTextField(t("Search"), query, { query = it }, Modifier.fillMaxWidth(), tag = "addon_search", hint = t("Type a title…"), keyboardType = androidx.compose.ui.text.input.KeyboardType.Text, clearable = true)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(catalogs, key = { (a, c) -> a.manifestUrl + c.type + c.id }) { pair ->
                        val (a, c) = pair
                        val selected = pair == chosen && query.isBlank()
                        FocusSurface(
                            onClick = { chosen = pair; query = "" },
                            container = if (selected) Tokens.Selected else Tokens.Surface,
                            shape = Tokens.PillShape, scale = 1f,
                        ) {
                            Text("${c.name} · ${a.name}", Modifier.padding(horizontal = 14.dp, vertical = 9.dp), maxLines = 1,
                                style = TextStyle(color = if (selected) Tokens.Cyan else Tokens.Text, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.SemiBold))
                        }
                    }
                }
            }
        }
        val list = titles
        // One grid at all times (header included): swapping layouts while typing recreated the search box,
        // which closed the keyboard after every letter.
        LazyVerticalGrid(
                GridCells.Adaptive(posterCell(app.tiviate.ui.LocalFormFactor.current == app.tiviate.ui.FormFactor.PHONE)), Modifier.fillMaxSize().testTag("addon_grid"), state = gridState,
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "header", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { header() }
                if (list == null || list.isEmpty()) item(key = "state", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                    Text(if (list == null) t("Loading…") else t("Nothing found"), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.BodySize))
                }
                if (list != null) items(list, key = { it.type + ":" + it.id }) { m ->
                    FocusSurface(
                        onClick = { nav.push(Screen.AddonDetails(m.type, m.id, m.name, m.poster)) },
                        modifier = if (m == list.first()) Modifier.focusRequester(first) else Modifier,
                        container = Tokens.Surface, shape = Tokens.SmallShape,
                    ) {
                        Column {
                            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(Tokens.Raised)) {
                                RemoteImage(m.poster, Modifier.fillMaxSize())
                            }
                            Text(m.name, Modifier.padding(8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = Tokens.CaptionSize))
                            // Search results mix both kinds: say which one each is.
                            if (query.isNotBlank()) Text(
                                if (m.type == "series") t("Series") else t("Film"), Modifier.padding(start = 8.dp, bottom = 8.dp),
                                style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.Medium),
                            )
                        }
                    }
                }
                // The next page loads once the end is in sight.
                if (list != null && query.isBlank() && list.size >= 20 && list.size % 20 == 0) item {
                    LaunchedEffect(list.size) {
                        val (a, c) = chosen ?: return@LaunchedEffect
                        page++
                        val more = Addons.catalog(graph.http, a, c, skip = list.size)
                        if (more.isNotEmpty()) titles = (list + more).distinctBy { it.id }
                    }
                }
            }
    }
}


/** A title from an addon: its details, episodes (series) and every source the addons offer for it. */
@Composable
fun AddonDetailsScreen(type: String, id: String, name: String, poster: String?) {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var meta by remember(id) { mutableStateOf<Addons.Meta?>(null) }
    var season by remember(id) { mutableIntStateOf(-1) }
    var video by remember(id) { mutableStateOf<Addons.Video?>(null) }
    var streams by remember { mutableStateOf<List<Addons.Stream>?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    // The sources a season's downloads can come from, once asked (null = not asking).
    var providerChoice by remember(id) { mutableStateOf<List<String>?>(null) }
    val playFocus = remember { androidx.compose.ui.focus.FocusRequester() }

    LaunchedEffect(id) {
        meta = Addons.details(graph.http, type, id, Addons.Meta(id, type, name, poster)) ?: Addons.Meta(id, type, name, poster)
        meta?.videos?.firstOrNull { it.season > 0 }?.let { season = it.season }
    }
    // A film's sources load at once; a series' once an episode is picked.
    val streamId = if (type == "series") video?.id else id
    LaunchedEffect(streamId) {
        streams = null
        val sid = streamId ?: return@LaunchedEffect
        // Sources show as each addon answers; "Asking your addons…" stays until the first answer.
        var all = emptyList<Addons.Stream>()
        var answered = 0
        val expected = Addons.installed.count { it.handles("stream", type, sid) }
        if (expected == 0) { streams = emptyList(); return@LaunchedEffect }
        Addons.streamsAsTheyCome(graph.http, type, sid).collect { batch ->
            answered++
            all = all + batch.filter { Addons.p2p || !it.p2p }
            if (all.isNotEmpty() || answered == expected) streams = all
        }
    }

    /** Saves a direct link to Downloads (the same list as films and episodes saved from the library). */
    fun download(s: Addons.Stream) {
        val m = meta ?: return
        val title = video?.let { v -> "${m.name} · S${v.season}E${v.episode}" + (v.title.takeIf { it.isNotBlank() }?.let { " $it" } ?: "") } ?: m.name
        val url = s.url ?: s.infoHash?.let { app.tiviate.player.TorrentStream.magnetFor(it, s.fileIdx, s.trackers) }
        if (url == null) {
            status = t("This source has no stream to download.")
            return
        }
        val play = app.tiviate.data.VodPlay(
            playlistId = -2, itemKey = "addon:$type:${streamId ?: id}", title = title, poster = m.poster, url = url,
            userAgent = s.headers["User-Agent"] ?: s.headers["user-agent"],
        )
        graph.appScope.launch { app.tiviate.data.record.Recordings.download(context, play) }
        android.widget.Toast.makeText(context, app.tiviate.ui.tf("Downloading %s. It's in Downloads.", title), android.widget.Toast.LENGTH_LONG).show()
    }

    /** Saves every episode of a season: from [provider] (an addon's name) when given, else each episode's first downloadable source. */
    fun downloadSeason(episodes: List<Addons.Video>, provider: String?) {
        val m = meta ?: return
        graph.appScope.launch {
            var queued = 0
            for (v in episodes) {
                val found = Addons.streams(graph.http, type, v.id).filter { provider == null || it.addon == provider }
                val s = found.firstOrNull { it.url != null } ?: found.firstOrNull { it.infoHash != null } ?: continue
                val url = s.url ?: app.tiviate.player.TorrentStream.magnetFor(s.infoHash!!, s.fileIdx, s.trackers)
                val title = "${m.name} · S${v.season}E${v.episode}" + (v.title.takeIf { it.isNotBlank() }?.let { " $it" } ?: "")
                app.tiviate.data.record.Recordings.download(context, app.tiviate.data.VodPlay(
                    playlistId = -2, itemKey = "addon:$type:${v.id}", title = title, poster = m.poster, url = url,
                    userAgent = s.headers["User-Agent"] ?: s.headers["user-agent"],
                ))
                queued++
            }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                android.widget.Toast.makeText(context, app.tiviate.ui.tf("Downloading %d episodes. They're in Downloads.", queued), android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    fun play(s: Addons.Stream) {
        val m = meta ?: return
        val title = video?.let { v -> "${m.name} · S${v.season}E${v.episode}" + (v.title.takeIf { it.isNotBlank() }?.let { " $it" } ?: "") } ?: m.name
        scope.launch {
            val url = when {
                s.url != null -> s.url
                s.infoHash != null -> {
                    status = t("Finding people sharing this source…")
                    runCatching { app.tiviate.player.TorrentStream.open(context, s.infoHash, s.fileIdx, s.trackers) }
                        .getOrElse { status = it.message; return@launch }
                }
                // A source that only links to a web page (no stream): open it, or say why nothing plays.
                else -> {
                    status = s.external?.let { link ->
                        runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(link)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            .fold({ null }, { t("This source only links to a web page, and this device can't open it.") })
                    } ?: t("This source has no stream to play.")
                    return@launch
                }
            }
            status = null
            nav.push(Screen.VodPlayer(app.tiviate.data.VodPlay(
                playlistId = -2, itemKey = "addon:$type:${streamId ?: id}", title = title, poster = m.poster, url = url,
                userAgent = s.headers["User-Agent"] ?: s.headers["user-agent"],
            )))
        }
    }

    val m = meta
    Box(Modifier.fillMaxSize().background(Tokens.Background)) {
        m?.background?.let { RemoteImage(it, Modifier.fillMaxWidth().fillMaxHeight(0.55f)) }
        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(0f to Tokens.Background.copy(alpha = 0.55f), 0.5f to Tokens.Background)))
        LazyColumn(Modifier.fillMaxSize().padding(Tokens.SafeMargin), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Box(Modifier.width(150.dp).aspectRatio(2f / 3f).clip(Tokens.SmallShape).background(Tokens.Raised)) { RemoteImage(m?.poster ?: poster, Modifier.fillMaxSize()) }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(m?.name ?: name, style = TextStyle(color = Tokens.Text, fontSize = Tokens.HeadingSize, fontWeight = FontWeight.Bold))
                        Text(listOfNotNull(m?.year, m?.rating?.let { "★ $it" }, m?.genres?.take(3)?.joinToString(", ")?.ifEmpty { null }).joinToString("  ·  "),
                            style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                        m?.description?.let { Text(it, maxLines = 6, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.BodySize)) }
                    }
                }
            }
            if (type == "series" && m != null && m.videos.isNotEmpty()) {
                val seasons = m.videos.map { it.season }.distinct()
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        seasons.forEach { s ->
                            val on = s == season
                            FocusSurface(onClick = { season = s; video = null }, container = if (on) Tokens.Selected else Tokens.Surface, shape = Tokens.PillShape, scale = 1f) {
                                Text(if (s == 0) t("Specials") else app.tiviate.ui.tf("Season %d", s), Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                    style = TextStyle(color = if (on) Tokens.Cyan else Tokens.Text, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.SemiBold))
                            }
                        }
                    }
                }
                item {
                    val eps = m.videos.filter { it.season == season }
                    ActionButton(app.tiviate.ui.tf("Download season %d", season), {
                        scope.launch { providerChoice = eps.firstOrNull()?.let { v -> Addons.streams(graph.http, type, v.id).map { it.addon }.distinct() } ?: emptyList() }
                    }, tag = "addon_download_season", icon = Icons.Rounded.Download)
                }
                providerChoice?.let { names ->
                    val eps = m.videos.filter { it.season == season }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (names.isEmpty()) t("No sources found for this season.") else t("Pick a source for every episode"),
                                style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (names.isNotEmpty()) FocusSurface(onClick = { providerChoice = null; downloadSeason(eps, null) }, container = Tokens.Surface, shape = Tokens.PillShape, scale = 1f) {
                                    Text(t("Any source"), Modifier.padding(horizontal = 14.dp, vertical = 9.dp), style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.SemiBold))
                                }
                                names.forEach { n ->
                                    FocusSurface(onClick = { providerChoice = null; downloadSeason(eps, n) }, container = Tokens.Surface, shape = Tokens.PillShape, scale = 1f) {
                                        Text(n, Modifier.padding(horizontal = 14.dp, vertical = 9.dp), style = TextStyle(color = Tokens.Text, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.SemiBold))
                                    }
                                }
                            }
                        }
                    }
                }
                items(m.videos.filter { it.season == season }, key = { it.id }) { v ->
                    val on = v == video
                    // One column: the episode, then (once picked) its sources under it. Without it the sources were
                    // drawn on top of the episode row and looked like a menu that never opened.
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FocusSurface(onClick = { video = v }, modifier = Modifier.fillMaxWidth(), container = if (on) Tokens.Selected else Tokens.Surface, shape = Tokens.SmallShape, scale = 1f) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${v.episode}", Modifier.width(40.dp), style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.BodySize, fontWeight = FontWeight.Bold))
                            Column(Modifier.weight(1f)) {
                                Text(v.title.ifBlank { app.tiviate.ui.tf("Episode %d", v.episode) }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
                                v.overview?.let { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize)) }
                            }
                        }
                    }
                    if (on) SourceList(streams, status, ::play, ::download)
                    }
                }
            } else if (type != "series") {
                item { SourceList(streams, status, ::play, ::download) }
            }
        }
    }
}

@Composable
private fun SourceList(streams: List<Addons.Stream>?, status: String?, onPlay: (Addons.Stream) -> Unit, onDownload: (Addons.Stream) -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(t("Sources"), style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
        status?.let { Text(it, style = TextStyle(color = Tokens.Text, fontSize = Tokens.CaptionSize)) }
        when {
            streams == null -> Text(t("Asking your addons…"), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
            streams.isEmpty() -> Text(
                if (Addons.p2p) t("No sources found") else t("No sources found. P2P sources are off: Settings → Addons."),
                style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize),
            )
            // Best picture first (4K, then 1080p, 720p…), direct links before P2P at the same quality.
            else -> streams.sortedByDescending { s ->
                val t = s.title.lowercase()
                val q = when { "2160" in t || "4k" in t || "uhd" in t -> 4; "1080" in t -> 3; "720" in t -> 2; "480" in t || "sd" in t -> 1; else -> 0 }
                q * 2 + if (s.p2p) 0 else 1
            }.forEach { s ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FocusSurface(onClick = { onPlay(s) }, modifier = Modifier.weight(1f), container = Tokens.Surface, shape = Tokens.SmallShape, scale = 1f) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text((if (s.p2p) "P2P · " else "") + s.addon, style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.SemiBold))
                            Text(s.title, maxLines = 3, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = Tokens.CaptionSize))
                        }
                    }
                    // Beside each source: saves it to Downloads (the icon is its own focus stop, so a TV remote reaches it).
                    FocusSurface(onClick = { onDownload(s) }, container = Tokens.Surface, shape = Tokens.SmallShape, scale = 1f, modifier = Modifier.testTag("source_download")) {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Icon(Icons.Rounded.Download, contentDescription = t("Download"), tint = Tokens.Cyan, modifier = Modifier.size(24.dp))
                            Text(s.sizeBytes?.let { android.text.format.Formatter.formatShortFileSize(context, it) } ?: "—",
                                style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                        }
                    }
                }
            }
        }
    }
}

/** Vivate: where the viewer was in Movies & Series, kept while the app runs so Back returns there. */
object AddonMemory {
    class Place { var catalog: String? = null; var query = ""; var titles: List<Addons.Meta>? = null; var firstItem = 0 }
    var source by mutableStateOf(-1)
    var sourceKey by mutableStateOf<String?>(null)
    var seriesTab by mutableStateOf(false)
    /** Vivate: the My Library tab (beside Movies and Series) is open. */
    var myLibraryTab by mutableStateOf(false)
    /** Vivate: "Movies & Series opens on" (Settings) applies once per start; after that it opens where it was left. */
    var startApplied = false
    private val places = HashMap<String, Place>()
    fun forType(type: String) = places.getOrPut(type) { Place() }
}
