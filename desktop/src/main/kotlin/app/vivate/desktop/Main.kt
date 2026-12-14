package app.vivate.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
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
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date

/** The Android app's dark navy look; the accent follows Settings. */
object C {
    // Vivate: background themes (Settings → Appearance), as on Android.
    var Background by mutableStateOf(Color(0xFF0B1220))
    var Surface by mutableStateOf(Color(0xFF131C2E))
    var Raised by mutableStateOf(Color(0xFF1C2840))
    val themes = mapOf(
        "NAVY" to Triple(0xFF0B1220, 0xFF131C2E, 0xFF1C2840),
        "BLACK" to Triple(0xFF000000, 0xFF101010, 0xFF1C1C1C),
        "GREY" to Triple(0xFF15171A, 0xFF202328, 0xFF2C3036),
        "PURPLE" to Triple(0xFF130E22, 0xFF1D1633, 0xFF2A2046),
    )
    fun theme(name: String) {
        val (b, s, r) = themes[name] ?: themes.getValue("NAVY")
        Background = Color(b.toInt()); Surface = Color(s.toInt()); Raised = Color(r.toInt())
    }
    val Text = Color(0xFFEAF2FF)
    val TextSecondary = Color(0xFF8DA2C0)
    var Accent by mutableStateOf(Color(0xFF2F80FF))
    val Selected get() = Accent.copy(alpha = 0.22f)
    val Error = Color(0xFFFF5A5A)
    val shape = RoundedCornerShape(12.dp)
    val small = RoundedCornerShape(8.dp)
}

