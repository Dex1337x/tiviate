package app.tiviate.vpn

import android.content.Context
import com.wireguard.config.Config
import com.wireguard.config.Interface
import org.json.JSONArray
import org.json.JSONObject

/**
 * Vivate: the VPNs this box knows, and which one is in use. PIA logs in with its username and password (see
 * [PiaVpn]); every other provider works from a WireGuard config file (.conf) downloaded from its web site. Several
 * can be saved and switched between; like PIA, only Vivate's own traffic goes through them.
 */
object VpnProfiles {
    /** Where a config comes from, with where to get it (shown when adding one). */
    enum class Provider(val label: String, val help: String) {
        PIA("Private Internet Access", "Your PIA username and password."),
        SURFSHARK(
            "Surfshark",
            "On surfshark.com (signed in): VPN → Manual setup → Desktop or mobile → WireGuard. Make a key pair, pick a location and download the .conf file.",
        ),
        PROTON("Proton VPN", "On account.protonvpn.com: Downloads → WireGuard configuration. Pick Android, a server, then Create and download the .conf file."),
        MULLVAD("Mullvad", "On mullvad.net (signed in): WireGuard configuration. Generate a key, pick a location and download the .conf file."),
        WINDSCRIBE("Windscribe", "On windscribe.com (Pro): Config generators → WireGuard. Pick a location and download the .conf file."),
        IVPN("IVPN", "On ivpn.net (signed in): WireGuard configuration generator. Download the .conf file."),
        AIRVPN("AirVPN", "On airvpn.org (signed in): Client Area → Config Generator → WireGuard. Download the .conf file."),
        OTHER("Other WireGuard", "Any WireGuard server: the .conf file from your provider or your own server."),
        OPENVPN(
            "OpenVPN (.ovpn)",
            "Any provider's OpenVPN file (.ovpn). Connect opens it in the free \"OpenVPN for Android\" or \"OpenVPN Connect\" app, which then runs the VPN for the whole box (not only Vivate).",
        ),
    }

    /** A saved VPN. [config] is the WireGuard .conf text (empty for PIA, whose login is in [PiaVpn.Prefs]). */
    data class Profile(val id: String, val provider: Provider, val name: String, val config: String = "")

    const val PIA_ID = "pia"
    private val pia = Profile(PIA_ID, Provider.PIA, Provider.PIA.label)

    private fun sp(context: Context) = context.applicationContext.getSharedPreferences("vivate_vpn_profiles", Context.MODE_PRIVATE)

    /** PIA first, then the saved WireGuard ones in the order they were added. */
    fun all(context: Context): List<Profile> = listOf(pia) + saved(context)

