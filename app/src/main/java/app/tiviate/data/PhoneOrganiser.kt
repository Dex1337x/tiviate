package app.tiviate.data

import app.tiviate.core.xtream.XtreamUrls
import app.tiviate.data.db.EpgOrigin
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

/**
 * Organise from your phone (Settings → Playlists, 0.7.4; a Tevium idea): what the phone's page asks of the TV,
 * answered as JSON for the playlist [playlistId]. Groups: list, hide, rename, move; a group's channels: list
 * (hidden ones too), hide, rename, favourite; and a backup to the phone or back from it (TV to TV).
 * Only reached with the TV's code ([PhoneLink]).
 */
class PhoneOrganiser(
    private val channels: ChannelRepository,
    private val playlistId: Long,
    private val backup: suspend () -> String,
    private val restore: suspend (String) -> Unit,
    /** A guide (XMLTV) link typed on the phone (an imd-tv idea). */
    private val addGuide: suspend (String) -> Unit = {},
    /** Tiviate Mod: the account, the guides (on/off, order, update) and settings from the phone. */
    private val playlists: PlaylistRepository? = null,
    private val settings: SettingsStore? = null,
    private val inBackground: (suspend () -> Unit) -> Unit = {},
    private val clearPictures: () -> Unit = {},
    /** Tiviate Mod: the PIA VPN from the phone (login, server, auto-connect, connect / disconnect). */
    private val vpnContext: android.content.Context? = null,
    private val http: okhttp3.OkHttpClient? = null,
) {
    suspend fun answer(f: Map<String, String>): String = when (f["action"]) {
        "groups" -> JSONObject().put("groups", JSONArray().apply {
            channels.allGroups(playlistId).first().forEach { g ->
                put(JSONObject().put("name", g.name).put("label", g.label ?: g.name).put("hidden", g.hidden).put("count", g.count))
            }
        }).toString()
        "hideGroup" -> done { channels.setGroupHidden(playlistId, need(f, "name"), f["hidden"] == "1") }
        "renameGroup" -> done { channels.renameGroup(playlistId, need(f, "name"), f["label"]?.trim()?.takeIf { it.isNotEmpty() }) }
        "moveGroup" -> done {
            val names = channels.allGroups(playlistId).first().map { it.name }.toMutableList()
            val from = names.indexOf(need(f, "name"))
            val to = (from + (f["by"]?.toIntOrNull() ?: 0)).coerceIn(0, names.lastIndex)
            if (from >= 0 && to != from) {
                names.add(to, names.removeAt(from))
                channels.reorderGroups(playlistId, names)
            }
        }
        "channels" -> {
            val favorites = channels.favoriteKeys(playlistId).first()
            JSONObject().put("channels", JSONArray().apply {
                channels.list(playlistId, Category.Group(need(f, "group")), includeHidden = true).forEach { c ->
                    put(JSONObject().put("key", c.stableKey).put("name", c.name).put("hidden", c.hidden).put("favorite", c.stableKey in favorites))
                }
            }).toString()
        }
        "hideChannel" -> done { channels.setHidden(playlistId, listOf(need(f, "key")), f["hidden"] == "1") }
        "renameChannel" -> done {
            val c = channels.byKey(playlistId, need(f, "key")) ?: return@done
            val name = f["name"]?.trim().orEmpty()
            if (name.isEmpty()) channels.restoreChannelName(c) else channels.renameChannel(c, name)
        }
        "favorite" -> JSONObject().put("favorite", channels.toggleFavorite(playlistId, need(f, "key"))).toString()
        "backup" -> backup()
        "restore" -> done { restore(need(f, "json")) }
        "addGuide" -> need(f, "url").trim().let { url -> if (url.startsWith("http://") || url.startsWith("https://")) done { addGuide(url) } else ERROR }
        "status" -> status()
        "guideOn" -> done {
            val repo = playlists ?: return@done
            repo.setEpgSourceEnabled(need(f, "id").toLong(), f["on"] == "1")
            inBackground { repo.refreshGuide(playlistId) }
        }
        "guideMove" -> done { playlists?.moveEpgSource(need(f, "id").toLong(), up = f["by"] == "-1") }
        "guideTop" -> done { playlists?.moveEpgSourceToTop(need(f, "id").toLong()) }
        "guideRemove" -> done {
            val repo = playlists ?: return@done
            val id = need(f, "id").toLong()
            if (repo.epgSources.first().any { it.id == id && it.origin == EpgOrigin.MANUAL }) repo.deleteEpgSource(id)
        }
        "guideUpdate" -> done { playlists?.let { repo -> inBackground { repo.refreshGuide(playlistId) } } }
        "setting" -> done {
            val on = f["value"] == "1"
            settings?.update { s ->
                when (need(f, "name")) {
                    "guideLogosFirst" -> s.copy(guideLogosFirst = on)
                    "tunneling" -> s.copy(tunneling = on)
                    "matchRefreshRate" -> s.copy(matchRefreshRate = on)
                    "player" -> s.copy(player = app.tiviate.data.PlayerChoice.entries.firstOrNull { it.name == f["value"] } ?: s.player)
                    "simpleMode" -> s.copy(simpleMode = on)
                    "simpleSize" -> s.copy(simpleSize = app.tiviate.data.SimpleSize.entries.firstOrNull { it.name == f["value"] } ?: s.simpleSize)
                    "lineupsOn" -> s.copy(lineupsOn = on)
                    "lineupNumbers" -> s.copy(lineupNumbers = on)
                    "lineupRest" -> s.copy(lineupRest = on)
                    "simpleLock" -> s.copy(simpleLock = on)
                    "simpleOnStart" -> s.copy(simpleOnStart = on)
                    "simpleChannels" -> s.copy(simpleChannels = f["value"]?.takeIf { it == "FAVORITES" || it == "ALL" || it.startsWith("LINEUP:") } ?: s.simpleChannels)
                    "clockVpn" -> s.copy(clockVpn = on)
                    "clockWeather" -> s.copy(clockWeather = on)
                    "menuExpiry" -> s.copy(menuExpiry = on)
                    "weatherTown" -> s.copy(weatherTown = f["value"]?.trim()?.takeIf { it.isNotEmpty() })
                    "simpleVolume" -> s.copy(simpleVolume = app.tiviate.data.VolumeMode.entries.firstOrNull { it.name == f["value"] } ?: s.simpleVolume)
                    "simpleBannerSec" -> s.copy(simpleBannerSec = f["value"]?.toIntOrNull()?.coerceIn(1, 60) ?: s.simpleBannerSec)
                    "hideSports" -> s.copy(hideSports = on)
                    "hideLibrary" -> s.copy(hideLibrary = on)
                    "hideRecordings" -> s.copy(hideRecordings = on)
                    "buffer" -> s.copy(bufferPreset = BufferPreset.fromStored(f["value"]))
                    else -> s
                }
            }
        }
        "clearPictures" -> done { clearPictures() }
        // Tiviate Mod: channel line-ups from the phone.
        "lineupToggle" -> done {
            val id = need(f, "id")
            settings?.update { s -> s.copy(lineups = if (id in s.lineups) s.lineups - id else s.lineups + id) }
        }
        "lineupSave" -> done {
            val ctx = vpnContext ?: return@done
            val id = app.tiviate.data.Lineups.saveCustom(ctx, f["id"], f["name"].orEmpty(), f["country"].orEmpty(), f["text"].orEmpty())
            settings?.update { s -> if (id in s.lineups) s else s.copy(lineupsOn = true, lineups = s.lineups + id) }
        }
        "lineupDelete" -> done {
            val ctx = vpnContext ?: return@done
            val id = need(f, "id")
            app.tiviate.data.Lineups.deleteCustom(ctx, id)
            settings?.update { s -> s.copy(lineups = s.lineups - id, simpleChannels = if (s.simpleChannels == "LINEUP:$id") "FAVORITES" else s.simpleChannels) }
        }
        "vpnSave" -> done {
            val ctx = vpnContext ?: return@done
            val p = app.tiviate.vpn.PiaVpn.prefs(ctx)
            f["user"]?.let { p.user = it }
            f["pass"]?.takeIf { it.isNotEmpty() }?.let { p.pass = it; p.forgetToken() }
            f["region"]?.takeIf { it.isNotBlank() }?.let { p.region = it }
            f["auto"]?.let { p.autoConnect = it == "1" }
        }
        "vpnConnect" -> {
            val ctx = vpnContext
            val client = http
            if (ctx == null || client == null) ERROR
            else if (app.tiviate.vpn.PiaVpn.permissionIntent(ctx) != null) """{"ok":false,"message":"Allow the VPN once on the TV: Settings, VPN, Connect."}"""
            else { inBackground { app.tiviate.vpn.PiaVpn.connectActive(ctx, client) }; """{"ok":true}""" }
        }
        "vpnDisconnect" -> done { inBackground { app.tiviate.vpn.PiaVpn.disconnect() } }
        // Vivate: the VPN in use, and WireGuard configs (Surfshark, Proton, Mullvad…) sent from the phone.
        "vpnUse" -> {
            val ctx = vpnContext
            val client = http
            if (ctx == null) ERROR
            else {
                val id = need(f, "id")
                if (app.tiviate.vpn.VpnProfiles.all(ctx).none { it.id == id }) ERROR
                else {
                    app.tiviate.vpn.VpnProfiles.setActive(ctx, id)
                    val st = app.tiviate.vpn.PiaVpn.status.value.state
                    if (client != null && (st == app.tiviate.vpn.PiaVpn.State.ON || st == app.tiviate.vpn.PiaVpn.State.CONNECTING)) {
                        inBackground { app.tiviate.vpn.PiaVpn.connectActive(ctx, client) }
                    }
                    """{"ok":true}"""
                }
            }
        }
        "vpnAddWg" -> {
            val ctx = vpnContext
            if (ctx == null) ERROR
            else {
                val provider = runCatching { app.tiviate.vpn.VpnProfiles.Provider.valueOf(f["provider"].orEmpty()) }.getOrDefault(app.tiviate.vpn.VpnProfiles.Provider.OTHER)
                app.tiviate.vpn.VpnProfiles.add(ctx, provider, f["name"].orEmpty(), f["config"].orEmpty()).fold(
                    onSuccess = { id -> app.tiviate.vpn.VpnProfiles.setActive(ctx, id); """{"ok":true}""" },
                    onFailure = { e -> JSONObject().put("ok", false).put("message", e.message).toString() },
                )
            }
        }
        "vpnRemove" -> done { vpnContext?.let { app.tiviate.vpn.VpnProfiles.delete(it, need(f, "id")) } }
        // Vivate: addons from the phone (Settings → Addons on the TV).
        "addonAdd" -> {
            val ctx = vpnContext
            val client = http
            if (ctx == null || client == null) ERROR
            else app.tiviate.data.addons.Addons.install(ctx, client, f["link"].orEmpty()).let { err ->
                if (err == null) """{"ok":true}""" else JSONObject().put("ok", false).put("message", err).toString()
            }
        }
        "addonRemove" -> done { vpnContext?.let { app.tiviate.data.addons.Addons.remove(it, need(f, "url")) } }
        "addonP2p" -> done { vpnContext?.let { app.tiviate.data.addons.Addons.setP2p(it, f["on"] == "1") } }
        else -> ERROR
    }

    /** Tiviate Mod: what the phone's control panel shows. */
    private suspend fun status(): String {
        val out = JSONObject()
        playlists?.let { repo ->
            repo.xtreamAccount(playlistId)?.let { a ->
                out.put("account", JSONObject().put("status", a.status ?: "").put("expires", a.expiresAtMs ?: 0L)
                    .put("max", a.maxConnections ?: 0).put("active", a.activeConnections ?: 0))
            }
            val hide = vpnContext?.let { app.tiviate.data.RemoteSetup.prefs(it).hideSources } ?: false
            out.put("guides", JSONArray().apply {
                repo.epgSources.first().filter { it.origin == EpgOrigin.MANUAL || it.playlistId == playlistId }.forEach { s ->
                    put(JSONObject().put("id", s.id).put("name", s.name).put("url", if (hide) "" else XtreamUrls.redact(s.url)).put("on", s.enabled)
                        .put("own", s.origin == EpgOrigin.AUTO).put("updated", s.lastSyncAt ?: 0L).put("error", s.lastError ?: ""))
                }
            })
        }
        out.put("addons", JSONArray().apply {
            app.tiviate.data.addons.Addons.installed.forEach { a -> put(JSONObject().put("url", a.manifestUrl).put("name", a.name).put("catalogs", a.catalogs.size)) }
        })
        out.put("p2p", app.tiviate.data.addons.Addons.p2p)
        vpnContext?.let { ctx ->
            val p = app.tiviate.vpn.PiaVpn.prefs(ctx)
            val st = app.tiviate.vpn.PiaVpn.status.value
            val profiles = app.tiviate.vpn.VpnProfiles
            out.put("vpn", JSONObject().put("user", p.user).put("hasPass", p.pass.isNotEmpty()).put("region", p.region)
                .put("auto", p.autoConnect).put("state", st.state.name).put("where", st.region ?: "").put("message", st.message ?: "")
                // Vivate: the saved VPNs (names only: a config's keys never go back to the phone).
                .put("active", profiles.active(ctx).id)
                .put("profiles", JSONArray().apply { profiles.all(ctx).forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("provider", it.provider.name)) } })
                .put("providers", JSONArray().apply {
                    app.tiviate.vpn.VpnProfiles.Provider.entries.filter { it != app.tiviate.vpn.VpnProfiles.Provider.PIA }.forEach { put(JSONObject().put("name", it.name).put("label", it.label).put("help", it.help)) }
                }))
            http?.let { client ->
                val regions = runCatching { app.tiviate.vpn.PiaVpn.regions(client) }.getOrDefault(emptyList())
                val pings = runCatching { app.tiviate.vpn.PiaVpn.pings(regions) }.getOrDefault(emptyMap())
                out.put("regions", JSONArray().apply {
                    regions.forEach { r -> put(JSONObject().put("id", r.id).put("name", r.name).put("country", r.country).put("ping", pings[r.id] ?: -1L)) }
                })
            }
        }
        settings?.settings?.first()?.let { s ->
            vpnContext?.let { ctx ->
                val all = app.tiviate.data.Lineups.all(ctx)
                out.put("lineups", org.json.JSONArray().apply {
                    all.forEach { l -> put(JSONObject().put("id", l.id).put("name", "${l.flag} ${l.name}").put("on", l.id in s.lineups).put("custom", l.custom)) }
                })
                out.put("simpleChannelChoices", org.json.JSONArray().apply {
                    put(JSONObject().put("name", "FAVORITES").put("label", "Favourites"))
                    put(JSONObject().put("name", "ALL").put("label", "All channels"))
                    s.lineups.forEach { id -> all.firstOrNull { it.id == id }?.let { l -> put(JSONObject().put("name", "LINEUP:${l.id}").put("label", "${l.flag} ${l.name}")) } }
                })
            }
            out.put("simpleSizes", org.json.JSONArray().apply { app.tiviate.data.SimpleSize.entries.forEach { put(JSONObject().put("name", it.name).put("label", it.label)) } })
            out.put("volumeModes", org.json.JSONArray().apply { app.tiviate.data.VolumeMode.entries.forEach { put(JSONObject().put("name", it.name).put("label", it.label)) } })
            out.put("bannerSeconds", org.json.JSONArray().apply { app.tiviate.data.SIMPLE_BANNER_SECONDS.forEach { put(JSONObject().put("name", it.toString()).put("label", "$it s")) } })
            out.put("players", org.json.JSONArray().apply { app.tiviate.data.PlayerChoice.entries.forEach { put(JSONObject().put("name", it.name).put("label", it.label)) } })
            out.put("settings", JSONObject().put("guideLogosFirst", s.guideLogosFirst).put("tunneling", s.tunneling)
                .put("matchRefreshRate", s.matchRefreshRate).put("buffer", s.bufferPreset.name)
                .put("player", s.player.name).put("simpleMode", s.simpleMode)
                .put("simpleSize", s.simpleSize.name).put("simpleBannerSec", s.simpleBannerSec).put("simpleVolume", s.simpleVolume.name)
                .put("lineupsOn", s.lineupsOn).put("lineupNumbers", s.lineupNumbers).put("lineupRest", s.lineupRest)
                .put("simpleLock", s.simpleLock).put("simpleOnStart", s.simpleOnStart).put("simpleChannels", s.simpleChannels)
                .put("clockVpn", s.clockVpn).put("clockWeather", s.clockWeather).put("weatherTown", s.weatherTown ?: "").put("menuExpiry", s.menuExpiry)
                .put("hideSports", s.hideSports).put("hideLibrary", s.hideLibrary).put("hideRecordings", s.hideRecordings))
            out.put("buffers", JSONArray().apply { BufferPreset.entries.forEach { b -> put(JSONObject().put("name", b.name).put("label", b.label)) } })
        }
        return out.toString()
    }

    private inline fun done(block: () -> Unit): String {
        block()
        return """{"ok":true}"""
    }

    private fun need(f: Map<String, String>, key: String): String = f[key] ?: throw IllegalArgumentException(key)

    private companion object {
        const val ERROR = """{"error":"unknown"}"""
    }
}