fun main() {
    // Lets the zap banner and number entry draw over the video.
    System.setProperty("compose.interop.blending", "true")
    application {
        val state = rememberWindowState(size = DpSize(1440.dp, 880.dp))
        val scope = rememberCoroutineScope()
        val app = remember { AppState(scope) }
        // Owner (14 Dec 2026): ~40 s to open. Starting libVLC (it checks hundreds of plugins) ran on the window's
        // thread before anything showed; now the window and channels come up while VLC starts in the background.
        LaunchedEffect(Unit) {
            app.reload()
            withContext(Dispatchers.IO) { Player.component }
            Player.setVolume(app.config.volume)
        }
        // Vivate: game controllers (Xbox / XInput on Windows; Xbox, PlayStation, 8BitDo… on Linux) act as the keyboard.
        // Vivate: the VPN in use, when "Connect when Vivate starts" is on.
        LaunchedEffect(Unit) {
            val c = app.config
            val p = c.vpnProfiles.firstOrNull { it.id == c.vpnActive } ?: c.vpnProfiles.firstOrNull()
            // VPN off on PC for now: a tunnel left by an older version is taken down so the internet works again.
            if (!Vpn.ENABLED) { if (Vpn.isUp()) Vpn.disconnect() }
            else if (c.vpnAuto && p != null && !Vpn.isUp()) Vpn.connect(p)
        }
        LaunchedEffect(app.config.controller) { if (app.config.controller) Gamepads.start() else Gamepads.stop() }
        LaunchedEffect(app.config.accent) { C.Accent = Color(app.config.accent.toInt()) }
        LaunchedEffect(app.config.theme) { C.theme(app.config.theme) }
        LaunchedEffect(app.fullscreen) { state.placement = if (app.fullscreen) WindowPlacement.Fullscreen else WindowPlacement.Floating }
        Window(
            onCloseRequest = { app.saveProgress(); Recorder.stopAll(); MultiView.stopAll(); Player.release(); exitApplication() },
            state = state,
            title = "Vivate",
            icon = remember { androidx.compose.ui.graphics.painter.BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(AppState::class.java.getResourceAsStream("/vivate.png")!!.readBytes()).toComposeImageBitmap()) },
            onPreviewKeyEvent = { e -> handleKey(app, e) },
        ) {
          // Vivate: text size (Settings → Appearance) scales every text in the window.
          val d = androidx.compose.ui.platform.LocalDensity.current
          CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, app.config.fontScale)) {
            val focus = androidx.compose.ui.platform.LocalFocusManager.current
            moveFocus = { d -> focus.moveFocus(d) }
            if (app.showSettings) SettingsWindow(app)
            Box(Modifier.fillMaxSize().background(C.Background)) {
                if (app.fullscreen) FullscreenVideo(app) else Home(app)
                UpdateBar(Modifier.align(Alignment.TopCenter))
                // Vivate: a locked group's channel asks for the PIN.
                app.pinFor?.let { ch ->
                    var pin by remember(ch) { mutableStateOf("") }
                    var wrong by remember(ch) { mutableStateOf(false) }
                    Box(Modifier.fillMaxSize().background(Color(0xCC000000)), contentAlignment = Alignment.Center) {
                        Column(Modifier.width(380.dp).background(C.Surface, C.shape).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("${ch.name} is locked. Enter the PIN", style = TextStyle(color = C.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold))
                            androidx.compose.foundation.text.BasicTextField(pin, { v -> pin = v.filter(Char::isDigit).take(8); wrong = false }, singleLine = true,
                                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                textStyle = TextStyle(color = C.Text, fontSize = 24.sp), cursorBrush = androidx.compose.ui.graphics.SolidColor(C.Accent),
                                modifier = Modifier.fillMaxWidth().background(C.Raised, C.small).padding(12.dp)
                                    .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Enter) { wrong = !app.unlock(pin); true } else if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) { app.pinFor = null; true } else false })
                            if (wrong) Text("Wrong PIN", style = TextStyle(color = Color(0xFFFF6B6B), fontSize = 14.sp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button("OK", primary = true) { wrong = !app.unlock(pin) }
                                Button("Cancel") { app.pinFor = null }
                            }
                        }
                    }
                }
                app.reminderDue?.let { (ch, title) ->
                    Column(Modifier.align(Alignment.TopEnd).padding(32.dp).width(360.dp).background(C.Surface, C.shape).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Starting now on ${ch.name}", style = TextStyle(color = C.TextSecondary, fontSize = 14.sp))
                        Text(title, style = TextStyle(color = C.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button("Watch", primary = true) { app.reminderDue = null; app.play(ch); app.fullscreen = true }
                            Button("Dismiss") { app.reminderDue = null }
                        }
                    }
                }
                app.toast?.let { (text, at) ->
                    LaunchedEffect(at) { kotlinx.coroutines.delay(2_500); if (app.toast?.second == at) app.toast = null }
                    Text(text, Modifier.align(Alignment.BottomCenter).padding(48.dp).background(C.Surface, C.shape).padding(horizontal = 20.dp, vertical = 10.dp),
                        style = TextStyle(color = C.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold))
                }
                if (app.typedNumber.isNotEmpty()) {
                    Text(app.typedNumber, Modifier.align(Alignment.TopEnd).padding(32.dp).background(C.Surface, C.shape).padding(horizontal = 24.dp, vertical = 12.dp),
                        style = TextStyle(color = C.Text, fontSize = 40.sp, fontWeight = FontWeight.Bold))
                }
            }
          }
        }
    }
}

private var typing = false
/** Vivate: arrows (and a controller's D-pad) move between posters and menu rows outside Live TV. */
private var moveFocus: ((androidx.compose.ui.focus.FocusDirection) -> Boolean)? = null

