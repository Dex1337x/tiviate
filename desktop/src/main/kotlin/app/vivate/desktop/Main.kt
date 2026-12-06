package app.vivate.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date

/** The Android app's dark navy look, with the Vivate blue accent. */
object C {
    val Background = Color(0xFF0B1220)
    val Surface = Color(0xFF131C2E)
    val Raised = Color(0xFF1C2840)
    val Text = Color(0xFFEAF2FF)
    val TextSecondary = Color(0xFF8DA2C0)
    val Accent = Color(0xFF2F80FF)
    val Selected = Color(0xFF1A2E52)
    val Error = Color(0xFFFF5A5A)
    val shape = RoundedCornerShape(12.dp)
    val small = RoundedCornerShape(8.dp)
}

fun main() = application {
    val state = rememberWindowState(size = DpSize(1400.dp, 860.dp))
    val scope = rememberCoroutineScope()
    val app = remember { AppState(scope) }
    LaunchedEffect(Unit) { Player.setVolume(app.config.volume); app.reload() }
    LaunchedEffect(app.fullscreen) { state.placement = if (app.fullscreen) WindowPlacement.Fullscreen else WindowPlacement.Floating }
    Window(
        onCloseRequest = { Player.release(); exitApplication() },
        state = state,
        title = "Vivate",
        icon = remember { androidx.compose.ui.graphics.painter.BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(AppState::class.java.getResourceAsStream("/vivate.png")!!.readBytes()).toComposeImageBitmap()) },
        onPreviewKeyEvent = { e -> handleKey(app, e) },
    ) {
        if (app.showSettings) SettingsWindow(app)
        Box(Modifier.fillMaxSize().background(C.Background)) {
            if (app.fullscreen) FullscreenVideo(app) else Home(app)
            if (app.typedNumber.isNotEmpty()) {
                Text(app.typedNumber, Modifier.align(Alignment.TopEnd).padding(32.dp).background(C.Surface, C.shape).padding(horizontal = 24.dp, vertical = 12.dp),
                    style = TextStyle(color = C.Text, fontSize = 40.sp, fontWeight = FontWeight.Bold))
            }
        }
    }
}

/** Remote-style keys: arrows move or zap, Enter plays (again: fullscreen), F fullscreen, Esc back, digits pick a number. */
private var typing = false

private fun handleKey(app: AppState, e: KeyEvent): Boolean {
    if (e.type != KeyEventType.KeyDown || app.showSettings) return false
    if (typing && e.key != Key.Escape && e.key != Key.DirectionUp && e.key != Key.DirectionDown && e.key != Key.Enter) return false
    val ch = e.utf16CodePoint.toChar()
    when {
        e.key == Key.DirectionUp -> if (app.fullscreen) app.zap(false) else app.move(-1)
        e.key == Key.DirectionDown -> if (app.fullscreen) app.zap(true) else app.move(1)
        e.key == Key.PageUp || e.key == Key.ChannelUp -> app.zap(false)
        e.key == Key.PageDown || e.key == Key.ChannelDown -> app.zap(true)
        e.key == Key.Enter || e.key == Key.NumPadEnter -> if (app.fullscreen) app.fullscreen = false else app.activate()
        e.key == Key.F || e.key == Key.F11 -> app.fullscreen = !app.fullscreen
        e.key == Key.Escape || e.key == Key.Backspace -> if (app.fullscreen) app.fullscreen = false else return false
        e.key == Key.Spacebar -> Player.togglePause()
        ch in '0'..'9' && !typing -> app.digit(ch)
        ch == '+' || ch == '=' -> volume(app, +10)
        ch == '-' -> volume(app, -10)
        else -> return false
    }
    return true
}

private fun volume(app: AppState, delta: Int) {
    val v = (app.config.volume + delta).coerceIn(0, 200)
    Player.setVolume(v)
    app.update { it.copy(volume = v) }
}

@Composable
private fun rememberNow(): Long {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(15_000); now = System.currentTimeMillis() } }
    return now
}

private val hm = SimpleDateFormat("HH:mm")
private fun clock(ms: Long) = hm.format(Date(ms))

@Composable
private fun Home(app: AppState) {
    Row(Modifier.fillMaxSize()) {
        SideRail(app, Modifier.width(280.dp).fillMaxHeight())
        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 20.dp, end = 24.dp, top = 20.dp)) {
            TopArea(app, Modifier.fillMaxWidth().weight(0.42f))
            Spacer(Modifier.height(16.dp))
            ChannelList(app, Modifier.fillMaxWidth().weight(0.58f))
        }
    }
}

@Composable
private fun Logo(size: Int = 44) {
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape((size / 4).dp))
            .background(Brush.linearGradient(listOf(Color(0xFF5AA2FF), C.Accent, Color(0xFF1B5FD6)))),
        contentAlignment = Alignment.Center,
    ) { Text("V", style = TextStyle(color = Color(0xFF0B1220), fontSize = (size * 0.55).sp, fontWeight = FontWeight.Black)) }
}

