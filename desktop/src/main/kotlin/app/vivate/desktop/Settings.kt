package app.vivate.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.rememberDialogState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import app.tiviate.core.sports.Leagues
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.util.UUID

/** Settings in its own window (it stays clear of the video), in tabs like the Android app's sections. */
@Composable
fun SettingsWindow(app: AppState) {
    DialogWindow(
        onCloseRequest = { app.showSettings = false },
        state = rememberDialogState(size = DpSize(900.dp, 760.dp)),
        title = "Vivate settings",
    ) {
        var tab by remember { mutableStateOf(if (app.config.sources.isEmpty()) 0 else 0) }
        // Owner (14 Dec 2026): VPN is off on PC for now (it broke the internet), so no VPN tab.
        val tabs = listOf("Playlists", "Appearance", "Playback", "Channels", "VPN", "Addons", "Backup", "About")
            .filter { it != "VPN" || Vpn.ENABLED }
        Row(Modifier.fillMaxSize().background(C.Background)) {
            Column(Modifier.width(200.dp).fillMaxHeight().background(C.Surface).padding(vertical = 16.dp)) {
                tabs.forEachIndexed { i, label ->
                    RailRow(
                        when (label) { "Playlists" -> Icons.Rounded.PlaylistPlay; "Appearance" -> Icons.Rounded.Palette; "Playback" -> Icons.Rounded.PlayCircle; "Channels" -> Icons.Rounded.LiveTv; "VPN" -> Icons.Rounded.VpnKey; "Addons" -> Icons.Rounded.Extension; "Backup" -> Icons.Rounded.Backup; else -> Icons.Rounded.Info },
                        label, null, tab == i,
                    ) { tab = i }
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (tabs.getOrNull(tab)) {
                    "Playlists" -> PlaylistsTab(app)
                    "Appearance" -> AppearanceTab(app)
                    "Playback" -> PlaybackTab(app)
                    "Channels" -> ChannelsTab(app)
                    "VPN" -> VpnTab(app)
                    "Addons" -> AddonsTab(app)
                    "Backup" -> BackupRow(app)
                    else -> AboutTab()
                }
            }
        }
    }
}

@Composable
private fun Heading(text: String) = Text(text, style = TextStyle(color = C.Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold))

@Composable
private fun Caption(text: String) = Text(text, style = TextStyle(color = C.TextSecondary, fontSize = 13.sp))

@Composable
private fun Toggle(label: String, on: Boolean, onChange: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(C.small).background(C.Surface).clickable(onClick = onChange).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = TextStyle(color = C.Text, fontSize = 15.sp))
        Box(Modifier.size(width = 40.dp, height = 22.dp).clip(RoundedCornerShape(11.dp)).background(if (on) C.Accent else C.Raised), contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart) {
            Box(Modifier.padding(3.dp).size(16.dp).clip(RoundedCornerShape(8.dp)).background(Color.White))
        }
    }
}

@Composable
private fun Choice(label: String, value: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(C.small).background(C.Surface).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = TextStyle(color = C.Text, fontSize = 15.sp))
        Text(value, style = TextStyle(color = C.Accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
    }
}

private fun <T> List<T>.after(v: T): T = this[(indexOf(v).coerceAtLeast(0) + 1) % size]