/** Remote-style keys: arrows move or zap, Enter plays (again: fullscreen), F fullscreen, Esc back, digits pick a number. */
private fun handleKey(app: AppState, e: KeyEvent): Boolean {
    if (e.type != KeyEventType.KeyDown || app.showSettings || app.pinFor != null) return false
    if (typing && e.key != Key.Escape && e.key != Key.DirectionUp && e.key != Key.DirectionDown && e.key != Key.Enter) return false
    val ch = e.utf16CodePoint.toChar()
    val live = app.screen == Screen.LIVE || app.fullscreen
    val c = app.config
    // Vivate: from fullscreen video to the guide or the channel list (Settings → Playback → Remote and controller).
    fun toGuide() { app.fullscreen = false; app.guideFromVideo = true; app.screen = Screen.GUIDE }
    fun toList() { app.fullscreen = false; app.screen = Screen.LIVE }
    when {
        // A film or episode: Left / Right skip back and ahead 10 s.
        app.fullscreen && app.playingVod != null && (e.key == Key.DirectionLeft || e.key == Key.DirectionRight) -> Player.seekBy(if (e.key == Key.DirectionRight) 10_000 else -10_000)
        app.fullscreen && c.upDown == "GUIDE" && (e.key == Key.DirectionUp || e.key == Key.DirectionDown) -> toGuide()
        app.fullscreen && e.key == Key.DirectionLeft -> if (c.sideKeys == "LIST_GUIDE") toList() else toGuide()
        app.fullscreen && e.key == Key.DirectionRight -> if (c.sideKeys == "GUIDE_LIST") toList() else toGuide()
        e.key == Key.DirectionUp && live -> if (app.fullscreen) app.zap(false) else app.move(-1)
        e.key == Key.DirectionDown && live -> if (app.fullscreen) app.zap(true) else app.move(1)
        !live && !typing && e.key in arrows -> return moveFocus?.invoke(arrows.getValue(e.key)) ?: false
        e.key == Key.Escape && app.screen == Screen.GUIDE && app.guideFromVideo && c.guideBackToChannel -> { app.guideFromVideo = false; app.screen = Screen.LIVE; app.fullscreen = true }
        e.key == Key.PageUp || e.key == Key.ChannelUp -> app.zap(false)
        e.key == Key.PageDown || e.key == Key.ChannelDown -> app.zap(true)
        (e.key == Key.Enter || e.key == Key.NumPadEnter) && live -> if (app.fullscreen) app.fullscreen = false else app.activate()
        e.key == Key.F || e.key == Key.F11 -> app.fullscreen = !app.fullscreen
        e.key == Key.Escape -> if (app.fullscreen) app.fullscreen = false else if (typing) app.search = "" else return false
        e.key == Key.Backspace && !typing -> app.previous()
        e.key == Key.Spacebar && !typing -> Player.togglePause()
        (e.key == Key.I || (e.key == Key.Menu && live)) && !typing -> app.banner = System.currentTimeMillis()
        e.key == Key.M && !typing -> Player.toggleMute()
        // Vivate: as the Android player's options.
        e.key == Key.A && !typing -> app.say(Player.cycleAudio())
        e.key == Key.S && !typing -> app.say(Player.cycleSubtitles())
        e.key == Key.Z && !typing -> app.say(Player.cycleShape())
        e.key == Key.T && !typing -> app.cycleSleep()
        ch in '0'..'9' && !typing -> app.digit(ch)
        (ch == '+' || ch == '=') && !typing -> volume(app, +10)
        ch == '-' && !typing -> volume(app, -10)
        else -> return false
    }
    return true
}

private fun volume(app: AppState, delta: Int) {
    val v = (app.config.volume + delta).coerceIn(0, 200)
    Player.setVolume(v)
    app.update { it.copy(volume = v) }
}

fun clock(app: AppState, ms: Long): String = SimpleDateFormat(if (app.config.clock24) "HH:mm" else "h:mm a").format(Date(ms))

@Composable
private fun Home(app: AppState) {
    Row(Modifier.fillMaxSize()) {
        SideRail(app, Modifier.width(290.dp).fillMaxHeight())
        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 20.dp, end = 24.dp, top = 20.dp)) {
            when (app.screen) {
                Screen.LIVE -> {
                    TopArea(app, Modifier.fillMaxWidth().weight(0.42f))
                    Spacer(Modifier.height(14.dp))
                    ChannelList(app, Modifier.fillMaxWidth().weight(0.58f))
                }
                Screen.GUIDE -> {
                    TopArea(app, Modifier.fillMaxWidth().weight(0.34f))
                    Spacer(Modifier.height(14.dp))
                    GuideGrid(app, Modifier.fillMaxWidth().weight(0.66f))
                }
                Screen.MOVIES -> VodScreen(app, series = false)
                Screen.SERIES -> VodScreen(app, series = true)
                Screen.MULTI -> MultiViewScreen(app)
                Screen.ADDONS -> AddonsScreen(app)
                Screen.SPORTS -> SportsScreen(app)
            }
        }
    }
}