@Composable
private fun SideRail(app: AppState, modifier: Modifier) {
    Column(modifier.background(C.Surface).padding(vertical = 20.dp)) {
        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Logo()
            Spacer(Modifier.width(12.dp))
            Column {
                Text("Vivate", style = TextStyle(color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold))
                Text(app.active?.name ?: "No playlist", maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.TextSecondary, fontSize = 13.sp))
            }
        }
        Spacer(Modifier.height(16.dp))
        val favCount = app.channels.count { app.isFavorite(it) }
        val listState = rememberLazyListState()
        LazyColumn(Modifier.weight(1f), state = listState) {
            item { RailRow(Icons.Rounded.Star, "Favorites", favCount, app.group == FAVORITES) { app.pickGroup(FAVORITES) } }
            item { RailRow(Icons.Rounded.LiveTv, "All channels", app.channels.size, app.group == ALL) { app.pickGroup(ALL) } }
            itemsIndexed(app.groups) { _, (g, n) -> RailRow(Icons.Rounded.Folder, g, n, app.group == g) { app.pickGroup(g) } }
        }
        Spacer(Modifier.height(8.dp))
        RailRow(Icons.Rounded.Settings, "Settings & playlists", null, false) { app.showSettings = true }
    }
}

@Composable
private fun RailRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, count: Int?, selected: Boolean, onClick: () -> Unit) {
    var hover by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp).clip(C.small)
            .background(if (selected) C.Accent else if (hover) C.Raised else Color.Transparent)
            .onPointerEvent(PointerEventType.Enter) { hover = true }.onPointerEvent(PointerEventType.Exit) { hover = false }
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (selected) Color.White else C.TextSecondary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = if (selected) Color.White else C.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium))
        if (count != null) Text("$count", style = TextStyle(color = if (selected) Color.White else C.TextSecondary, fontSize = 13.sp))
    }
}

@Composable
private fun TopArea(app: AppState, modifier: Modifier) {
    val now = rememberNow()
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Box(Modifier.fillMaxHeight().aspectRatio(16f / 9f).clip(C.shape).background(Color.Black)) {
            VideoPanel(app, Modifier.fillMaxSize())
        }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                Text(SimpleDateFormat("EEE d MMM  HH:mm").format(Date(now)), style = TextStyle(color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.Medium))
            }
            val c = app.current ?: app.shown.getOrNull(app.selected)
            if (c != null) {
                val (p, next) = app.nowNext(c, now)
                Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.Accent, fontSize = 18.sp, fontWeight = FontWeight.SemiBold))
                if (p != null) {
                    Text(p.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${clock(p.start)} – ${clock(p.stop)}", style = TextStyle(color = C.TextSecondary, fontSize = 15.sp))
                        Spacer(Modifier.width(12.dp))
                        Progress((now - p.start).toFloat() / (p.stop - p.start).coerceAtLeast(1), Modifier.width(220.dp))
                        Spacer(Modifier.width(12.dp))
                        Text("${((p.stop - now) / 60_000).coerceAtLeast(0)} min left", maxLines = 1, softWrap = false, style = TextStyle(color = C.TextSecondary, fontSize = 15.sp))
                    }
                    p.description?.let { Text(it, maxLines = 4, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.TextSecondary, fontSize = 15.sp, lineHeight = 21.sp)) }
                } else Text("No guide information", style = TextStyle(color = C.TextSecondary, fontSize = 16.sp))
                if (next != null) Text("Next  ${clock(next.start)}  ${next.title}", maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.TextSecondary, fontSize = 15.sp))
            }
        }
    }
}

@Composable
private fun Progress(f: Float, modifier: Modifier) {
    LinearProgressIndicator(progress = { f.coerceIn(0f, 1f) }, modifier = modifier.height(4.dp).clip(RoundedCornerShape(2.dp)), color = C.Accent, trackColor = C.Raised, drawStopIndicator = {})
}

/** The libVLC video surface, with a spinner or message over the empty frame. */
@Composable
private fun VideoPanel(app: AppState, modifier: Modifier) {
    val ps by Player.state.collectAsState()
    Box(modifier, contentAlignment = Alignment.Center) {
        val comp = Player.component
        if (comp == null) {
            Text(
                "VLC wasn't found.\nOn Linux install it with your package manager (for example: sudo apt install vlc), then restart Vivate.",
                Modifier.padding(24.dp), style = TextStyle(color = C.Text, fontSize = 15.sp),
            )
        } else {
            SwingPanel(background = Color.Black, modifier = Modifier.fillMaxSize(), factory = { comp })
            if (app.current == null) Text("Pick a channel to start watching", style = TextStyle(color = C.TextSecondary, fontSize = 16.sp))
            ps.error?.let { Text(it, Modifier.background(C.Surface, C.small).padding(12.dp), style = TextStyle(color = C.Error, fontSize = 15.sp)) }
        }
    }
}