    private fun saved(context: Context): List<Profile> = runCatching {
        val arr = JSONArray(sp(context).getString("list", "[]"))
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            val provider = runCatching { Provider.valueOf(o.optString("provider")) }.getOrDefault(Provider.OTHER)
            Profile(o.getString("id"), provider, o.optString("name", provider.label), o.optString("config"))
                .takeIf { it.config.isNotBlank() && provider != Provider.PIA }
        }
    }.getOrDefault(emptyList())

    private fun write(context: Context, list: List<Profile>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("provider", it.provider.name).put("name", it.name).put("config", it.config)) }
        sp(context).edit().putString("list", arr.toString()).apply()
    }

    fun active(context: Context): Profile {
        val id = sp(context).getString("active", PIA_ID)
        return all(context).firstOrNull { it.id == id } ?: pia
    }

    fun setActive(context: Context, id: String) { sp(context).edit().putString("active", id).apply() }

    /** Adds (or, with the same id, replaces) a WireGuard profile; returns an error message or null. */
    fun save(context: Context, profile: Profile): String? {
        check(profile, context.packageName)?.let { return it }
        val list = saved(context)
        write(context, if (list.any { it.id == profile.id }) list.map { if (it.id == profile.id) profile else it } else list + profile)
        return null
    }

    /** Adds a new profile from a config's text; returns its id, or an error message as the failure. */
    fun add(context: Context, provider: Provider, name: String, config: String): Result<String> {
        val id = "wg" + java.lang.Long.toString(System.currentTimeMillis(), 36)
        val label = name.trim().ifBlank { guessName(provider, config) }
        return save(context, Profile(id, provider, label, config.trim()))?.let { Result.failure(IllegalArgumentException(it)) } ?: Result.success(id)
    }

    fun delete(context: Context, id: String) {
        if (id == PIA_ID) return
        write(context, saved(context).filterNot { it.id == id })
        if (sp(context).getString("active", PIA_ID) == id) setActive(context, PIA_ID)
    }

    /** Whether the VPN in use has what it needs to connect (a PIA login, or a config). */
    fun ready(context: Context): Boolean {
        val p = active(context)
        // OpenVPN isn't started by Vivate at start (it runs in the OpenVPN app, which has its own "connect on boot").
        return if (p.provider == Provider.PIA) PiaVpn.prefs(context).let { it.user.isNotBlank() && it.pass.isNotBlank() } else p.config.isNotBlank() && !isOvpn(p.config)
    }

    /** Why [text] can't be used, or null when it is a usable WireGuard config. */
    fun check(profile: Profile, packageName: String): String? {
        if (profile.provider == Provider.PIA) return null
        val text = profile.config
        if (text.isBlank()) return "The config is empty."
        // OpenVPN: kept as it is and handed to an OpenVPN app on Connect (see [openInApp]).
        if (isOvpn(text)) return if (text.lineSequence().any { it.trim().startsWith("remote ") }) null else "That OpenVPN file has no server (remote) in it."
        if (!text.contains("[Interface]") || !text.contains("[Peer]")) return "That isn't a WireGuard config (.conf): it needs an [Interface] and a [Peer] part."
        return runCatching { forThisApp(text, packageName); null }.getOrElse { "That config can't be used: ${it.message ?: it.javaClass.simpleName}" }
    }

    fun isOvpn(text: String) = text.contains("<ca>") || text.lineSequence().any { it.trim().startsWith("remote ") }

    /**
     * Vivate: an OpenVPN profile goes to the OpenVPN app (OpenVPN for Android or OpenVPN Connect), which imports
     * it and connects the whole box; without one, its Play Store page opens. Returns what to tell the viewer.
     */
    fun openInApp(context: android.content.Context, profile: Profile): String {
        val dir = java.io.File(context.cacheDir, "vpn").apply { mkdirs() }
        val safe = profile.name.replace(Regex("[^A-Za-z0-9 ._-]"), "").trim().ifBlank { "vivate" }
        val file = java.io.File(dir, "$safe.ovpn").apply { writeText(profile.config) }
        val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val view = android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, "application/x-openvpn-profile")
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        for (pkg in listOf("de.blinkt.openvpn", "net.openvpn.openvpn")) {
            val i = android.content.Intent(view).setPackage(pkg)
            if (runCatching { context.startActivity(i) }.isSuccess) return "Opened in the OpenVPN app: import it there and connect."
        }
        if (runCatching { context.startActivity(view) }.isSuccess) return "Opened in your VPN app: import it there and connect."
        runCatching {
            context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=de.blinkt.openvpn")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        return "Install \"OpenVPN for Android\" (free), then press Connect again."
    }

    /**
     * The config with its tunnel limited to this app (as PIA's is), so the rest of the box keeps its own
     * connection. Any app lists in the file are dropped.
     */
    fun forThisApp(text: String, packageName: String, systemWide: Boolean = false): Config {
        val cfg = Config.parse(java.io.BufferedReader(java.io.StringReader(text)))
        val i = cfg.`interface`
        val b = Interface.Builder()
            .addAddresses(i.addresses)
            .addDnsServers(i.dnsServers)
            .setKeyPair(i.keyPair)
            .apply { if (!systemWide) includeApplication(packageName) }
        i.listenPort.ifPresent { b.setListenPort(it) }
        i.mtu.ifPresent { b.setMtu(it) }
        return Config.Builder().setInterface(b.build()).addPeers(cfg.peers).build()
    }

    /** "Surfshark · uk-lon" from the endpoint's host name, when there is one. */
    private fun guessName(provider: Provider, config: String): String {
        val endpoint = config.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("Endpoint", ignoreCase = true) }
            ?.substringAfter('=')?.trim()?.substringBeforeLast(':')?.substringBefore('.')
            ?.takeIf { it.isNotBlank() && !it.first().isDigit() }
        val base = if (provider == Provider.OTHER) "WireGuard" else provider.label
        return if (endpoint != null) "$base · $endpoint" else base
    }

    /** For backups: the saved configs and which one is in use. */
    fun export(context: Context): JSONObject = JSONObject()
        .put("active", sp(context).getString("active", PIA_ID))
        .put("list", JSONArray(sp(context).getString("list", "[]")))

    fun import(context: Context, o: JSONObject?) {
        o ?: return
        sp(context).edit().putString("list", (o.optJSONArray("list") ?: JSONArray()).toString()).putString("active", o.optString("active", PIA_ID)).apply()
    }
}