@Composable
private fun PlaylistsTab(app: AppState) {
    var editing by remember { mutableStateOf<String?>(null) }
    Heading("Playlists")
    PhoneLinkBox(app)
    if (app.config.sources.isEmpty()) Caption("No playlists yet. Add one below, or restore a backup from the phone or TV in Backup.")
    app.config.sources.forEach { s ->
        val active = s.id == app.active?.id
        Row(
            Modifier.fillMaxWidth().clip(C.small).background(if (active) C.Selected else C.Surface)
                .clickable { app.setActive(s.id) }.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.CheckCircle, null, tint = if (active) C.Accent else C.Raised, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(s.name, style = TextStyle(color = C.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold))
                Text(when (s.kind) { "xtream" -> "Xtream Codes"; "file" -> "M3U file"; else -> "M3U link" }, style = TextStyle(color = C.TextSecondary, fontSize = 13.sp))
            }
            Icon(Icons.Rounded.Edit, "Edit", tint = C.TextSecondary, modifier = Modifier.padding(end = 12.dp).size(22.dp).clickable { editing = if (editing == s.id) null else s.id })
            Icon(Icons.Rounded.Refresh, "Update", tint = C.TextSecondary, modifier = Modifier.padding(end = 12.dp).size(22.dp).clickable { app.setActive(s.id); app.reload() })
            Icon(Icons.Rounded.Delete, "Remove", tint = C.TextSecondary, modifier = Modifier.size(22.dp).clickable { app.removeSource(s.id) })
        }
        if (editing == s.id) EditPlaylist(app, s) { editing = null }
    }
    // Vivate: the TV guide (EPG) for the playlist in use.
    Heading("TV guide (EPG)")
    Caption(app.guideStatus.ifBlank { "Pick a playlist to load its guide." })
    Toggle("Only my guide links (not the provider's own guide too)", app.config.onlyMyGuides) { app.update { it.copy(onlyMyGuides = !it.onlyMyGuides) }; app.reload() }
    // Owner (14 Dec 2026): guides for every playlist, not one playlist at a time.
    Text("Guide links for all playlists", style = TextStyle(color = C.Text, fontSize = 15.sp))
    app.config.guides.forEach { g ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(g, Modifier.weight(1f), style = TextStyle(color = C.TextSecondary, fontSize = 13.sp), maxLines = 1)
            Icon(Icons.Rounded.Delete, "Remove", tint = C.TextSecondary, modifier = Modifier.size(22.dp).clickable {
                app.update { it.copy(guides = it.guides - g) }; app.reload()
            })
        }
    }
    var newGuide by remember { mutableStateOf("") }
    Field("Add a guide link (XMLTV, .xml or .xml.gz)", newGuide) { newGuide = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button("Add guide") {
            val u = newGuide.trim()
            if (u.startsWith("http") && u !in app.config.guides) { app.update { it.copy(guides = it.guides + u) }; newGuide = ""; app.reload() }
        }
        val mine = "https://raw.githubusercontent.com/Dex1337x/my-epg/epg/epg.xml.gz"
        if (mine !in app.config.guides) Button("Add the Vivate guide") { app.update { it.copy(guides = it.guides + mine) }; app.reload() }
    }
    Caption("A playlist can also have its own guide links (✎ button).")
    Button("Reload the guide") { app.reload() }
    AddPlaylist(app)
}