@Composable
private fun FullscreenVideo(app: AppState) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        VideoPanel(app, Modifier.fillMaxSize())
    }
}

@Composable
private fun ChannelList(app: AppState, modifier: Modifier) {
    val now = rememberNow()
    val list = app.shown
    val state = rememberLazyListState()
    LaunchedEffect(app.selected, list.size) {
        val visible = state.layoutInfo.visibleItemsInfo
        if (list.isNotEmpty() && visible.none { it.index == app.selected && it.offset >= 0 && it.offset + it.size <= state.layoutInfo.viewportEndOffset }) {
            state.scrollToItem((app.selected - 2).coerceAtLeast(0))
        }
    }
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val title = when (app.group) { ALL -> "All channels"; FAVORITES -> "Favorites"; else -> app.group }
            Text(title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.Accent, fontSize = 18.sp, fontWeight = FontWeight.SemiBold))
            SearchBox(app)
        }
        when {
            app.loading -> Text("Loading channels…", Modifier.padding(16.dp), style = TextStyle(color = C.TextSecondary, fontSize = 16.sp))
            app.error != null -> Text(app.error!!, Modifier.padding(16.dp), style = TextStyle(color = C.Error, fontSize = 16.sp))
            list.isEmpty() -> Text(if (app.config.sources.isEmpty()) "Add a playlist in Settings to get started." else "No channels here.", Modifier.padding(16.dp), style = TextStyle(color = C.TextSecondary, fontSize = 16.sp))
        }
        LazyColumn(Modifier.fillMaxSize(), state = state, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(list, key = { i, c -> "$i|${c.key}" }) { i, c ->
                ChannelRow(app, c, i == app.selected, c == app.current, now) {
                    app.selected = i
                    app.activate()
                }
            }
        }
    }
}

@Composable
private fun SearchBox(app: AppState) {
    Row(
        Modifier.width(300.dp).background(C.Surface, C.small).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, tint = C.TextSecondary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (app.search.isEmpty()) Text("Search channels", style = TextStyle(color = C.TextSecondary, fontSize = 14.sp))
            BasicTextField(
                app.search, { app.search = it; app.selected = 0 }, singleLine = true,
                textStyle = TextStyle(color = C.Text, fontSize = 14.sp), cursorBrush = SolidColor(C.Accent),
                modifier = Modifier.fillMaxWidth().onFocusChanged { typing = it.isFocused },
            )
        }
        if (app.search.isNotEmpty()) Icon(Icons.Rounded.Close, "Clear", tint = C.TextSecondary, modifier = Modifier.size(18.dp).clickable { app.search = "" })
    }
}

@Composable
private fun ChannelRow(app: AppState, c: Channel, selected: Boolean, playing: Boolean, now: Long, onClick: () -> Unit) {
    var hover by remember { mutableStateOf(false) }
    val (p, _) = app.nowNext(c, now)
    Row(
        Modifier.fillMaxWidth().height(64.dp).clip(C.small)
            .background(if (selected) C.Selected else if (hover) C.Raised else C.Surface)
            .onPointerEvent(PointerEventType.Enter) { hover = true }.onPointerEvent(PointerEventType.Exit) { hover = false }
            .clickable(onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("${c.number}", Modifier.width(56.dp), style = TextStyle(color = if (playing) C.Accent else C.TextSecondary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold))
        Box(Modifier.size(width = 72.dp, height = 46.dp).clip(C.small).background(C.Raised), contentAlignment = Alignment.Center) {
            val logo = rememberLogo(c.logo)
            if (logo != null) Image(logo, null, Modifier.fillMaxSize().padding(4.dp), contentScale = ContentScale.Fit)
            else Text(c.name.take(2).uppercase(), style = TextStyle(color = C.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(0.4f)) {
            Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = if (playing) C.Accent else C.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold))
        }
        Column(Modifier.weight(0.6f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (p != null) {
                Text(p.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.TextSecondary, fontSize = 14.sp))
                Progress((now - p.start).toFloat() / (p.stop - p.start).coerceAtLeast(1), Modifier.fillMaxWidth())
            }
        }
        if (playing) Icon(Icons.Rounded.PlayArrow, null, tint = C.Accent, modifier = Modifier.padding(start = 8.dp).size(20.dp))
        Icon(
            if (app.isFavorite(c)) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Favorite",
            tint = if (app.isFavorite(c)) Color(0xFFFFC23D) else C.TextSecondary,
            modifier = Modifier.padding(start = 8.dp).size(22.dp).clickable { app.toggleFavorite(c) },
        )
    }
}
