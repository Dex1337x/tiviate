@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.vivate.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The TV guide: channels down the side, programmes along a timeline from half an hour ago. One horizontal scroll
 * moves every row together; a click on a programme plays its channel.
 */
@Composable
fun GuideGrid(app: AppState, modifier: Modifier) {
    val now = app.minute
    val list = app.shown
    val hours = app.config.guideHours.coerceIn(2, 6)
    // Vivate: the guide reaches back a day for catch-up; it opens on the half hour we're in.
    val nowSlot = now - (now % 1_800_000L)
    val start = nowSlot - 24 * 3_600_000L
    val end = nowSlot + 24 * 3_600_000L
    val pxPerMin = 6f
    val hScroll = rememberScrollState()
    val density = androidx.compose.ui.platform.LocalDensity.current
    LaunchedEffect(Unit) { hScroll.scrollTo(with(density) { (24 * 60 * pxPerMin).dp.roundToPx() }) }
    val channelW = 230.dp
    Column(modifier) {
        // Time ruler
        Row(Modifier.fillMaxWidth().height(28.dp)) {
            Spacer(Modifier.width(channelW))
            Row(Modifier.weight(1f).horizontalScroll(hScroll)) {
                var t = start
                while (t < end) {
                    Text(clock(app, t), Modifier.width((30 * pxPerMin).dp), style = TextStyle(color = C.TextSecondary, fontSize = 13.sp))
                    t += 1_800_000L
                }
            }
        }
        if (list.isEmpty()) Text("No channels here.", Modifier.padding(16.dp), style = TextStyle(color = C.TextSecondary, fontSize = 16.sp))
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            itemsIndexed(list, key = { i, c -> "${c.key}#$i" }) { i, c ->
                Row(Modifier.fillMaxWidth().height(54.dp)) {
                    Row(
                        Modifier.width(channelW).fillMaxHeight().clip(C.small).background(if (c == app.current) C.Selected else C.Surface)
                            .clickable { app.selected = i; app.play(c) }.padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (app.config.showNumbers) Text("${app.numberOf(c, i)}", Modifier.width(42.dp), style = TextStyle(color = C.TextSecondary, fontSize = 14.sp))
                        Logo(app, c, 56, 36)
                        Spacer(Modifier.width(8.dp))
                        Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = if (c == app.current) C.Accent else C.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold))
                    }
                    Spacer(Modifier.width(3.dp))
                    val progs = remember(c.key, app.guide, start) { app.programmes(c).filter { it.stop > start && it.start < end } }
                    Row(Modifier.weight(1f).fillMaxHeight().horizontalScroll(hScroll)) {
                        if (progs.isEmpty()) {
                            Box(Modifier.width((hours * 60 * pxPerMin).dp).fillMaxHeight().clip(C.small).background(C.Surface).clickable { app.play(c) }.padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
                                Text("No guide information", style = TextStyle(color = C.TextSecondary, fontSize = 13.sp))
                            }
                        } else {
                            var cursor = start
                            progs.forEach { p ->
                                val from = maxOf(p.start, cursor)
                                if (from > cursor) Spacer(Modifier.width(((from - cursor) / 60_000f * pxPerMin).dp))
                                val w = ((p.stop - from) / 60_000f * pxPerMin).coerceAtLeast(2f)
                                val onAir = now in p.start until p.stop
                                val aired = p.stop <= now
                                // Right-click: reminders, recordings, catch-up.
                                androidx.compose.foundation.ContextMenuArea(items = {
                                    listOfNotNull(
                                        if (aired) androidx.compose.foundation.ContextMenuItem("Play from the archive") { app.playArchive(c, p) } else null,
                                        if (onAir) androidx.compose.foundation.ContextMenuItem("Watch") { app.play(c) } else null,
                                        if (!aired && !onAir) androidx.compose.foundation.ContextMenuItem("Remind me") { app.remind(c, p) } else null,
                                        if (!aired) androidx.compose.foundation.ContextMenuItem(if (onAir) "Record until it ends" else "Record") { app.record(c, p) } else null,
                                    )
                                }) {
                                Box(
                                    Modifier.width(w.dp).fillMaxHeight().padding(end = 2.dp).clip(C.small)
                                        .background(if (onAir) C.Raised else C.Surface)
                                        // An aired programme plays from the provider's archive (catch-up), when it keeps one.
                                        .clickable { app.selected = i; if (aired) app.playArchive(c, p) else app.play(c) }.padding(horizontal = 8.dp),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    val reminded = app.config.reminders.any { it.startsWith("${app.active?.id}|${c.key}|${p.start}|") }
                                    Text((if (aired) "⟲ " else if (reminded) "⏰ " else "") + p.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = TextStyle(color = if (onAir) C.Text else C.TextSecondary, fontSize = 13.sp, fontWeight = if (onAir) FontWeight.SemiBold else FontWeight.Normal))
                                }
                                }
                                cursor = p.stop
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Films or series: a poster grid for the category picked in the rail; a series opens its episodes. */
@Composable
fun VodScreen(app: AppState, series: Boolean) {
    var query by remember(series) { mutableStateOf("") }
    var open by remember(series) { mutableStateOf<Vod?>(null) }
    // Vivate: My Library only, as on Android (right-click or hold a poster for its menu).
    var mine by remember { mutableStateOf(false) }
    val c = app.config
    val all = if (series) app.series else app.movies
    // Search looks through films and series together.
    val list = remember(all, vodGroup, query, mine, c.library, c.hiddenVod) {
        val q = AppState.fold(query.trim())
        val pool = if (q.isEmpty()) all else app.movies + app.series
        pool.filter {
            val key = app.vodKey(it)
            key !in c.hiddenVod && (!mine || key in c.library) &&
                (q.isNotEmpty() || vodGroup == null || mine || it.group == vodGroup) && (q.isEmpty() || AppState.fold(it.name).contains(q))
        }
    }
    val o = open
    if (o != null) { Details(app, o) { open = null }; return }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (mine) "My Library" else vodGroup ?: if (series) "All series" else "All movies", Modifier.weight(1f), style = TextStyle(color = C.Accent, fontSize = 20.sp, fontWeight = FontWeight.SemiBold))
            Text("My Library", Modifier.padding(end = 12.dp).clip(C.small).background(if (mine) C.Accent else C.Surface).clickable { mine = !mine }.padding(horizontal = 14.dp, vertical = 8.dp),
                style = TextStyle(color = if (mine) Color.White else C.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold))
            Row(Modifier.width(300.dp).background(C.Surface, C.small).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Search, null, tint = C.TextSecondary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text("Search", style = TextStyle(color = C.TextSecondary, fontSize = 14.sp))
                    BasicTextField(query, { query = it }, singleLine = true, textStyle = TextStyle(color = C.Text, fontSize = 14.sp), cursorBrush = SolidColor(C.Accent), modifier = Modifier.fillMaxWidth())
                }
            }
        }
        // Vivate: Continue watching (films and episodes of this kind, newest first).
        val going = c.progress.filter { it.key.startsWith("${app.active?.id}|${if (series) "s" else "m"}") }
        if (going.isNotEmpty() && query.isBlank() && !mine) {
            Text("Continue watching", Modifier.padding(bottom = 8.dp), style = TextStyle(color = C.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold))
            androidx.compose.foundation.lazy.LazyRow(Modifier.padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(going, key = { it.key }) { p ->
                    var f by remember(p.key) { mutableStateOf(false) }
                    Column(
                        Modifier.width(220.dp).clip(C.small).background(C.Surface).onFocusChanged { f = it.isFocused }
                            .border(3.dp, if (f) C.Accent else Color.Transparent, C.small)
                            .clickable { app.playUrl(p.title, p.url, p.key, p.poster, p.positionMs) },
                    ) {
                        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(C.Raised)) {
                            val img = rememberImage(p.poster, 300)
                            if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        }
                        Box(Modifier.fillMaxWidth().height(3.dp).background(C.Raised)) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth((p.positionMs.toFloat() / p.durationMs.coerceAtLeast(1)).coerceIn(0f, 1f)).background(C.Accent))
                        }
                        Text(p.title, Modifier.padding(8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.Text, fontSize = 13.sp))
                    }
                }
            }
        }
        LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(list, key = { (if (it.series) "s" else "m") + it.id }) { v ->
                val key = app.vodKey(v)
                var menu by remember(key) { mutableStateOf(false) }
                androidx.compose.foundation.ContextMenuArea(items = { vodMenu(app, v) { open = v } }) {
                var focused by remember(key) { mutableStateOf(false) }
                Column(
                    Modifier.clip(C.small).onFocusChanged { focused = it.isFocused }
                        .border(3.dp, if (focused) C.Accent else Color.Transparent, C.small)
                        // A controller's Y / the keyboard's Menu key: the poster's menu.
                        .onPreviewKeyEvent { e -> (e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown && e.key == androidx.compose.ui.input.key.Key.Menu).also { if (it) menu = true } }
                        .combinedClickable(onLongClick = { menu = true }) { open = v },
                ) {
                    androidx.compose.material3.DropdownMenu(menu, { menu = false }) {
                        vodMenu(app, v) { open = v }.forEach { item ->
                            androidx.compose.material3.DropdownMenuItem({ Text(item.label) }, { menu = false; item.onClick() })
                        }
                    }
                    Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(C.small).background(C.Raised), contentAlignment = Alignment.Center) {
                        val img = rememberImage(v.poster, 300)
                        if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        else Text(v.name.take(2).uppercase(), style = TextStyle(color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold))
                    }
                    Text(
                        (if (key in c.watched) "✓ " else "") + v.name, Modifier.padding(top = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = C.Text, fontSize = 13.sp),
                    )
                }
                }
            }
        }
    }
}