@Composable
private fun AppearanceTab(app: AppState) {
    val c = app.config
    Heading("Appearance")
    Text("Accent colour", style = TextStyle(color = C.Text, fontSize = 15.sp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(0xFF2F80FF, 0xFF00B8D4, 0xFF7C4DFF, 0xFF00C853, 0xFFFF6D00, 0xFFFF4081, 0xFFFFC23D, 0xFFE53935).forEach { col ->
            Box(Modifier.size(34.dp).clip(RoundedCornerShape(17.dp)).background(Color(col.toInt())).clickable { app.update { it.copy(accent = col) } }, contentAlignment = Alignment.Center) {
                if (c.accent == col) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
    }
    Choice("Background", mapOf("NAVY" to "Navy", "BLACK" to "Black (OLED)", "GREY" to "Grey", "PURPLE" to "Purple")[c.theme] ?: "Navy") {
        app.update { it.copy(theme = listOf("NAVY", "BLACK", "GREY", "PURPLE").after(it.theme)) }
    }
    Choice("Text size", mapOf(0.9f to "Small", 1f to "Normal", 1.15f to "Large", 1.3f to "Extra large")[c.fontScale] ?: "Normal") {
        app.update { it.copy(fontScale = listOf(0.9f, 1f, 1.15f, 1.3f).after(it.fontScale)) }
    }
    Toggle("Show the clock", c.showClock) { app.update { it.copy(showClock = !it.showClock) } }
    Choice("Logo shape", mapOf("ROUNDED" to "Rounded", "SQUARE" to "Square", "CIRCLE" to "Circle")[c.logoStyle] ?: "Rounded") {
        app.update { it.copy(logoStyle = listOf("ROUNDED", "SQUARE", "CIRCLE").after(it.logoStyle)) }
    }
    Toggle("Bigger logos", c.bigLogos) { app.update { it.copy(bigLogos = !it.bigLogos) } }
    Toggle("Guide logos before the playlist's", c.guideLogosFirst) { app.update { it.copy(guideLogosFirst = !it.guideLogosFirst) } }
    Text("Logos folder (picons)", style = TextStyle(color = C.Text, fontSize = 15.sp))
    Caption("Pictures named like a channel (\"BBC One.png\", \"tvp1.png\") replace its logo. Subfolders are read too.")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(if (c.logoFolder == null) "Choose a folder…" else "Change folder…") {
            val chooser = javax.swing.JFileChooser().apply { fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY; dialogTitle = "Choose the logos folder" }
            if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) app.setLogoFolder(chooser.selectedFile.absolutePath)
        }
        if (c.logoFolder != null) Button("Stop using it") { app.setLogoFolder(null) }
    }
    c.logoFolder?.let { Caption("$it · ${LogoFolder.byName.size} pictures") }
    Toggle("24-hour clock", c.clock24) { app.update { it.copy(clock24 = !it.clock24) } }
    Choice("Channel banner shows for", "${c.zapBannerSec} s") { app.update { it.copy(zapBannerSec = listOf(3, 4, 6, 8).after(it.zapBannerSec)) } }
    Choice("TV guide shows", "${c.guideHours} hours") { app.update { it.copy(guideHours = listOf(2, 3, 4, 6).after(it.guideHours)) } }
}

@Composable
private fun PlaybackTab(app: AppState) {
    val c = app.config
    Heading("Playback")
    Caption("Vivate plays through VLC with your graphics card's hardware decoder.")
    Choice("Buffer", "${c.bufferMs / 1000.0} s") { app.update { it.copy(bufferMs = listOf(500, 1000, 1500, 3000, 5000, 8000).after(it.bufferMs)) } }
    Caption("More buffer rides out a shaky connection; less starts channels faster.")
    Toggle("Hardware decoding", c.hardwareDecoding) { app.update { it.copy(hardwareDecoding = !it.hardwareDecoding) } }
    val langs = listOf("" to "As the channel sends it", "pol" to "Polish", "eng" to "English", "gle" to "Irish", "ger" to "German", "fre" to "French", "spa" to "Spanish", "ita" to "Italian")
    Choice("Sound language", langs.firstOrNull { it.first == c.audioLanguage }?.second ?: c.audioLanguage) { app.update { it.copy(audioLanguage = langs.map { l -> l.first }.after(it.audioLanguage)) } }
    Toggle("Subtitles on", c.subtitlesOn) { app.update { it.copy(subtitlesOn = !it.subtitlesOn) } }
    if (c.subtitlesOn) Choice("Subtitle language", langs.firstOrNull { it.first == c.subtitleLanguage }?.second?.replace("As the channel sends it", "Any") ?: c.subtitleLanguage) {
        app.update { it.copy(subtitleLanguage = langs.map { l -> l.first }.after(it.subtitleLanguage)) }
    }
    Caption("Languages apply from the next channel or film. S while watching switches subtitles, A the sound track.")
    Toggle("Deinterlace (smoother 50i sport and news)", c.deinterlace) { app.update { it.copy(deinterlace = !it.deinterlace) } }
    Toggle("Play the last channel when Vivate opens", c.playLastOnStart) { app.update { it.copy(playLastOnStart = !it.playLastOnStart) } }
    Toggle("Open fullscreen", c.startFullscreen) { app.update { it.copy(startFullscreen = !it.startFullscreen) } }
    Toggle("Load the TV guide", c.loadGuide) { app.update { it.copy(loadGuide = !it.loadGuide) } }
    Toggle("Load movies and series (Xtream)", c.loadMovies) { app.update { it.copy(loadMovies = !it.loadMovies) } }
    Heading("Remote and controller")
    val sides = mapOf("LIST_GUIDE" to "Left: channel list · Right: TV guide", "GUIDE_LIST" to "Left: TV guide · Right: channel list", "GUIDE_BOTH" to "Left and Right: TV guide")
    Choice("Left / Right while watching fullscreen", sides[c.sideKeys] ?: sides.values.first()) { app.update { it.copy(sideKeys = sides.keys.toList().after(it.sideKeys)) } }
    val ups = mapOf("ZAP" to "Change channel", "GUIDE" to "Open the TV guide")
    Choice("Up / Down while watching fullscreen", ups[c.upDown] ?: ups.values.first()) { app.update { it.copy(upDown = ups.keys.toList().after(it.upDown)) } }
    Toggle("Back (Esc) in the guide returns to the channel", c.guideBackToChannel) { app.update { it.copy(guideBackToChannel = !it.guideBackToChannel) } }
    Toggle("Game controller", c.controller) { app.update { it.copy(controller = !it.controller) } }
    Choice("Hidden films and series", if (c.hiddenVod.isEmpty()) "None" else "${c.hiddenVod.size} · click to show them all") { app.update { it.copy(hiddenVod = emptyList()) } }
    Caption("Keys while watching: A sound track · S subtitles · Z picture shape · T sleep timer · Space pause · M mute · +/- volume · F fullscreen · I info.")
    Caption("D-pad or left stick: arrows · A / Cross: OK · B / Circle: back · X: info (on a poster: its menu) · Y: fullscreen · LB / RB: channel down / up · triggers: volume · View / Share: previous channel. Windows takes Xbox (XInput) controllers; PlayStation pads work through Steam or DS4Windows.")
    Caption("Changes to playback apply from the next channel.")
}

@Composable
private fun ChannelsTab(app: AppState) {
    val c = app.config
    Heading("Channels")
    Toggle("Show channel numbers", c.showNumbers) { app.update { it.copy(showNumbers = !it.showNumbers) } }
    Toggle("Number every group from 1", c.numberEachGroup) { app.update { it.copy(numberEachGroup = !it.numberEachGroup) } }
    val sorts = mapOf("PLAYLIST" to "As in the playlist", "NAME" to "By name", "NUMBER" to "By number")
    Choice("Sort channels", sorts[c.sortChannels] ?: "As in the playlist") { app.update { it.copy(sortChannels = sorts.keys.toList().after(it.sortChannels)) } }
    Toggle("Tidier channel names (no \"UK:\", \"|PL|\" tags)", c.tidyNames) { app.update { it.copy(tidyNames = !it.tidyNames) }; app.reload() }
    Toggle("Swap channel up and down", c.swapUpDown) { app.update { it.copy(swapUpDown = !it.swapUpDown) } }
    Choice("Update the guide every", "${c.guideEveryHours} hours") { app.update { it.copy(guideEveryHours = listOf(2, 4, 6, 12, 24).after(it.guideEveryHours)) } }
    Heading("Parental control")
    var newPin by remember { mutableStateOf("") }
    Field(if (c.pinHash == null) "New PIN (4 digits or more)" else "Change PIN (4 digits or more)", newPin, secret = true) { newPin = it.filter(Char::isDigit).take(8) }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button("Save PIN", primary = true) { if (newPin.length >= 4) { app.setPin(newPin); newPin = "" } }
        if (c.pinHash != null) Button("Remove PIN") { app.setPin(null); app.update { it.copy(lockedGroups = emptyList()) } }
    }
    if (c.pinHash != null) {
        Caption("Locked groups ask for the PIN before playing (then stay open for 10 minutes).")
        app.allGroups.forEach { g ->
            val k = "${app.active?.id}|$g"
            Toggle("Lock: $g", k in c.lockedGroups) { app.update { it.copy(lockedGroups = if (k in it.lockedGroups) it.lockedGroups - k else it.lockedGroups + k) } }
        }
    }
    Text("Groups", style = TextStyle(color = C.Text, fontSize = 15.sp))
    Caption("Click a group to hide or show it in the list.")
    app.allGroups.forEach { g ->
        val hidden = app.isHidden(g)
        Row(Modifier.fillMaxWidth().clip(C.small).background(C.Surface).clickable { app.toggleHidden(g) }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (hidden) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, null, tint = if (hidden) C.TextSecondary else C.Accent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Text(g, style = TextStyle(color = if (hidden) C.TextSecondary else C.Text, fontSize = 15.sp))
        }
    }
}

