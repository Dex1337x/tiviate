package app.tiviate.vpn

import android.content.Context
import android.net.Uri
import app.tiviate.data.db.PlaylistEntity
import app.tiviate.data.db.PlaylistType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/** Network checks made by Settings → VPN. Requests use the app client, so an active VPN is included. */
object ConnectionDiagnostics {
    data class PlaylistResult(val id: Long, val name: String, val ok: Boolean, val detail: String)
    data class Report(val vpnConnected: Boolean, val internetConnected: Boolean, val downloadMbps: Double?, val speedError: String?, val playlists: List<PlaylistResult>, val exitIp: String? = null)

    suspend fun run(context: Context, http: OkHttpClient, playlists: List<PlaylistEntity>, vpnConnected: Boolean): Report =
        withContext(Dispatchers.IO) {
            val client = http.newBuilder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS).build()
            val internet = internet(client)
            val checks = playlists.chunked(4).flatMap { batch ->
                coroutineScope { batch.map { playlist -> async(Dispatchers.IO) { checkPlaylist(context, client, playlist) } }.awaitAll() }
            }
            val speed = if (internet) runCatching { speedMbps(client) } else Result.failure(IllegalStateException("Internet check failed"))
            // The address Vivate's own traffic comes from: a different one than your phone's when the VPN is working.
            val ip = if (internet) runCatching { exitIp(client) }.getOrNull() else null
            Report(vpnConnected, internet, speed.getOrNull(), speed.exceptionOrNull()?.message, checks, ip)
        }

    private fun exitIp(http: OkHttpClient): String? =
        http.newCall(Request.Builder().url("https://api.ipify.org").get().build()).execute().use { r ->
            if (r.isSuccessful) r.body?.string()?.trim()?.takeIf { it.length in 7..45 && it.all { c -> c.isDigit() || c == '.' || c == ':' || c.isLetterOrDigit() } } else null
        }

    private fun internet(http: OkHttpClient): Boolean = runCatching {
        http.newCall(Request.Builder().url("https://connectivitycheck.gstatic.com/generate_204").get().build()).execute().use { it.code == 204 }
    }.getOrDefault(false)

    private fun speedMbps(http: OkHttpClient): Double {
        val request = Request.Builder().url("https://speed.cloudflare.com/__down?bytes=5000000").header("Cache-Control", "no-cache").get().build()
        val started = System.nanoTime()
        val bytes = http.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Speed test: HTTP ${response.code}" }
            val stream = response.body?.byteStream() ?: error("No speed-test response")
            stream.use { input ->
                val buffer = ByteArray(32 * 1024)
                var total = 0L
                while (total < 5_000_000L) {
                    val n = input.read(buffer, 0, minOf(buffer.size.toLong(), 5_000_000L - total).toInt())
                    if (n < 0) break
                    total += n
                }
                total
            }
        }
        check(bytes > 0) { "Speed test returned no data" }
        val seconds = ((System.nanoTime() - started).coerceAtLeast(1L)) / 1_000_000_000.0
        return bytes * 8.0 / seconds / 1_000_000.0
    }

    private fun checkPlaylist(context: Context, http: OkHttpClient, playlist: PlaylistEntity): PlaylistResult = try {
        when (playlist.type) {
            PlaylistType.M3U_FILE -> {
                val uri = Uri.parse(playlist.url ?: error("No file selected"))
                context.contentResolver.openInputStream(uri)?.use { it.read() } ?: error("File couldn't be opened")
                PlaylistResult(playlist.id, playlist.name, true, "File is accessible")
            }
            PlaylistType.XTREAM -> {
                val server = playlist.xtreamServer?.trimEnd('/') ?: error("No server address")
                val user = Uri.encode(playlist.xtreamUser.orEmpty())
                val pass = Uri.encode(playlist.xtreamPass.orEmpty())
                val request = Request.Builder().url("$server/player_api.php?username=$user&password=$pass")
                    .apply { playlist.userAgent?.let { header("User-Agent", it) } }.get().build()
                http.newCall(request).execute().use { response ->
                    check(response.isSuccessful) { "HTTP ${response.code}" }
                    val prefix = response.body?.byteStream()?.use(::readPrefix) ?: error("Empty response")
                    val account = JSONObject(prefix.toString(Charsets.UTF_8)).optJSONObject("user_info")
                    check(account?.optInt("auth", 1) != 0) { "Login rejected" }
                    val state = account?.optString("status").orEmpty()
                    check(state.isBlank() || state.equals("Active", ignoreCase = true)) { "Account $state" }
                    PlaylistResult(playlist.id, playlist.name, true, "Server and login OK")
                }
            }
            PlaylistType.M3U_URL, PlaylistType.STALKER -> {
                val url = playlist.url?.takeIf { it.isNotBlank() } ?: error("No server address")
                val request = Request.Builder().url(url).apply { playlist.userAgent?.let { header("User-Agent", it) } }
                    .header("Range", "bytes=0-1023").get().build()
                http.newCall(request).execute().use { response ->
                    check(response.isSuccessful) { "HTTP ${response.code}" }
                    response.body?.byteStream()?.use { it.read() }
                    PlaylistResult(playlist.id, playlist.name, true, if (playlist.type == PlaylistType.STALKER) "Portal responded" else "Playlist link responded")
                }
            }
        }
    } catch (e: Exception) {
        PlaylistResult(playlist.id, playlist.name, false, e.message?.take(100) ?: e.javaClass.simpleName)
    }

    private fun readPrefix(input: java.io.InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (out.size() < 32 * 1024) {
            val n = input.read(buffer, 0, minOf(buffer.size, 32 * 1024 - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }
}