@Composable
fun VivateMark(size: Int = 44) {
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape((size / 4).dp))
            .background(Brush.linearGradient(listOf(C.Accent.copy(alpha = 0.75f), C.Accent))),
        contentAlignment = Alignment.Center,
    ) { Text("V", style = TextStyle(color = Color(0xFF0B1220), fontSize = (size * 0.55).sp, fontWeight = FontWeight.Black)) }
}

/** The chosen film or series category (shared by the rail and the poster grid). */
var vodGroup by mutableStateOf<String?>(null)

@Composable
private fun SideRail(app: AppState, modifier: Modifier) {
    var pickPlaylist by remember { mutableStateOf(false) }
    Column(modifier.background(C.Surface).padding(vertical = 18.dp)) {
        Row(Modifier.padding(horizontal = 14.dp).clip(C.small).clickable(enabled = app.config.sources.size > 1) { pickPlaylist = !pickPlaylist }.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            VivateMark()
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Vivate", style = TextStyle(color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold))
                Text(app.active?.name ?: "No playlist", maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.TextSecondary, fontSize = 13.sp))
            }
            if (app.config.sources.size > 1) Icon(Icons.Rounded.ArrowDropDown, "Change playlist", tint = C.TextSecondary)
        }
        if (pickPlaylist) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp).background(C.Raised, C.small).padding(4.dp)) {
                app.config.sources.forEach { s ->
                    RailRow(Icons.Rounded.PlaylistPlay, s.name, null, s.id == app.active?.id) { pickPlaylist = false; app.setActive(s.id) }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        RailRow(Icons.Rounded.LiveTv, "Live TV", null, app.screen == Screen.LIVE) { app.screen = Screen.LIVE }
        RailRow(Icons.Rounded.CalendarMonth, "TV guide", null, app.screen == Screen.GUIDE) { app.screen = Screen.GUIDE }
        if (app.config.addons.isNotEmpty()) RailRow(Icons.Rounded.Extension, "Addons", null, app.screen == Screen.ADDONS) { app.screen = Screen.ADDONS }
        if (app.config.sports) RailRow(Icons.Rounded.SportsSoccer, "Sports", null, app.screen == Screen.SPORTS) { app.screen = Screen.SPORTS }
        RailRow(Icons.Rounded.GridView, "Multi-view", MultiView.channels.size.takeIf { it > 0 }, app.screen == Screen.MULTI) { app.screen = Screen.MULTI }
        if (app.movies.isNotEmpty()) RailRow(Icons.Rounded.Movie, "Movies", app.movies.size, app.screen == Screen.MOVIES) { app.screen = Screen.MOVIES; vodGroup = null }
        if (app.series.isNotEmpty()) RailRow(Icons.Rounded.Tv, "Series", app.series.size, app.screen == Screen.SERIES) { app.screen = Screen.SERIES; vodGroup = null }
        Box(Modifier.padding(horizontal = 18.dp, vertical = 8.dp).fillMaxWidth().height(1.dp).background(C.Raised))
        val live = app.screen == Screen.LIVE || app.screen == Screen.GUIDE
        LazyColumn(Modifier.weight(1f)) {
            if (live) {
                item { RailRow(Icons.Rounded.Star, "Favorites", app.favoriteCount, app.group == FAVORITES) { app.pickGroup(FAVORITES) } }
                item { RailRow(Icons.Rounded.History, "Recent", null, app.group == RECENT) { app.pickGroup(RECENT) } }
                item { RailRow(Icons.Rounded.Apps, "All channels", app.channels.size, app.group == ALL) { app.pickGroup(ALL) } }
                items(app.groups, key = { it.first }) { (g, n) -> RailRow(Icons.Rounded.Folder, g, n, app.group == g) { app.pickGroup(g) } }
            } else {
                val list = if (app.screen == Screen.MOVIES) app.movies else app.series
                val groups = list.groupBy { it.group }.map { it.key to it.value.size }
                item { RailRow(Icons.Rounded.Apps, "All", list.size, vodGroup == null) { vodGroup = null } }
                items(groups, key = { it.first }) { (g, n) -> RailRow(Icons.Rounded.Folder, g, n, vodGroup == g) { vodGroup = g } }
            }
        }
        Spacer(Modifier.height(6.dp))
        RailRow(Icons.Rounded.Settings, "Settings", null, false) { app.showSettings = true }
    }
}