@Composable
private fun AboutTab() {
    Heading("About")
    Row(verticalAlignment = Alignment.CenterVertically) {
        VivateMark(56)
        Spacer(Modifier.width(14.dp))
        Text("Vivate " + (System.getProperty("jpackage.app-version") ?: "desktop"), style = TextStyle(color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold))
    }
    Caption("Keys: ↑ ↓ move or change channel · Enter play / fullscreen · F fullscreen · Esc back · Backspace previous channel · Space pause · M mute · I info · digits pick a channel number · + − volume")
    Caption("Vivate by Dex1337x · github.com/Dex1337x")
    Caption("Based on Tiviate by Amit Kumar (github.com/Amitk2108), GNU GPL v3.0 · Video by VLC (LGPL)")
}

@Composable
private fun AddPlaylist(app: AppState) {
    var kind by remember { mutableStateOf("xtream") }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var epg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Text("Add a playlist", style = TextStyle(color = C.Accent, fontSize = 18.sp, fontWeight = FontWeight.SemiBold))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("xtream" to "Xtream Codes", "m3u" to "M3U link", "file" to "M3U file").forEach { (k, label) ->
            Text(label, Modifier.clip(C.small).background(if (kind == k) C.Accent else C.Surface).clickable { kind = k; message = null }.padding(horizontal = 16.dp, vertical = 10.dp),
                style = TextStyle(color = if (kind == k) Color.White else C.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold))
        }
    }
    Field("Name", name) { name = it }
    when (kind) {
        "xtream" -> {
            Field("Server (http://host:port)", url) { url = it }
            Field("Username", user) { user = it }
            Field("Password", pass, secret = true) { pass = it }
        }
        "m3u" -> {
            Field("Playlist link", url) { url = it }
            Field("Guide (XMLTV) link, optional", epg) { epg = it }
        }
        else -> {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button("Choose file…") {
                    val d = FileDialog(null as Frame?, "Choose an M3U playlist", FileDialog.LOAD)
                    d.isVisible = true
                    if (d.file != null) { url = java.io.File(d.directory, d.file).absolutePath; if (name.isBlank()) name = d.file.substringBeforeLast('.') }
                }
                Text(url.ifBlank { "No file chosen" }, style = TextStyle(color = C.TextSecondary, fontSize = 13.sp))
            }
            Field("Guide (XMLTV) link, optional", epg) { epg = it }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(if (busy) "Checking…" else "Add playlist", primary = true) {
            if (busy) return@Button
            val s = Source(
                id = UUID.randomUUID().toString(), name = name.ifBlank { if (kind == "xtream") "Xtream" else "Playlist" },
                kind = kind, url = url.trim(), user = user, pass = pass, epgUrl = epg.trim(),
            )
            if (s.url.isBlank()) { message = "Enter the server or link first."; return@Button }
            busy = true
            scope.launch {
                val problem = if (kind == "xtream") withContext(Dispatchers.IO) { Loader.checkXtream(s) } else null
                busy = false
                if (problem != null) message = problem else {
                    app.addSource(s)
                    name = ""; url = ""; user = ""; pass = ""; epg = ""; message = "Added ${s.name}."
                }
            }
        }
        message?.let { Text(it, style = TextStyle(color = C.TextSecondary, fontSize = 14.sp)) }
    }
}

