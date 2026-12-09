package app.vivate.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File

/**
 * Vivate Desktop updates: at each start it looks for a newer "desktop-v…" release on GitHub. Windows downloads the
 * new installer and runs it (Vivate closes so it can be replaced); Linux downloads the .deb or .rpm and opens it with
 * the system's installer.
 */
object Updater {
    private const val REPO = "Dex1337x/tiviate"
    /** [sha256]: GitHub's digest of the file (lower-case hex), when the release has one. */
    data class Update(val version: String, val url: String, val name: String, val sha256: String? = null)

    /** Only files from this repository's releases are downloaded. */
    private val RELEASE_PREFIX = "https://github.com/$REPO/releases/download/"

    val current: String = System.getProperty("jpackage.app-version") ?: "0"
    private val windows = System.getProperty("os.name").lowercase().contains("win")

    /** The newer release, or null when up to date (or offline). */
    suspend fun check(): Update? = withContext(Dispatchers.IO) {
        runCatching {
            Loader.http.newCall(Request.Builder().url("https://api.github.com/repos/$REPO/releases?per_page=30").header("User-Agent", Loader.UA).build()).execute().use { r ->
                if (!r.isSuccessful) return@runCatching null
                val type = com.squareup.moshi.Types.newParameterizedType(List::class.java, Map::class.java)
                val arr: List<Map<String, Any?>> = com.squareup.moshi.Moshi.Builder().build().adapter<List<Map<String, Any?>>>(type).fromJson(r.body.string()).orEmpty()
                for (rel in arr) {
                    val tag = rel["tag_name"] as? String ?: continue
                    if (!tag.startsWith("desktop-v")) continue
                    val version = tag.removePrefix("desktop-v")
                    if (!newer(version, current)) return@runCatching null
                    @Suppress("UNCHECKED_CAST") val assets = rel["assets"] as? List<Map<String, Any?>> ?: emptyList()
                    val rpm = File("/usr/bin/rpm").exists() && !File("/usr/bin/dpkg").exists()
                    for (a in assets) {
                        val name = a["name"] as? String ?: continue
                        val fits = when {
                            windows -> name.endsWith("-setup.exe")
                            rpm -> name.endsWith(".rpm")
                            else -> name.endsWith(".deb")
                        }
                        val url = a["browser_download_url"] as? String ?: continue
                        // A name with a path in it, or a link elsewhere, is never downloaded.
                        if (fits && url.startsWith(RELEASE_PREFIX) && name.matches(Regex("[A-Za-z0-9._-]+"))) {
                            val digest = (a["digest"] as? String)?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase()
                            return@runCatching Update(version, url, name, digest)
                        }
                    }
                    return@runCatching null
                }
                null
            }
        }.getOrNull()
    }

    private fun newer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    /** Downloads [u] (reporting 0..100) and starts installing it; returns an error message, or null when it started. */
    suspend fun install(u: Update, progress: (Int) -> Unit): String? = withContext(Dispatchers.IO) {
        runCatching {
            // A folder only this user can open (a fixed name in the shared temp folder could be swapped by another
            // user before the installer opens it).
            check(u.url.startsWith(RELEASE_PREFIX) && u.name.matches(Regex("[A-Za-z0-9._-]+"))) { "Not a Vivate release file" }
            val dir = java.nio.file.Files.createTempDirectory("vivate-update").toFile()
            runCatching { dir.setReadable(false, false); dir.setReadable(true, true); dir.setWritable(false, false); dir.setWritable(true, true); dir.setExecutable(false, false); dir.setExecutable(true, true) }
            val file = File(dir, u.name)
            val sha = java.security.MessageDigest.getInstance("SHA-256")
            Loader.http.newCall(Request.Builder().url(u.url).header("User-Agent", Loader.UA).build()).execute().use { r ->
                check(r.isSuccessful) { "Download failed (HTTP ${r.code})" }
                val total = r.body.contentLength().coerceAtLeast(1)
                r.body.byteStream().use { input ->
                    file.outputStream().use { out ->
                        val buf = ByteArray(256 * 1024)
                        var done = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            sha.update(buf, 0, n)
                            done += n
                            progress((done * 100 / total).toInt())
                        }
                    }
                }
            }
            u.sha256?.let { want ->
                val got = sha.digest().joinToString("") { "%02x".format(it) }
                if (got != want) { file.delete(); error("The download doesn't match the release (checksum). Try again later.") }
            }
            if (windows) {
                ProcessBuilder(file.absolutePath).start()
                Player.release()
                kotlin.system.exitProcess(0)
            } else {
                ProcessBuilder("xdg-open", file.absolutePath).start()
            }
            null
        }.getOrElse { it.message ?: "The update didn't start" }
    }
}