@Composable
private fun Details(app: AppState, v: Vod, onBack: () -> Unit) {
    var episodes by remember(v.id) { mutableStateOf<List<Episode>?>(null) }
    var plot by remember(v.id) { mutableStateOf(v.plot) }
    LaunchedEffect(v.id) {
        val s = app.active ?: return@LaunchedEffect
        if (v.series) episodes = withContext(Dispatchers.IO) { runCatching { Loader.episodes(s, v.id) }.getOrDefault(emptyList()) }
        else withContext(Dispatchers.IO) { Loader.movieInfo(s, v.id) }?.plot?.let { plot = it }
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.clip(C.small).clickable(onClick = onBack).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.ArrowBack, null, tint = C.TextSecondary)
            Spacer(Modifier.width(6.dp))
            Text("Back", style = TextStyle(color = C.TextSecondary, fontSize = 15.sp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Box(Modifier.width(200.dp).aspectRatio(2f / 3f).clip(C.shape).background(C.Raised)) {
                val img = rememberImage(v.poster, 400)
                if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(v.name, style = TextStyle(color = C.Text, fontSize = 28.sp, fontWeight = FontWeight.Bold))
                Text(listOfNotNull(v.year, v.rating?.let { "★ $it" }, v.group).joinToString("  ·  "), style = TextStyle(color = C.TextSecondary, fontSize = 15.sp))
                plot?.let { Text(it, maxLines = 6, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.TextSecondary, fontSize = 15.sp, lineHeight = 21.sp)) }
                if (!v.series && v.url != null) {
                    val key = app.vodKey(v)
                    val at = app.progressOf(key)?.positionMs
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (at != null) Button("▶  Resume from ${clockOf(at)}", primary = true) { app.playUrl(v.name, v.url, key, v.poster, at) }
                        Button(if (at != null) "Play from the start" else "▶  Play", primary = at == null) { app.playUrl(v.name, v.url, key, v.poster, 0) }
                        Button(if (key in app.config.library) "✓ In My Library" else "+ My Library") { app.toggle({ it.library }, { cfg, l -> cfg.copy(library = l) }, key) }
                    }
                }
                if (v.series) {
                    val key = app.vodKey(v)
                    Button(if (key in app.config.library) "✓ In My Library" else "+ My Library") { app.toggle({ it.library }, { cfg, l -> cfg.copy(library = l) }, key) }
                }
            }
        }
        if (v.series) {
            val eps = episodes
            when {
                eps == null -> Text("Loading episodes…", style = TextStyle(color = C.TextSecondary, fontSize = 15.sp))
                eps.isEmpty() -> Text("No episodes found.", style = TextStyle(color = C.TextSecondary, fontSize = 15.sp))
                else -> {
                    val seasons = eps.map { it.season }.distinct()
                    var season by remember(v.id) { mutableStateOf(seasons.first()) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        seasons.forEach { s ->
                            Text("Season $s", Modifier.clip(C.small).background(if (s == season) C.Accent else C.Surface).clickable { season = s }.padding(horizontal = 14.dp, vertical = 8.dp),
                                style = TextStyle(color = if (s == season) Color.White else C.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold))
                        }
                    }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(eps.filter { it.season == season }) { e ->
                            Row(Modifier.fillMaxWidth().clip(C.small).background(C.Surface).clickable {
                                val ek = app.vodKey(v) + ":e" + e.season + "x" + e.number
                                app.playUrl("${v.name} S${e.season}E${e.number}", e.url, ek, e.image ?: v.poster, app.progressOf(ek)?.positionMs ?: 0)
                            }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("${e.number}", Modifier.width(40.dp), style = TextStyle(color = C.Accent, fontSize = 16.sp, fontWeight = FontWeight.Bold))
                                Column(Modifier.weight(1f)) {
                                    Text(e.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
                                    e.plot?.let { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.TextSecondary, fontSize = 13.sp)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Vivate: a poster's menu (right-click, or hold): My Library, watched, play, more info, hide. */
private fun vodMenu(app: AppState, v: Vod, onInfo: () -> Unit): List<androidx.compose.foundation.ContextMenuItem> {
    val key = app.vodKey(v)
    val c = app.config
    return listOfNotNull(
        androidx.compose.foundation.ContextMenuItem(if (key in c.library) "Remove from My Library" else "Add to My Library") {
            app.toggle({ it.library }, { cfg, l -> cfg.copy(library = l) }, key)
        },
        if (!v.series && v.url != null) androidx.compose.foundation.ContextMenuItem("Play") { app.playUrl(v.name, v.url) } else null,
        androidx.compose.foundation.ContextMenuItem(if (key in c.watched) "Mark as unwatched" else "Mark as watched") {
            app.toggle({ it.watched }, { cfg, l -> cfg.copy(watched = l) }, key)
        },
        androidx.compose.foundation.ContextMenuItem("More info", onInfo),
        androidx.compose.foundation.ContextMenuItem("Hide this title") {
            app.toggle({ it.hiddenVod }, { cfg, l -> cfg.copy(hiddenVod = l) }, key)
        },
    )
}

/** 1:23:45 or 23:45. */
private fun clockOf(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