@Composable
fun RailRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, count: Int?, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 1.dp).clip(C.small)
            .background(if (selected) C.Accent else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 9.dp),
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
    val now = app.minute
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Box(Modifier.fillMaxHeight().aspectRatio(16f / 9f).clip(C.shape).background(Color.Black)) {
            VideoPanel(app, Modifier.fillMaxSize())
        }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                Clock(app)
            }
            val c = app.current ?: app.shown.getOrNull(app.selected)
            if (c != null) {
                val (p, next) = app.nowNext(c, now)
                Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.Accent, fontSize = 18.sp, fontWeight = FontWeight.SemiBold))
                if (p != null) {
                    Text(p.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${clock(app, p.start)} – ${clock(app, p.stop)}", maxLines = 1, style = TextStyle(color = C.TextSecondary, fontSize = 15.sp))
                        Spacer(Modifier.width(12.dp))
                        Bar((now - p.start).toFloat() / (p.stop - p.start).coerceAtLeast(1), Modifier.weight(1f, fill = false).widthIn(max = 240.dp))
                        Spacer(Modifier.width(12.dp))
                        Text("${((p.stop - now) / 60_000).coerceAtLeast(0)} min left", maxLines = 1, softWrap = false, style = TextStyle(color = C.TextSecondary, fontSize = 15.sp))
                    }
                    p.description?.let { Text(it, maxLines = 4, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.TextSecondary, fontSize = 15.sp, lineHeight = 21.sp)) }
                } else Text("No guide information", style = TextStyle(color = C.TextSecondary, fontSize = 16.sp))
                if (next != null) Text("Next  ${clock(app, next.start)}  ${next.title}", maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.TextSecondary, fontSize = 15.sp))
            }
        }
    }
}

@Composable
fun Clock(app: AppState) {
    if (!app.config.showClock) return
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1_000L * (60 - (System.currentTimeMillis() / 1000) % 60)); now = System.currentTimeMillis() } }
    Text(SimpleDateFormat("EEE d MMM").format(Date(now)) + "  " + clock(app, now), style = TextStyle(color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.Medium))
}

/** A thin progress bar drawn directly (cheaper than a Material indicator in every row). */
@Composable
fun Bar(f: Float, modifier: Modifier) {
    val accent = C.Accent
    Box(modifier.height(4.dp).drawBehind {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(C.Raised, cornerRadius = r)
        drawRoundRect(accent, size = Size(size.width * f.coerceIn(0f, 1f), size.height), cornerRadius = r)
    })
}

/** The libVLC video surface, with a message over the empty frame. */
@Composable
fun VideoPanel(app: AppState, modifier: Modifier) {
    val ps by Player.state.collectAsState()
    Box(modifier, contentAlignment = Alignment.Center) {
        val comp = if (Player.ready) Player.component else null
        if (!Player.ready) {
            Text("Starting the player…", style = TextStyle(color = C.TextSecondary, fontSize = 16.sp))
        } else if (comp == null) {
            Text(
                "VLC wasn't found.\nOn Linux install it with your package manager (for example: sudo apt install vlc), then restart Vivate.",
                Modifier.padding(24.dp), style = TextStyle(color = C.Text, fontSize = 15.sp),
            )
        } else {
            // Vivate draws the frames itself (VLC's own window stayed black on many PCs).
            FrameView(comp, Modifier.fillMaxSize(), fill = Player.ratio == -1f, ratio = Player.ratio?.takeIf { it > 0 })
            if (app.current == null && app.playingVod == null) Text("Pick a channel to start watching", style = TextStyle(color = C.TextSecondary, fontSize = 16.sp))
            if (ps.buffering && !ps.playing) Text("Loading…", Modifier.background(C.Surface.copy(alpha = 0.8f), C.small).padding(12.dp), style = TextStyle(color = C.Text, fontSize = 15.sp))
            ps.error?.let { Text(it, Modifier.background(C.Surface, C.small).padding(12.dp), style = TextStyle(color = C.Error, fontSize = 15.sp)) }
        }
    }
}

