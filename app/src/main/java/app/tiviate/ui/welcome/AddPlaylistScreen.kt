package app.tiviate.ui.welcome

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import app.tiviate.core.stalker.StalkerUrls
import app.tiviate.core.xtream.XtreamCredentials
import app.tiviate.data.db.PlaylistType
import app.tiviate.ui.LocalGraph
import app.tiviate.ui.LocalNavigator
import app.tiviate.ui.Screen
import app.tiviate.ui.components.ActionButton
import app.tiviate.ui.components.ToggleRow
import app.tiviate.ui.components.TvTextField
import app.tiviate.ui.theme.Tokens
import app.tiviate.data.PhoneLink
import app.tiviate.ui.FormFactor
import app.tiviate.ui.LocalFormFactor
import app.tiviate.ui.components.PhonePanel
import java.io.File
import kotlinx.coroutines.launch
import app.tiviate.ui.t
import app.tiviate.ui.tf

@Composable
fun AddPlaylistScreen(type: PlaylistType, editId: Long? = null) {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var epgUrl by remember { mutableStateOf("") }
    var userAgent by remember { mutableStateOf("") }
    var server by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var fileUri by remember { mutableStateOf<String?>(null) }
    var preferHls by remember { mutableStateOf(false) }
    var showBrowser by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // Vivate: Save shows that it is working, and never fails without saying why (a viewer's "Save does nothing").
    var saving by remember { mutableStateOf(false) }
    val firstField = remember { FocusRequester() }
    val saveButton = remember { FocusRequester() }
    // Down from the last field always lands on "Add playlist" (never on Cancel).
    val toSave = Modifier.focusProperties { down = saveButton }

    // Editing: start from the saved details (the password field stays masked).
    LaunchedEffect(editId) {
        val p = editId?.let { graph.playlists.get(it) } ?: return@LaunchedEffect
        name = p.name
        epgUrl = p.epgUrl.orEmpty()
        userAgent = p.userAgent.orEmpty()
        server = p.xtreamServer.orEmpty()
        username = p.xtreamUser.orEmpty()
        password = p.xtreamPass.orEmpty()
        preferHls = p.preferHls
        if (type == PlaylistType.M3U_FILE) fileUri = p.url else url = p.url.orEmpty()
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            fileUri = uri.toString()
        }
    }

    if (showBrowser) {
        FileBrowser(onPicked = { fileUri = it; showBrowser = false }, onCancel = { showBrowser = false })
        return
    }

    fun save() {
        if (saving) return
        error = validate(type, url, server, username, password, fileUri)
        app.tiviate.data.EventLog.note("Playlist", "save pressed (${if (editId != null) "edit $editId" else "new"}, $type): ${error ?: "details ok"}")
        if (error != null) return
        saving = true
        scope.launch {
            val repo = graph.playlists
            if (editId != null) {
                try {
                    when (type) {
                        PlaylistType.M3U_URL -> repo.updateM3uUrl(editId, name, url, epgUrl, userAgent)
                        PlaylistType.M3U_FILE -> repo.updateM3uFile(editId, name, fileUri!!, epgUrl)
                        PlaylistType.XTREAM -> repo.updateXtream(editId, name, XtreamCredentials(server, username, password), preferHls, userAgent)
                        PlaylistType.STALKER -> repo.updateStalker(editId, name, url, StalkerUrls.mac(username)!!, userAgent)
                    }
                } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    app.tiviate.data.EventLog.note("Playlist", "edit $editId not saved: ${e.message ?: e.javaClass.simpleName}")
                    error = t("Couldn't save the changes: ") + (e.message ?: e.javaClass.simpleName)
                    saving = false
                    return@launch
                }
                app.tiviate.data.EventLog.note("Playlist", "edit $editId saved, reloading")
                saving = false
                nav.push(Screen.Syncing(editId, isEdit = true)) // reload with the new details
                return@launch
            }
            val id = when (type) {
                PlaylistType.M3U_URL -> repo.addM3uUrl(name.ifBlank { defaultName(url) }, url, epgUrl, userAgent)
                PlaylistType.M3U_FILE -> repo.addM3uFile(name.ifBlank { t("Local playlist") }, fileUri!!, epgUrl)
                PlaylistType.XTREAM -> repo.addXtream(name.ifBlank { defaultName(server) }, XtreamCredentials(server, username, password), preferHls, userAgent)
                PlaylistType.STALKER -> repo.addStalker(name.ifBlank { defaultName(url) }, url, StalkerUrls.mac(username)!!, userAgent)
            }
            nav.push(Screen.Syncing(id))
        }
    }

    // Sent from the phone ("Easier with your phone"): added at once and loaded, like Add playlist here.
    suspend fun fromPhone(f: Map<String, String>) {
        val repo = graph.playlists
        // Tiviate Mod: a whole backup from the phone sets this box up like the other one (then the app restarts).
        if (f["type"] == "backup") {
            val json = f["backup"].orEmpty()
            val ok = runCatching {
                require(org.json.JSONObject(json).optString("app") in setOf("Vivate", "Tiviate")) { "Not a Vivate backup" }
                app.tiviate.ui.settings.restoreJson(graph, json)
            }.isSuccess
            if (!ok) { error = t("That file isn't a Vivate backup."); return }
            (context as? android.app.Activity)?.recreate()
            return
        }
        // Tiviate Mod: PIA login sent with the playlist (it connects once the VPN is allowed on the TV).
        f["piaUser"]?.trim()?.takeIf { it.isNotEmpty() }?.let { u ->
            val p = app.tiviate.vpn.PiaVpn.prefs(context)
            p.user = u
            f["piaPass"]?.takeIf { it.isNotEmpty() }?.let { p.pass = it; p.forgetToken() }
            p.autoConnect = f["piaAuto"] == "1"
        }
        // Vivate: addon links sent with the playlist, added in the background.
        f["addons"]?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }?.takeIf { it.isNotEmpty() }?.let { links ->
            val appCtx = context.applicationContext
            app.tiviate.data.addons.Addons.setP2p(appCtx, f["p2p"] == "1")
            graph.appScope.launch { links.forEach { runCatching { app.tiviate.data.addons.Addons.install(appCtx, graph.http, it) } } }
        }
        val given = f["name"].orEmpty().trim()
        val id = when (f["type"]) {
            "xtream" -> {
                val s = f["server"].orEmpty().trim()
                val u = f["username"].orEmpty().trim()
                val p = f["password"].orEmpty()
                if (s.isBlank() || u.isBlank() || p.isBlank()) { error = t("Server, username and password are all required"); return }
                repo.addXtream(given.ifBlank { defaultName(s) }, XtreamCredentials(s, u, p), preferHls = false)
            }
            "m3u" -> {
                val link = f["url"].orEmpty().trim()
                if (!link.startsWith("http://") && !link.startsWith("https://")) { error = t("Enter an address starting with http:// or https://"); return }
                repo.addM3uUrl(given.ifBlank { defaultName(link) }, link, null, null)
            }
            "file" -> {
                val text = f["m3u"].orEmpty()
                if (!text.contains("#EXTINF")) { error = t("That file isn't an M3U playlist."); return }
                val file = File(context.filesDir, "playlists/phone-${System.currentTimeMillis()}.m3u").apply { parentFile?.mkdirs(); writeText(text) }
                repo.addM3uFile(given.ifBlank { f["filename"]?.substringBeforeLast('.')?.ifBlank { null } ?: t("Local playlist") }, file.absolutePath, null)
            }
            // Reddit (ImmediateArm7686): a Stalker portal from the phone, as Add playlist takes it here.
            "stalker" -> {
                val portal = f["portal"].orEmpty().trim()
                if (portal.isBlank()) { error = t("Enter the portal address your provider gave you"); return }
                val mac = StalkerUrls.mac(f["mac"].orEmpty()) ?: run { error = t("Enter the MAC address, for example 00:1A:79:12:34:56"); return }
                repo.addStalker(given.ifBlank { defaultName(portal) }, portal, mac)
            }
            else -> return
        }
        // Tiviate Mod: the guide link and options sent with the playlist.
        val guide = f["epg"].orEmpty().trim()
        if (guide.startsWith("http://") || guide.startsWith("https://")) {
            val guideId = repo.addEpgSource(guide)
            if (f["guideFirst"] == "1") repo.moveEpgSourceToTop(guideId)
        }
        if (f["guideLogos"] == "1") graph.settings.update { it.copy(guideLogosFirst = true) }
        // Tiviate Mod: backup accounts sent with it, in their order (after this one); they load in the background.
        val backups = ArrayList<Long>()
        f["extra"]?.let { runCatching { org.json.JSONArray(it) }.getOrNull() }?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("name").trim()
                val added = when (o.optString("type")) {
                    "xtream" -> {
                        val s = o.optString("server").trim()
                        val u = o.optString("username").trim()
                        val pw = o.optString("password")
                        if (s.isBlank() || u.isBlank() || pw.isBlank()) null
                        else repo.addXtream(name.ifBlank { tf("Backup %d", i + 1) }, XtreamCredentials(s, u, pw), preferHls = false)
                    }
                    "m3u" -> {
                        val link = o.optString("url").trim()
                        if (!link.startsWith("http://") && !link.startsWith("https://")) null
                        else repo.addM3uUrl(name.ifBlank { tf("Backup %d", i + 1) }, link, null, null)
                    }
                    else -> null
                }
                added?.let { backups += it }
            }
        }
        if (backups.isNotEmpty()) {
            graph.settings.update { it.copy(failoverToOtherPlaylists = true) }
            graph.appScope.launch { for (b in backups) runCatching { repo.syncChannels(b); repo.refreshGuide(b) } }
        }
        nav.push(Screen.Syncing(id))
    }
    val phoneHelp = editId == null && LocalFormFactor.current == FormFactor.TV

    val header = @Composable {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (editId != null) t("Edit playlist") else title(type), style = TextStyle(color = Tokens.Text, fontSize = Tokens.TitleSize, fontWeight = FontWeight.SemiBold))
            Text(help(type), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.BodySize))
        }
    }
    val form = @Composable {
            when (type) {
                PlaylistType.M3U_URL -> {
                    TvTextField(t("Playlist address"), url, { url = it }, Modifier.focusRequester(firstField), tag = "field_url", hint = "http://…/playlist.m3u")
                    TvTextField(t("Name (optional)"), name, { name = it }, tag = "field_name", keyboardType = KeyboardType.Text)
                    TvTextField(t("TV guide address (optional)"), epgUrl, { epgUrl = it }, tag = "field_epg", hint = t("Detected from the playlist when empty"))
                    TvTextField(t("User-Agent (optional)"), userAgent, { userAgent = it }, toSave, tag = "field_ua", keyboardType = KeyboardType.Text)
                }
                PlaylistType.XTREAM -> {
                    TvTextField(t("Server"), server, { server = it }, Modifier.focusRequester(firstField), tag = "field_server", hint = "http://provider.example:8080")
                    TvTextField(t("Username"), username, { username = it }, tag = "field_username", keyboardType = KeyboardType.Text)
                    TvTextField(t("Password"), password, { password = it }, tag = "field_password", password = true)
                    TvTextField(t("Name (optional)"), name, { name = it }, tag = "field_name", keyboardType = KeyboardType.Text)
                    TvTextField(t("User-Agent (optional)"), userAgent, { userAgent = it }, tag = "field_ua", keyboardType = KeyboardType.Text)
                    ToggleRow(t("Prefer HLS (.m3u8) streams"), preferHls, { preferHls = !preferHls }, toSave, tag = "field_hls")
                }
                PlaylistType.STALKER -> {
                    TvTextField(t("Portal address"), url, { url = it }, Modifier.focusRequester(firstField), tag = "field_portal", hint = "http://provider.example:8080/c/")
                    TvTextField(t("MAC address"), username, { username = it }, tag = "field_mac", hint = "00:1A:79:12:34:56", keyboardType = KeyboardType.Text)
                    TvTextField(t("Name (optional)"), name, { name = it }, tag = "field_name", keyboardType = KeyboardType.Text)
                    TvTextField(t("User-Agent (optional)"), userAgent, { userAgent = it }, toSave, tag = "field_ua", keyboardType = KeyboardType.Text)
                }
                PlaylistType.M3U_FILE -> {
                    ActionButton(
                        text = fileUri?.let { t("File: ") + Uri.decode(it).substringAfterLast('/') } ?: t("Choose a playlist file"),
                        onClick = {
                            try {
                                picker.launch(arrayOf("*/*"))
                            } catch (e: ActivityNotFoundException) {
                                showBrowser = true // Fire TV usually has no system file picker
                            }
                        },
                        modifier = Modifier.focusRequester(firstField),
                        tag = "choose_file",
                    )
                    TvTextField(t("Name (optional)"), name, { name = it }, tag = "field_name", keyboardType = KeyboardType.Text)
                    TvTextField(t("TV guide address (optional)"), epgUrl, { epgUrl = it }, toSave, tag = "field_epg")
                }
            }
            error?.let { Text(it, style = TextStyle(color = Tokens.Danger, fontSize = Tokens.BodySize)) }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ActionButton(if (saving) t("Saving…") else if (editId != null) t("Save changes") else t("Add playlist"), onClick = ::save, modifier = Modifier.focusRequester(saveButton), primary = true, tag = "save_playlist")
                ActionButton(t("Cancel"), onClick = { nav.back() })
            }
    }

    BoxWithConstraints(Modifier.fillMaxSize().padding(Tokens.SafeMargin).testTag("add_playlist_screen")) {
        if (maxWidth < 600.dp) {
            // Phones: the explanation on top, full-width fields below.
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) { header(); form() }
        } else {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
                Column(Modifier.width(300.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    header()
                    if (phoneHelp) PhonePanel(PhoneLink.Form.PLAYLIST, ::fromPhone, Modifier.fillMaxWidth())
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) { form() }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { firstField.requestFocus() } }
}