@Composable
private fun BackupRow(app: AppState) {
    var message by remember { mutableStateOf<String?>(null) }
    Heading("Backup")
    Text("The same backup file works on the phone, TV and PC: playlists and favourites move across.", style = TextStyle(color = C.TextSecondary, fontSize = 13.sp))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button("Restore a backup…", primary = app.config.sources.isEmpty()) {
            val d = FileDialog(null as Frame?, "Choose a Vivate backup", FileDialog.LOAD)
            d.isVisible = true
            if (d.file != null) message = app.restore(java.io.File(d.directory, d.file))
        }
        Button("Save a backup…") {
            val d = FileDialog(null as Frame?, "Save a Vivate backup", FileDialog.SAVE)
            d.file = "vivate-backup-" + java.text.SimpleDateFormat("yyyy-MM-dd").format(java.util.Date()) + ".json"
            d.isVisible = true
            if (d.file != null) message = app.backup(java.io.File(d.directory, d.file))
        }
        message?.let { Text(it, style = TextStyle(color = C.TextSecondary, fontSize = 14.sp)) }
    }
}

@Composable
private fun Field(label: String, value: String, secret: Boolean = false, onChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = TextStyle(color = C.TextSecondary, fontSize = 13.sp))
        BasicTextField(
            value, onChange, singleLine = true,
            textStyle = TextStyle(color = C.Text, fontSize = 15.sp), cursorBrush = SolidColor(C.Accent),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions.Default,
            modifier = Modifier.fillMaxWidth().background(C.Surface, C.small).padding(horizontal = 12.dp, vertical = 10.dp),
        )
    }
}

