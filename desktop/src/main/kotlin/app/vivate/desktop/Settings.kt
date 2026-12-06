package app.vivate.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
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
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.util.UUID

/** Settings in its own window (the video surface would cover anything drawn over the main window). */
@Composable
fun SettingsWindow(app: AppState) {
    DialogWindow(
        onCloseRequest = { app.showSettings = false },
        state = rememberDialogState(size = DpSize(780.dp, 820.dp)),
        title = "Vivate settings",
    ) {
        Column(Modifier.fillMaxSize().background(C.Background).verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Playlists", style = TextStyle(color = C.Accent, fontSize = 22.sp, fontWeight = FontWeight.Bold))
            if (app.config.sources.isEmpty()) Text("No playlists yet. Add one below.", style = TextStyle(color = C.TextSecondary, fontSize = 15.sp))
            LazyColumn(Modifier.heightIn(max = 220.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(app.config.sources, key = { it.id }) { s ->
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
                        Icon(Icons.Rounded.Delete, "Remove", tint = C.TextSecondary, modifier = Modifier.size(22.dp).clickable { app.removeSource(s.id) })
                    }
                }
            }
            AddPlaylist(app)
            BackupRow(app)
            Spacer(Modifier.height(8.dp))
            Text("Keys: ↑ ↓ move or change channel · Enter play / fullscreen · F fullscreen · Esc back · Space pause · digits pick a channel number · + − volume",
                style = TextStyle(color = C.TextSecondary, fontSize = 13.sp))
            Text("Vivate by Dex1337x · Based on Tiviate by Amit Kumar (github.com/Amitk2108), GNU GPL v3.0 · Video by VLC (LGPL)",
                style = TextStyle(color = C.TextSecondary, fontSize = 12.sp))
        }
    }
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
    Text("Backup", style = TextStyle(color = C.Accent, fontSize = 18.sp, fontWeight = FontWeight.SemiBold))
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
