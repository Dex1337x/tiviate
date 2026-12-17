package app.tiviate.vpn

import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import com.wireguard.config.InetNetwork
import com.wireguard.config.Interface
import com.wireguard.config.Peer
import com.wireguard.crypto.KeyPair
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Tiviate Mod: a Private Internet Access (PIA) VPN for this app only.
 *
 * Follows PIA's own manual-connections method (github.com/pia-foss/manual-connections): the PIA login gets a token,
 * the server list gives the regions, a fresh WireGuard key is registered with the chosen server (its certificate
 * checked against PIA's CA), and the official WireGuard library brings the tunnel up. Only Tiviate Mod's traffic
 * goes through it (includeApplication); the rest of the device stays on its normal connection.
 */
object PiaVpn {
    enum class State { OFF, CONNECTING, ON, ERROR }

    data class Status(val state: State = State.OFF, val region: String? = null, val message: String? = null)

    /** A PIA region: [wg] are its WireGuard servers (ip to certificate name), [meta] one server for the speed test. */
    data class Region(val id: String, val name: String, val country: String, val wg: List<Pair<String, String>>, val meta: String?)

    const val AUTO = "auto"
    private const val TOKEN_URL = "https://www.privateinternetaccess.com/api/client/v2/token"
    private const val SERVERS_URL = "https://serverlist.piaservers.net/vpninfo/servers/v6"
    private const val TOKEN_LIFE_MS = 20 * 3_600_000L

    private val _status = MutableStateFlow(Status())
    @Volatile private var notificationContext: Context? = null
    val status: StateFlow<Status> = _status

    private fun publish(status: Status) {
        _status.value = status
        notificationContext?.let { VpnStatusNotification.show(it, status) }
    }
    /** Vivate: true from app start until the automatic connect has finished (on or failed); the player waits for it. */
    val startPending = MutableStateFlow(false)
    private val lock = Mutex()
    @Volatile private var backend: GoBackend? = null
    @Volatile private var cachedRegions: List<Region>? = null

    private val tunnel = object : Tunnel {
        override fun getName(): String = "pia"
        override fun onStateChange(newState: Tunnel.State) {
            if (newState == Tunnel.State.DOWN && _status.value.state == State.ON) publish(Status(State.OFF))
        }
    }

    /** The saved login and choices, in the app's private storage (like the playlist logins). */
    class Prefs(context: Context) {
        private val sp = context.applicationContext.getSharedPreferences("tiviate_mod_vpn", Context.MODE_PRIVATE)
        var user: String
            get() = sp.getString("user", "").orEmpty()
            set(v) = sp.edit().putString("user", v.trim()).apply()
        var pass: String
            get() = sp.getString("pass", "").orEmpty()
            set(v) = sp.edit().putString("pass", v).apply()
        var region: String
            get() = sp.getString("region", AUTO) ?: AUTO
            set(v) = sp.edit().putString("region", v).apply()
        /** Whole phone through the VPN (true) or only Vivate's own traffic (false, the default). */
        var systemWide: Boolean
            get() = sp.getBoolean("system_wide", false)
            set(v) = sp.edit().putBoolean("system_wide", v).apply()
        var autoConnect: Boolean
            get() = sp.getBoolean("auto", false)
            set(v) = sp.edit().putBoolean("auto", v).apply()
        var token: String
            get() = sp.getString("token", "").orEmpty()
            set(v) = sp.edit().putString("token", v).apply()
        var tokenAt: Long
            get() = sp.getLong("tokenAt", 0L)
            set(v) = sp.edit().putLong("tokenAt", v).apply()

        fun forgetToken() { token = ""; tokenAt = 0L }
    }

    fun prefs(context: Context) = Prefs(context)

    /** "IE" → "Ireland" (English names, for the server picker). */
    fun countryName(code: String): String =
        if (code.length == 2) java.util.Locale("", code).getDisplayCountry(java.util.Locale.ENGLISH).ifBlank { code } else code.ifBlank { "Other" }

    /** "IE" → 🇮🇪 (two regional-indicator letters); empty for anything that isn't a 2-letter code. */
    fun flag(code: String): String {
        if (code.length != 2 || !code.all { it.isLetter() }) return ""
        return code.uppercase().map { Character.toChars(0x1F1E6 + (it - 'A')).concatToString() }.joinToString("")
    }

    /** Android's "allow this app to set up a VPN" screen, or null when it was already allowed. */
    fun permissionIntent(context: Context): Intent? = VpnService.prepare(context)

    /** PIA's regions, sorted by name (cached for the app's lifetime). */
    suspend fun regions(http: OkHttpClient): List<Region> = withContext(Dispatchers.IO) {
        cachedRegions?.let { return@withContext it }
        val text = http.newCall(Request.Builder().url(SERVERS_URL).build()).execute().use { r ->
            check(r.isSuccessful) { "PIA server list: HTTP ${r.code}" }
            r.body.string()
        }
        val root = JSONObject(text.lineSequence().first())
        val list = root.getJSONArray("regions")
        val out = ArrayList<Region>()
        for (i in 0 until list.length()) {
            val o = list.getJSONObject(i)
            if (o.optBoolean("offline")) continue
            val servers = o.optJSONObject("servers") ?: continue
            val wgArr = servers.optJSONArray("wg") ?: continue
            val wg = (0 until wgArr.length()).map { wgArr.getJSONObject(it) }.map { it.getString("ip") to it.getString("cn") }
            if (wg.isEmpty()) continue
            val meta = servers.optJSONArray("meta")?.optJSONObject(0)?.optString("ip")
            out += Region(o.getString("id"), o.optString("name", o.getString("id")), o.optString("country"), wg, meta)
        }
        out.sortedBy { it.name.lowercase() }.also { cachedRegions = it }
    }

    suspend fun connect(context: Context, http: OkHttpClient): Boolean = try { lock.withLock {
        withContext(Dispatchers.IO) {
            val app = context.applicationContext
            notificationContext = app
            val p = Prefs(app)
            if (p.user.isBlank() || p.pass.isBlank()) return@withContext fail("Enter your PIA username and password first.")
            if (permissionIntent(app) != null) return@withContext fail("Allow the VPN on the TV first (Settings → VPN → Connect).")
            publish(Status(State.CONNECTING))
            runCatching {
                val be = backend ?: GoBackend(app).also { backend = it }
                // A new key needs the normal connection: take the tunnel down first.
                runCatching { be.setState(tunnel, Tunnel.State.DOWN, null) }
                val token = token(http, p)
                val regions = regions(http)
                val region = if (p.region == AUTO) fastest(regions) else regions.firstOrNull { it.id == p.region } ?: fastest(regions)
                val (ip, cn) = region.wg.random()
                val keys = KeyPair()
                val answer = addKey(app, http, ip, cn, token, keys.publicKey.toBase64())
                val dns = answer.optJSONArray("dns_servers")?.optString(0)?.takeIf { it.isNotBlank() } ?: "10.0.0.243"
                val iface = Interface.Builder()
                    .addAddress(InetNetwork.parse(answer.getString("peer_ip") + "/32"))
                    .setKeyPair(keys)
                    .addDnsServer(InetAddress.getByName(dns))
                    .apply { if (!prefs(app).systemWide) includeApplication(app.packageName) }
                    .build()
                val peer = Peer.Builder()
                    .parsePublicKey(answer.getString("server_key"))
                    .parseEndpoint(answer.optString("server_ip", ip) + ":" + answer.getInt("server_port"))
                    .parseAllowedIPs("0.0.0.0/0")
                    .setPersistentKeepalive(25)
                    .build()
                be.setState(tunnel, Tunnel.State.UP, Config.Builder().setInterface(iface).addPeer(peer).build())
                publish(Status(State.ON, region.name))
                true
            }.getOrElse { e ->
                fail(e.message ?: e.javaClass.simpleName)
            }
        }
    } } finally { startPending.value = false }

    /** Vivate: connects the VPN picked in Settings → VPN (PIA, or a saved WireGuard config; see [VpnProfiles]). */
    suspend fun connectActive(context: Context, http: OkHttpClient): Boolean {
        val profile = VpnProfiles.active(context)
        if (profile.provider != VpnProfiles.Provider.PIA && VpnProfiles.isOvpn(profile.config)) {
            // OpenVPN runs in the OpenVPN app (whole box); Vivate's own tunnel stays off.
            val note = withContext(Dispatchers.Main) { VpnProfiles.openInApp(context.applicationContext, profile) }
            publish(Status(State.OFF, message = note))
            startPending.value = false
            return false
        }
        return if (profile.provider == VpnProfiles.Provider.PIA) connect(context, http) else connectWireGuard(context, profile)
    }

    /** Vivate: a provider's own WireGuard config (Surfshark, Proton, Mullvad…), for this app only like PIA. */
    private suspend fun connectWireGuard(context: Context, profile: VpnProfiles.Profile): Boolean = try { lock.withLock {
        withContext(Dispatchers.IO) {
            val app = context.applicationContext
            notificationContext = app
            if (permissionIntent(app) != null) return@withContext fail("Allow the VPN on the TV first (Settings → VPN → Connect).")
            publish(Status(State.CONNECTING))
            runCatching {
                val be = backend ?: GoBackend(app).also { backend = it }
                runCatching { be.setState(tunnel, Tunnel.State.DOWN, null) }
                be.setState(tunnel, Tunnel.State.UP, VpnProfiles.forThisApp(profile.config, app.packageName, systemWide = prefs(app).systemWide))
                publish(Status(State.ON, profile.name))
                true
            }.getOrElse { e -> fail(e.message ?: e.javaClass.simpleName) }
        }
    } } finally { startPending.value = false }

    suspend fun disconnect() = lock.withLock {
        withContext(Dispatchers.IO) {
            runCatching { backend?.setState(tunnel, Tunnel.State.DOWN, null) }
            publish(Status(State.OFF)) // also takes the notification away
        }
    }

    private fun fail(message: String): Boolean {
        publish(Status(State.ERROR, message = message))
        return false
    }

    /** PIA's login → a token, reused for 20 hours. */
    private fun token(http: OkHttpClient, p: Prefs): String {
        if (p.token.isNotBlank() && System.currentTimeMillis() - p.tokenAt < TOKEN_LIFE_MS) return p.token
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("username", p.user).addFormDataPart("password", p.pass).build()
        val text = http.newCall(Request.Builder().url(TOKEN_URL).post(body).build()).execute().use { r ->
            if (r.code == 401 || r.code == 403) error("PIA didn't accept the username or password.")
            check(r.isSuccessful) { "PIA login: HTTP ${r.code}" }
            r.body.string()
        }
        val token = JSONObject(text).optString("token")
        if (token.isBlank()) error("PIA didn't accept the username or password.")
        p.token = token
        p.tokenAt = System.currentTimeMillis()
        return token
    }

    @Volatile private var cachedPings: Map<String, Long> = emptyMap()
    @Volatile private var pingedAt = 0L

    /**
     * Ping in ms for each region id (a quick connection to one of its servers, all regions at once; ~1.5 s at most).
     * Kept for 10 minutes. Regions that didn't answer are left out.
     */
    suspend fun pings(regions: List<Region>, fresh: Boolean = false): Map<String, Long> = coroutineScope {
        if (!fresh && cachedPings.isNotEmpty() && System.currentTimeMillis() - pingedAt < 10 * 60_000L) return@coroutineScope cachedPings
        val timed = regions.map { r ->
            async(Dispatchers.IO) {
                val host = r.meta ?: r.wg.first().first
                val start = System.nanoTime()
                val ok = runCatching { Socket().use { it.connect(InetSocketAddress(host, 443), 1_500) } }.isSuccess
                if (ok) r.id to (System.nanoTime() - start) / 1_000_000L else null
            }
        }.awaitAll().filterNotNull().toMap()
        if (timed.isNotEmpty()) { cachedPings = timed; pingedAt = System.currentTimeMillis() }
        timed
    }

    /** "Auto": the region with the lowest ping. */
    private suspend fun fastest(regions: List<Region>): Region {
        require(regions.isNotEmpty()) { "PIA gave no servers." }
        val p = pings(regions, fresh = true)
        return regions.filter { it.id in p }.minByOrNull { p.getValue(it.id) } ?: regions.first()
    }

    /** Registers the key with the server, trusting only PIA's CA and checking the certificate name, as PIA's scripts do. */
    private fun addKey(context: Context, http: OkHttpClient, ip: String, cn: String, token: String, pubKey: String): JSONObject {
        val ca = context.resources.openRawResource(app.tiviate.R.raw.pia_ca).use {
            CertificateFactory.getInstance("X.509").generateCertificate(it)
        }
        val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null); setCertificateEntry("pia", ca) }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(keyStore) }
        val trust = tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        val client = http.newBuilder()
            .sslSocketFactory(ssl.socketFactory, trust)
            .hostnameVerifier { host, session ->
                val cert = session.peerCertificates.firstOrNull() as? X509Certificate ?: return@hostnameVerifier false
                val cnName = cert.subjectX500Principal.name.split(',').map { it.trim() }
                    .firstOrNull { it.startsWith("CN=") }?.removePrefix("CN=")
                val alt = runCatching { cert.subjectAlternativeNames?.mapNotNull { it?.getOrNull(1)?.toString() } }.getOrNull().orEmpty()
                host.equals(cnName, ignoreCase = true) || alt.any { host.equals(it, ignoreCase = true) }
            }
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    if (hostname.equals(cn, ignoreCase = true)) listOf(InetAddress.getByName(ip)) else Dns.SYSTEM.lookup(hostname)
            })
            .connectTimeout(10, TimeUnit.SECONDS)
            .build()
        val url = okhttp3.HttpUrl.Builder().scheme("https").host(cn).port(1337).addPathSegment("addKey")
            .addQueryParameter("pt", token).addQueryParameter("pubkey", pubKey).build()
        val text = client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            check(r.isSuccessful) { "PIA server: HTTP ${r.code}" }
            r.body.string()
        }
        val o = JSONObject(text)
        if (o.optString("status") != "OK") {
            // An expired token: forget it so the next try logs in again.
            Prefs(context).forgetToken()
            error("PIA server refused the connection (${o.optString("status", "no status")}).")
        }
        return o
    }
}