@Composable
fun Button(label: String, primary: Boolean = false, onClick: () -> Unit) {
    Text(label, Modifier.clip(C.small).background(if (primary) C.Accent else C.Raised).clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 10.dp),
        style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold))
}

/** Vivate: saved WireGuard VPNs with a selector, Connect / Disconnect (see [Vpn]). */
@Composable
private fun VpnTab(app: AppState) {
    val c = app.config
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("Checking…") }
    var busy by remember { mutableStateOf(false) }
    var provider by remember { mutableStateOf(Vpn.providers.first()) }
    var name by remember { mutableStateOf("") }
    var ovUser by remember { mutableStateOf("") }
    var ovPass by remember { mutableStateOf("") }
    suspend fun refresh() { status = if (Vpn.isUp()) "Connected" else "Not connected" }
    LaunchedEffect(Unit) { refresh() }
    val active = c.vpnProfiles.firstOrNull { it.id == c.vpnActive } ?: c.vpnProfiles.firstOrNull()
    Heading("VPN")
    Caption("WireGuard (.conf) or OpenVPN (.ovpn) files; OpenVPN uses the official OpenVPN client. WireGuard VPNs (Surfshark, Proton VPN, Mullvad, Windscribe, IVPN, AirVPN or any WireGuard server). On a PC the whole computer goes through the VPN while it is on. Uses the official WireGuard app on Windows and wireguard-tools on Linux; connecting asks for the administrator password.")
    Vpn.missing()?.let { Caption(it) }
    Text("Status: $status", style = TextStyle(color = if (status == "Connected") C.Accent else C.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
    if (c.vpnProfiles.isNotEmpty()) {
        Choice("VPN in use", active?.name ?: "") {
            val ids = c.vpnProfiles.map { it.id }
            app.update { it.copy(vpnActive = ids.after(active?.id ?: ids.first())) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(if (busy) "Working…" else "Connect", primary = true) {
                val p = active ?: return@Button
                if (!busy) { busy = true; scope.launch { status = Vpn.connect(p) ?: "Connected"; busy = false } }
            }
            Button("Disconnect") { if (!busy) { busy = true; scope.launch { Vpn.disconnect(); refresh(); busy = false } } }
            Button("Remove this VPN") {
                val id = active?.id ?: return@Button
                app.update { it.copy(vpnProfiles = it.vpnProfiles.filter { p -> p.id != id }, vpnActive = null) }
            }
        }
        Toggle("Connect when Vivate starts", c.vpnAuto) { app.update { it.copy(vpnAuto = !it.vpnAuto) } }
    }
    Heading("Private Internet Access")
    Caption("Log in with your PIA account: Vivate makes a fresh WireGuard key for the server you pick and connects it like the VPNs above.")
    Field("PIA username", c.piaUser) { v -> app.update { it.copy(piaUser = v.trim()) } }
    Field("PIA password", c.piaPass, secret = true) { v -> app.update { it.copy(piaPass = v) } }
    var regions by remember { mutableStateOf<List<Pia.Region>>(emptyList()) }
    LaunchedEffect(Unit) { regions = runCatching { Pia.regions() }.getOrDefault(emptyList()) }
    Choice("PIA server", if (c.piaRegion == Pia.AUTO) "Auto (fastest)" else regions.firstOrNull { it.id == c.piaRegion }?.name ?: c.piaRegion) {
        val ids = listOf(Pia.AUTO) + regions.map { it.id }
        app.update { it.copy(piaRegion = ids.after(it.piaRegion)) }
    }
    Button(if (busy) "Working…" else "Connect PIA", primary = true) {
        if (!busy) {
            busy = true
            scope.launch {
                status = runCatching {
                    val conf = Pia.config(c.piaUser, c.piaPass, c.piaRegion)
                    val p = VpnProfile("pia", "Private Internet Access", "PIA", conf)
                    app.update { cfg -> cfg.copy(vpnProfiles = cfg.vpnProfiles.filter { it.id != "pia" } + p, vpnActive = "pia") }
                    Vpn.connect(p) ?: "Connected"
                }.getOrElse { it.message ?: "Couldn't connect" }
                busy = false
            }
        }
    }
    Heading("Add a VPN")
    Choice("Provider", provider) { provider = Vpn.providers.after(provider) }
    Field("Name (optional)", name) { name = it }
    Field("OpenVPN username (if the .ovpn asks for one)", ovUser) { ovUser = it }
    Field("OpenVPN password", ovPass, secret = true) { ovPass = it }
    Button("Choose the .conf or .ovpn file…") {
        val dialog = java.awt.FileDialog(null as java.awt.Frame?, "VPN file (.conf or .ovpn)", java.awt.FileDialog.LOAD)
        dialog.isVisible = true
        val file = dialog.files.firstOrNull() ?: return@Button
        val text = runCatching { if (file.length() > 256 * 1024) "" else file.readText() }.getOrDefault("")
        val err = Vpn.check(text)
        if (err != null) { status = err; return@Button }
        val p = VpnProfile("wg" + System.currentTimeMillis().toString(36), name.trim().ifBlank { "$provider · ${file.nameWithoutExtension}" }, provider, text, ovUser.trim(), ovPass)
        ovUser = ""; ovPass = ""
        app.update { it.copy(vpnProfiles = it.vpnProfiles + p, vpnActive = p.id) }
        name = ""
        status = "Added ${p.name}. Press Connect."
    }
    Caption("Get the .conf on your provider's site (signed in), e.g. Surfshark: VPN → Manual setup → WireGuard; Proton: Downloads → WireGuard configuration; Mullvad: WireGuard configuration.")
}

/** Vivate: addon links (Stremio-style manifest.json or stremio://). */
@Composable
private fun AddonsTab(app: AppState) {
    var link by remember { mutableStateOf("") }
    val c = app.config
    Heading("Sports")
    Toggle("Live scores and today's games (from ESPN)", c.sports) { app.update { it.copy(sports = !it.sports) } }
    if (c.sports) {
        val picked = c.sportsLeagues.ifEmpty { Leagues.defaults("IE").toList() }
        Leagues.ALL.forEach { l ->
            Toggle(l.name, l.id in picked) { app.update { it.copy(sportsLeagues = if (l.id in picked) picked - l.id else picked + l.id) } }
        }
    }
    Heading("Addons")
    Caption("Stremio-style addons: their films and series appear under Addons in the menu.")
    Toggle("P2P sources (torrents), played while they download", app.config.p2p) { app.update { it.copy(p2p = !it.p2p) } }
    app.config.addons.forEach { a ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(Addons.base(a), Modifier.weight(1f), style = TextStyle(color = C.Text, fontSize = 14.sp))
            Button("Remove") { app.update { it.copy(addons = it.addons - a) } }
        }
    }
    Field("Addon link (manifest.json)", link) { link = it }
    Button("Add", primary = true) {
        val l = link.trim()
        if (l.startsWith("http") || l.startsWith("stremio://")) { app.update { it.copy(addons = it.addons + l) }; link = "" }
    }
}

/** Vivate: send a playlist, addon or VPN file from the phone (see [PhoneLink]). */
@Composable
private fun PhoneLinkBox(app: AppState) {
    var link by remember { mutableStateOf<PhoneLink?>(null) }
    var code by remember { mutableStateOf("") }
    DisposableEffect(Unit) { onDispose { link?.stop() } }
    LaunchedEffect(link) { while (link != null) { code = link?.code.orEmpty(); kotlinx.coroutines.delay(1_000) } }
    val l = link
    if (l == null) {
        Button("Add from your phone…") {
            link = PhoneLink { f ->
                val name = f["name"].orEmpty().trim()
                when (f["type"]) {
                    "xtream" -> {
                        val server = f["server"].orEmpty().trim()
                        if (server.isBlank() || f["username"].isNullOrBlank() || f["password"].isNullOrBlank()) return@PhoneLink "Server, username and password are all required"
                        app.addSource(Source(java.util.UUID.randomUUID().toString(), name.ifBlank { server.substringAfter("://").substringBefore(':') }, "xtream", server, f["username"]!!.trim(), f["password"]!!))
                    }
                    "m3u" -> {
                        val url = f["url"].orEmpty().trim()
                        if (!url.startsWith("http")) return@PhoneLink "Enter a link starting with http:// or https://"
                        app.addSource(Source(java.util.UUID.randomUUID().toString(), name.ifBlank { url.substringAfter("://").substringBefore('/') }, "m3u", url))
                    }
                    "addon" -> {
                        val a = f["addon"].orEmpty().trim()
                        if (!a.startsWith("http") && !a.startsWith("stremio://")) return@PhoneLink "Enter the addon's manifest.json link"
                        app.update { it.copy(addons = it.addons + a) }
                    }
                    "wireguard" -> {
                        val text = f["config"].orEmpty()
                        Vpn.check(text)?.let { return@PhoneLink it }
                        val p = VpnProfile("wg" + System.currentTimeMillis().toString(36), name.ifBlank { f["provider"].orEmpty().ifBlank { "WireGuard" } }, f["provider"].orEmpty().ifBlank { "Other WireGuard" }, text)
                        app.update { it.copy(vpnProfiles = it.vpnProfiles + p, vpnActive = p.id) }
                    }
                    else -> return@PhoneLink "Nothing to add"
                }
                app.say("Added from your phone")
                null
            }.also { if (!it.start()) app.say("Couldn't open the phone link (ports 8765-8775 busy)") }
        }
    } else {
        Column(Modifier.fillMaxWidth().background(C.Surface, C.shape).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("On your phone (same Wi-Fi) open:", style = TextStyle(color = C.TextSecondary, fontSize = 14.sp))
            Text(l.address() ?: "This PC isn't on a network", style = TextStyle(color = C.Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold))
            Text("Code: $code", style = TextStyle(color = C.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold))
            Caption("Send a playlist login or link, an addon or a WireGuard VPN file. Your firewall may ask to allow Vivate on private networks.")
            Button("Close") { l.stop(); link = null }
        }
    }
}

/** Vivate: a playlist's details: name, link or login, guide (EPG) links and user agent. */
@Composable
private fun EditPlaylist(app: AppState, s: Source, onDone: () -> Unit) {
    var name by remember(s.id) { mutableStateOf(s.name) }
    var url by remember(s.id) { mutableStateOf(s.url) }
    var user by remember(s.id) { mutableStateOf(s.user) }
    var pass by remember(s.id) { mutableStateOf(s.pass) }
    var epg by remember(s.id) { mutableStateOf(s.epgUrl) }
    var ua by remember(s.id) { mutableStateOf(s.userAgent) }
    Column(Modifier.fillMaxWidth().background(C.Raised, C.small).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("Name", name) { name = it }
        if (s.kind != "file") Field(if (s.kind == "xtream") "Server" else "Playlist link", url) { url = it }
        if (s.kind == "xtream") { Field("Username", user) { user = it }; Field("Password", pass, secret = true) { pass = it } }
        Field("Guide (EPG) links, one per line or comma-separated", epg) { epg = it }
        Field("User agent (optional)", ua) { ua = it }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button("Save changes", primary = true) {
                app.updateSource(s.copy(name = name.trim().ifBlank { s.name }, url = url.trim(), user = user.trim(), pass = pass, epgUrl = epg.trim(), userAgent = ua.trim()))
                onDone()
            }
            Button("Cancel") { onDone() }
        }
    }
}
