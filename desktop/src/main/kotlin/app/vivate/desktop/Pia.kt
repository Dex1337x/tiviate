package app.vivate.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.MultipartBody
import okhttp3.Request
import org.json.JSONObject
import java.math.BigInteger
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.XECPrivateKey
import java.security.interfaces.XECPublicKey
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Vivate Desktop: Private Internet Access, as on Android (PIA's manual-connections method): the login gets a
 * token, a fresh WireGuard key is registered with the chosen region's server (its certificate checked against
 * PIA's CA), and the resulting WireGuard config is brought up by [Vpn] like any other provider's.
 */
object Pia {
    data class Region(val id: String, val name: String, val country: String, val wg: List<Pair<String, String>>, val meta: String?)

    const val AUTO = "auto"
    private const val TOKEN_URL = "https://www.privateinternetaccess.com/api/client/v2/token"
    private const val SERVERS_URL = "https://serverlist.piaservers.net/vpninfo/servers/v6"
    @Volatile private var cached: List<Region>? = null

    suspend fun regions(): List<Region> = withContext(Dispatchers.IO) {
        cached?.let { return@withContext it }
        val text = Loader.http.newCall(Request.Builder().url(SERVERS_URL).build()).execute().use { r -> check(r.isSuccessful) { "PIA server list: HTTP ${r.code}" }; r.body.string() }
        val list = JSONObject(text.lineSequence().first()).getJSONArray("regions")
        (0 until list.length()).mapNotNull { i ->
            val o = list.getJSONObject(i)
            if (o.optBoolean("offline")) return@mapNotNull null
            val servers = o.optJSONObject("servers") ?: return@mapNotNull null
            val wgArr = servers.optJSONArray("wg") ?: return@mapNotNull null
            val wg = (0 until wgArr.length()).map { wgArr.getJSONObject(it) }.map { it.getString("ip") to it.getString("cn") }
            if (wg.isEmpty()) null else Region(o.getString("id"), o.optString("name", o.getString("id")), o.optString("country"), wg, servers.optJSONArray("meta")?.optJSONObject(0)?.optString("ip"))
        }.sortedBy { it.name.lowercase() }.also { cached = it }
    }

    /** The region with the quickest answer (a connection to each, at most 1.5 s). */
    private fun fastest(regions: List<Region>): Region = regions.parallelStream().map { r ->
        val start = System.nanoTime()
        val ok = runCatching { Socket().use { it.connect(InetSocketAddress(r.meta ?: r.wg.first().first, 443), 1_500) } }.isSuccess
        r to if (ok) System.nanoTime() - start else Long.MAX_VALUE
    }.toList().minByOrNull { it.second }?.first ?: regions.first()

    /** A WireGuard config for [regionId] (or the fastest), ready for [Vpn.connect]. */
    suspend fun config(user: String, pass: String, regionId: String): String = withContext(Dispatchers.IO) {
        require(user.isNotBlank() && pass.isNotBlank()) { "Enter your PIA username and password first." }
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("username", user).addFormDataPart("password", pass).build()
        val token = Loader.http.newCall(Request.Builder().url(TOKEN_URL).post(body).build()).execute().use { r ->
            if (r.code == 401 || r.code == 403) error("PIA didn't accept the username or password.")
            check(r.isSuccessful) { "PIA login: HTTP ${r.code}" }
            JSONObject(r.body.string()).optString("token").ifBlank { error("PIA didn't accept the username or password.") }
        }
        val regions = regions()
        val region = if (regionId == AUTO) fastest(regions) else regions.firstOrNull { it.id == regionId } ?: fastest(regions)
        val (ip, cn) = region.wg.random()
        // A fresh X25519 key pair (WireGuard's), as raw little-endian bytes.
        val kp = KeyPairGenerator.getInstance("X25519").generateKeyPair()
        val priv = (kp.private as XECPrivateKey).scalar.orElseThrow()
        val pub = littleEndian32((kp.public as XECPublicKey).u)
        val b64 = Base64.getEncoder()
        val answer = addKey(ip, cn, token, b64.encodeToString(pub))
        val dns = answer.optJSONArray("dns_servers")?.optString(0)?.takeIf { it.isNotBlank() } ?: "10.0.0.243"
        """
        [Interface]
        PrivateKey = ${b64.encodeToString(priv)}
        Address = ${answer.getString("peer_ip")}/32
        DNS = $dns

        [Peer]
        PublicKey = ${answer.getString("server_key")}
        Endpoint = ${answer.optString("server_ip", ip)}:${answer.getInt("server_port")}
        AllowedIPs = 0.0.0.0/0
        PersistentKeepalive = 25
        """.trimIndent()
    }

    private fun littleEndian32(u: BigInteger): ByteArray {
        val be = u.toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
        return ByteArray(32).also { out -> be.reversed().forEachIndexed { i, b -> if (i < 32) out[i] = b } }
    }

    /** Registers the key, trusting only PIA's CA and checking the certificate name, as PIA's scripts do. */
    private fun addKey(ip: String, cn: String, token: String, pubKey: String): JSONObject {
        val ca = Pia::class.java.getResourceAsStream("/pia_ca.crt")!!.use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null); setCertificateEntry("pia", ca) }
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(ks) }.trustManagers.filterIsInstance<X509TrustManager>().first()
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        val client = Loader.http.newBuilder()
            .sslSocketFactory(ssl.socketFactory, trust)
            .hostnameVerifier { host, session ->
                val cert = session.peerCertificates.firstOrNull() as? X509Certificate ?: return@hostnameVerifier false
                val name = cert.subjectX500Principal.name.split(',').map { it.trim() }.firstOrNull { it.startsWith("CN=") }?.removePrefix("CN=")
                host.equals(name, ignoreCase = true)
            }
            .dns(object : Dns { override fun lookup(hostname: String) = if (hostname.equals(cn, true)) listOf(InetAddress.getByName(ip)) else Dns.SYSTEM.lookup(hostname) })
            .connectTimeout(10, TimeUnit.SECONDS).build()
        val url = okhttp3.HttpUrl.Builder().scheme("https").host(cn).port(1337).addPathSegment("addKey")
            .addQueryParameter("pt", token).addQueryParameter("pubkey", pubKey).build()
        val o = client.newCall(Request.Builder().url(url).build()).execute().use { r -> check(r.isSuccessful) { "PIA server: HTTP ${r.code}" }; JSONObject(r.body.string()) }
        if (o.optString("status") != "OK") error("PIA server refused the connection (${o.optString("status", "no status")}).")
        return o
    }
}
