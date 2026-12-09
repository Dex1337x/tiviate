package app.tiviate.ui.welcome

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import app.tiviate.R
import app.tiviate.data.db.PlaylistType
import app.tiviate.ui.LocalNavigator
import app.tiviate.ui.Screen
import app.tiviate.ui.components.FocusSurface
import app.tiviate.ui.theme.Tokens
import app.tiviate.ui.t
import kotlinx.coroutines.launch

@Composable
fun WelcomeScreen() {
    val nav = LocalNavigator.current
    val first = remember { FocusRequester() }
    Column(
        Modifier.fillMaxSize().padding(Tokens.SafeMargin).verticalScroll(androidx.compose.foundation.rememberScrollState()).testTag("welcome_screen"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        app.tiviate.ui.components.TiviateMark(112.dp) // Tiviate Mod: as the dark app icon
        Spacer(Modifier.height(16.dp))
        Text(t("Welcome to Vivate"), style = TextStyle(color = Tokens.Text, fontSize = Tokens.TitleSize, fontWeight = FontWeight.SemiBold))
        Spacer(Modifier.height(8.dp))
        Text(
            t("Add the playlist from your TV provider to start watching. Vivate is a player only and includes no channels."),
            style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.BodySize, textAlign = TextAlign.Center),
            modifier = Modifier.widthIn(max = 560.dp),
        )
        Spacer(Modifier.height(32.dp))
        // TV and tablets: the four cards side by side. Phones: one card per row, full width.
        val narrow = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 720
        val cards: @Composable (Modifier) -> Unit = { m ->
            SourceCard(t("M3U link"), t("Paste a playlist web address"), m.focusRequester(first)) { nav.push(Screen.AddPlaylist(PlaylistType.M3U_URL)) }
            SourceCard(t("Xtream Codes"), t("Server, username and password"), m) { nav.push(Screen.AddPlaylist(PlaylistType.XTREAM)) }
            SourceCard(t("Stalker portal"), t("Portal address and MAC"), m.testTag("welcome_stalker")) { nav.push(Screen.AddPlaylist(PlaylistType.STALKER)) }
            SourceCard(t("Local file"), t("An .m3u file on this device"), m) { nav.push(Screen.AddPlaylist(PlaylistType.M3U_FILE)) }
        }
        if (narrow) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) { cards(Modifier.fillMaxWidth().heightIn(min = if (androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.25f) 124.dp else 76.dp)) }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) { cards(Modifier.width(196.dp).height(118.dp)) }
        }
        // Back from a reinstall or a new TV: a backup brings the playlists and settings back (GitHub discussion #15).
        Spacer(Modifier.height(24.dp))
        val graph = app.tiviate.ui.LocalGraph.current
        val context = androidx.compose.ui.platform.LocalContext.current
        var note by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
        var fromPhone by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
        val latest by androidx.compose.runtime.produceState<app.tiviate.data.backup.BackupFile?>(null) {
            value = runCatching { app.tiviate.data.backup.BackupFiles.list(context).firstOrNull() }.getOrNull()
        }
        val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) graph.restoreRequest.value = uri // the restore dialog asks before anything is replaced
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            latest?.let { f ->
                app.tiviate.ui.components.ActionButton(t("Restore") + ": " + f.name.removePrefix("vivate-backup-").removePrefix("tiviate-backup-").removeSuffix(".json"), { graph.restoreRequest.value = f.uri }, tag = "welcome_restore_latest")
            }
            // Vivate: no IPTV: Movies & Series from Stremio-style addons is home; Settings opens to add addons.
            app.tiviate.ui.components.ActionButton(t("Use addons only (no IPTV)"), {
                app.tiviate.data.StartMode.setAddonsOnly(context, true)
                app.tiviate.data.StartMode.setMode(context, "library")
                nav.replaceAll(app.tiviate.ui.Screen.Library)
                nav.push(app.tiviate.ui.Screen.Settings)
            }, tag = "welcome_addons_only")
            // Vivate: a backup file from the phone (exported from another box or the web panel), over the QR code.
            app.tiviate.ui.components.ActionButton(t("Restore a backup from your phone"), { fromPhone = !fromPhone; note = null }, tag = "welcome_phone_backup")
            if (fromPhone) {
                val activity = context as? android.app.Activity
                app.tiviate.ui.components.PhonePanel(app.tiviate.data.PhoneLink.Form.PLAYLIST, { f ->
                    note = null
                    // A login or link sent here instead of a backup file: say where it goes.
                    if (f["type"] != "backup") {
                        note = t("That's a playlist, not a backup. Add it with M3U link or Xtream Codes above.")
                    } else {
                        val json = f["backup"].orEmpty()
                        // Vivate: the restore screen shows at once (it used to sit hidden behind this screen, so nothing
                        // seemed to happen until Vivate restarted by itself). It runs in the app's own scope, so leaving
                        // this panel can't stop it before the restart.
                        app.tiviate.ui.RestoreProgress.state.value = t("Restoring your setup") to 0.02f
                        graph.appScope.launch {
                            val error = runCatching {
                                val app0 = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { org.json.JSONObject(json).optString("app") }
                                require(app0 in setOf("Vivate", "Tiviate")) { t("That file isn't a Vivate backup.") }
                                app.tiviate.ui.settings.restoreJson(graph, json)
                            }.exceptionOrNull()
                            if (error == null) {
                                activity?.recreate()
                            } else {
                                app.tiviate.ui.RestoreProgress.state.value = null
                                note = when (error) {
                                    is IllegalArgumentException -> error.message ?: t("That file isn't a Vivate backup.")
                                    is org.json.JSONException -> t("That file isn't a Vivate backup.")
                                    else -> error.message?.let { t("Couldn't restore the backup") + ": " + it } ?: t("Couldn't restore the backup")
                                }
                            }
                        }
                    }
                }, Modifier.width(520.dp), startType = "backup")
                note?.let { Text(it, modifier = Modifier.width(520.dp), style = TextStyle(color = Tokens.Danger, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold)) }
            }
            // Vivate: set the box up from the web panel on a phone or computer (playlists, guides, addons, VPN, settings).
            var remote by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            app.tiviate.ui.components.ActionButton(t("Set up from the web panel"), {
                val p = app.tiviate.data.RemoteSetup.prefs(context)
                if (p.code.isBlank()) p.newCode()
                p.enabled = true
                remote = true
            }, tag = "welcome_web_panel")
            if (remote) {
                val p = androidx.compose.runtime.remember { app.tiviate.data.RemoteSetup.prefs(context) }
                val status by app.tiviate.data.RemoteSetup.status.collectAsState()
                val style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize)
                Text(t("Open this on a phone or computer:") + " " + app.tiviate.data.RemoteSetup.PANEL, style = style)
                Text(t("Device") + ": " + p.deviceId + "    " + t("Code") + ": " + p.code, style = style.copy(color = Tokens.Cyan, fontSize = Tokens.HeadingSize))
                Text(t("Fill in your playlists and the rest there, then press Send to the box."), style = style.copy(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                if (status.isNotBlank()) Text(t(status), style = style.copy(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                // Check often while waiting here, not just every minute or so.
                LaunchedEffect(Unit) {
                    while (true) {
                        app.tiviate.data.RemoteSetup.checkNow(context, graph.http, { app.tiviate.ui.remoteBackup(graph) }, app.tiviate.BuildConfig.VERSION_NAME)
                        kotlinx.coroutines.delay(10_000)
                    }
                }
            }
            app.tiviate.ui.components.ActionButton(t("Import configuration"), {
                runCatching { pick.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }.onFailure { note = t("This device can't pick a file.") }
            }, tag = "welcome_restore")
        }
        if (!fromPhone) note?.let { Text(it, style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize)) }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

@Composable
private fun SourceCard(title: String, subtitle: String, modifier: Modifier, onClick: () -> Unit) {
    FocusSurface(onClick = onClick, modifier = modifier) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = TextStyle(color = Tokens.Text, fontSize = Tokens.HeadingSize, fontWeight = FontWeight.SemiBold))
            Text(subtitle, style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
        }
    }
}