private fun title(type: PlaylistType) = when (type) {
    PlaylistType.M3U_URL -> t("M3U link")
    PlaylistType.XTREAM -> t("Xtream Codes")
    PlaylistType.M3U_FILE -> t("Local file")
    PlaylistType.STALKER -> t("Stalker portal")
}

private fun help(type: PlaylistType) = when (type) {
    PlaylistType.M3U_URL -> t("Enter the playlist address your provider gave you. The TV guide is picked up automatically when the playlist includes one.")
    PlaylistType.XTREAM -> t("Enter the login details from your provider. Channels, groups and the TV guide are loaded automatically.")
    PlaylistType.M3U_FILE -> t("Pick an .m3u or .m3u8 file stored on this device or on a USB drive.")
    PlaylistType.STALKER -> t("Enter the portal address and the MAC address your provider registered for you. Channels and groups load automatically; for the TV guide, add your provider's XMLTV link in Settings → TV guide.")
}

private fun validate(type: PlaylistType, url: String, server: String, user: String, pass: String, file: String?): String? = when (type) {
    PlaylistType.M3U_URL -> if (!url.trim().startsWith("http://") && !url.trim().startsWith("https://")) "Enter an address starting with http:// or https://" else null
    PlaylistType.XTREAM -> if (server.isBlank() || user.isBlank() || pass.isBlank()) t("Server, username and password are all required") else null
    PlaylistType.M3U_FILE -> if (file == null) t("Choose a playlist file first") else null
    PlaylistType.STALKER -> when {
        url.isBlank() -> t("Enter the portal address your provider gave you")
        StalkerUrls.mac(user) == null -> t("Enter the MAC address, for example 00:1A:79:12:34:56")
        else -> null
    }
}

private fun defaultName(address: String): String =
    address.substringAfter("://").substringBefore('/').substringBefore(':').ifBlank { t("My playlist") }