@Composable
private fun FullscreenVideo(app: AppState) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        VideoPanel(app, Modifier.fillMaxSize())
        // The zap banner: channel, programme and progress for a few seconds after each change (I shows it again).
        var visible by remember { mutableStateOf(false) }
        LaunchedEffect(app.banner) { visible = true; delay(app.config.zapBannerSec * 1000L); visible = false }
        val c = app.current
        if (visible && c != null && app.playingVod == null) {
            val now = System.currentTimeMillis()
            val (p, next) = app.nowNext(c, now)
            Row(
                Modifier.align(Alignment.BottomCenter).padding(32.dp).fillMaxWidth().background(C.Surface.copy(alpha = 0.92f), C.shape).padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${c.number}", Modifier.padding(end = 16.dp), style = TextStyle(color = C.Accent, fontSize = 28.sp, fontWeight = FontWeight.Bold))
                Logo(app, c, 110, 70)
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(c.name, style = TextStyle(color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold))
                    if (p != null) {
                        Text("${clock(app, p.start)} – ${clock(app, p.stop)}  ${p.title}", maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.Text, fontSize = 17.sp))
                        Bar((now - p.start).toFloat() / (p.stop - p.start).coerceAtLeast(1), Modifier.widthIn(max = 520.dp).fillMaxWidth())
                    }
                    if (next != null) Text("Next  ${clock(app, next.start)}  ${next.title}", maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.TextSecondary, fontSize = 15.sp))
                }
                Clock(app)
            }
        }
    }
}

@Composable
fun Logo(app: AppState, c: Channel, w: Int, h: Int) {
    val shape = when (app.config.logoStyle) { "CIRCLE" -> CircleShape; "SQUARE" -> RoundedCornerShape(2.dp); else -> C.small }
    val scale = if (app.config.bigLogos) 1.2f else 1f
    val url = remember(c.key, app.logoVersion, app.guide, app.config.guideLogosFirst) { app.logoOf(c) }
    Box(Modifier.size(width = (w * scale).dp, height = (h * scale).dp).clip(shape).background(C.Raised), contentAlignment = Alignment.Center) {
        val img = rememberImage(url)
        if (img != null) Image(img, null, Modifier.fillMaxSize().padding(4.dp), contentScale = ContentScale.Fit)
        else Text(c.name.filter { it.isLetterOrDigit() }.take(2).uppercase(), style = TextStyle(color = C.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold))
    }
}

@Composable
private fun ChannelList(app: AppState, modifier: Modifier) {
    val now = app.minute
    val list = app.shown
    val state = rememberLazyListState()
    LaunchedEffect(app.selected, list) {
        val info = state.layoutInfo
        if (list.isNotEmpty() && info.visibleItemsInfo.none { it.index == app.selected && it.offset >= 0 && it.offset + it.size <= info.viewportEndOffset }) {
            state.scrollToItem((app.selected - 2).coerceAtLeast(0))
        }
    }
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val title = when { app.search.isNotBlank() -> "Search"; app.group == ALL -> "All channels"; app.group == FAVORITES -> "Favorites"; app.group == RECENT -> "Recent"; else -> app.group }
            Text(title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.Accent, fontSize = 18.sp, fontWeight = FontWeight.SemiBold))
            SearchBox(app)
        }
        when {
            app.loading -> Text("Loading channels…", Modifier.padding(16.dp), style = TextStyle(color = C.TextSecondary, fontSize = 16.sp))
            app.error != null -> Text(app.error!!, Modifier.padding(16.dp), style = TextStyle(color = C.Error, fontSize = 16.sp))
            list.isEmpty() -> Text(if (app.config.sources.isEmpty()) "Add a playlist in Settings to get started." else "No channels here.", Modifier.padding(16.dp), style = TextStyle(color = C.TextSecondary, fontSize = 16.sp))
        }
        LazyColumn(Modifier.fillMaxSize(), state = state, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(list, key = { i, c -> "${c.key}#$i" }, contentType = { _, _ -> "channel" }) { i, c ->
                ChannelRow(app, c, i, i == app.selected, c == app.current, now)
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
private fun ChannelRow(app: AppState, c: Channel, index: Int, selected: Boolean, playing: Boolean, now: Long) {
    val p = remember(c.key, now, app.guide) { app.nowNext(c, now).first }
    androidx.compose.foundation.ContextMenuArea(items = {
        listOf(
            androidx.compose.foundation.ContextMenuItem("Add to multi-view") { app.say(if (MultiView.add(c)) "In multi-view (${MultiView.channels.size} of 4)" else "Multi-view is full (4)") },
            androidx.compose.foundation.ContextMenuItem("Record now (1 hour or to the end of the programme)") { app.record(c, app.nowNext(c, System.currentTimeMillis()).first) },
        )
    }) {
    Row(
        Modifier.fillMaxWidth().height(if (app.config.bigLogos) 72.dp else 62.dp).clip(C.small)
            .background(if (selected) C.Selected else C.Surface)
            .clickable { app.selected = index; app.activate() }.padding(horizontal = 12.dp)
            .then(Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (app.config.showNumbers) Text("${app.numberOf(c, index)}", Modifier.width(56.dp), style = TextStyle(color = if (playing) C.Accent else C.TextSecondary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold))
        Logo(app, c, 72, 46)
        Spacer(Modifier.width(14.dp))
        Text(c.name, Modifier.weight(0.4f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = if (playing) C.Accent else C.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold))
        Column(Modifier.weight(0.6f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (p != null) {
                Text(p.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.TextSecondary, fontSize = 14.sp))
                Bar((now - p.start).toFloat() / (p.stop - p.start).coerceAtLeast(1), Modifier.fillMaxWidth())
            }
        }
        if (playing) Icon(Icons.Rounded.PlayArrow, null, tint = C.Accent, modifier = Modifier.padding(start = 8.dp).size(20.dp))
        val fav = app.isFavorite(c)
        Icon(
            if (fav) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Favorite",
            tint = if (fav) Color(0xFFFFC23D) else C.TextSecondary,
            modifier = Modifier.padding(start = 8.dp).size(22.dp).clickable { app.toggleFavorite(c) },
        )
    }
    }
}

/** "Update available" bar at the top: Update downloads and installs the new version (checked at each start). */
@Composable
private fun UpdateBar(modifier: Modifier) {
    var update by remember { mutableStateOf<Updater.Update?>(null) }
    var progress by remember { mutableStateOf(-1) }
    var error by remember { mutableStateOf<String?>(null) }
    var hidden by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { update = Updater.check() }
    val u = update ?: return
    if (hidden) return
    Row(
        modifier.padding(top = 12.dp).background(C.Raised, C.shape).padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            error ?: if (progress >= 0) "Downloading Vivate ${u.version}… $progress%" else "Vivate ${u.version} is available (you have ${Updater.current})",
            style = TextStyle(color = C.Text, fontSize = 15.sp),
        )
        if (progress < 0) {
            Button("Update", primary = true) {
                progress = 0
                scope.launch { error = Updater.install(u) { progress = it }; if (error != null) progress = -1 }
            }
            Button("Later") { hidden = true }
        }
    }
}

private val arrows = mapOf(
    Key.DirectionUp to androidx.compose.ui.focus.FocusDirection.Up, Key.DirectionDown to androidx.compose.ui.focus.FocusDirection.Down,
    Key.DirectionLeft to androidx.compose.ui.focus.FocusDirection.Left, Key.DirectionRight to androidx.compose.ui.focus.FocusDirection.Right,
)
