package app.tiviate.data

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Vivate: set up this box from the web panel (docs/panel on GitHub Pages), from anywhere.
 *
 * Off until the viewer turns it on. Then the box shows a device id and a secret code. The panel encrypts what it
 * sends with a key made from that code (AES-GCM, PBKDF2-SHA256) and puts it in a file of a GitHub repo
 * (`remote/<id>/to-tv.json` on the [BRANCH] branch). The box checks that file, decrypts it, and either sends its
 * own setup back (`from-tv.json`, same encryption) or, after the viewer says yes, applies the setup as a restore.
 * Without the code the files can't be read, and a new code locks every panel out.
 */
object RemoteSetup {
    const val REPO = "Dex1337x/tiviate"
    const val BRANCH = "vivate-remote"
    const val PANEL = "https://dex1337x.github.io/tiviate/panel/"
    private const val ITERATIONS = 150_000

    /** A setup the panel sent, waiting for the viewer's yes. */
    data class Incoming(val at: Long, val backup: String, val summary: String, val auto: Boolean = false, val locks: JSONObject? = null)

    private val _incoming = MutableStateFlow<Incoming?>(null)
    val incoming: StateFlow<Incoming?> = _incoming
    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status

    class Prefs(context: Context) {
        private val sp = context.applicationContext.getSharedPreferences("vivate_remote", Context.MODE_PRIVATE)
        var enabled: Boolean get() = sp.getBoolean("enabled", false); set(v) = sp.edit().putBoolean("enabled", v).apply()
        var ask: Boolean get() = sp.getBoolean("ask", true); set(v) = sp.edit().putBoolean("ask", v).apply()
        var deviceId: String get() = sp.getString("id", "").orEmpty(); set(v) = sp.edit().putString("id", v).apply()
        var code: String get() = sp.getString("code", "").orEmpty(); set(v) = sp.edit().putString("code", v).apply()
        var token: String get() = sp.getString("token", "").orEmpty(); set(v) = sp.edit().putString("token", v).apply()
        // Set from the panel: what the box's own viewer may not see or change.
        var hideSources: Boolean get() = sp.getBoolean("hide_sources", false); set(v) = sp.edit().putBoolean("hide_sources", v).apply()
        var hideBackup: Boolean get() = sp.getBoolean("hide_backup", false); set(v) = sp.edit().putBoolean("hide_backup", v).apply()
        var lockPanel: Boolean get() = sp.getBoolean("lock_panel", false); set(v) = sp.edit().putBoolean("lock_panel", v).apply()
        fun locks() = JSONObject().put("hideSources", hideSources).put("hideBackup", hideBackup).put("lockPanel", lockPanel)
        fun setLocks(o: JSONObject) { hideSources = o.optBoolean("hideSources"); hideBackup = o.optBoolean("hideBackup"); lockPanel = o.optBoolean("lockPanel") }
        var lastAt: Long get() = sp.getLong("last", 0L); set(v) = sp.edit().putLong("last", v).apply()

        /** A fresh id and code (also used to lock out every panel that knew the old code). */
        fun newCode() {
            if (deviceId.isBlank()) deviceId = random(8)
            code = random(4) + "-" + random(4) + "-" + random(4)
            token = ""
        }
    }

    fun prefs(context: Context) = Prefs(context)

    private const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    private fun random(n: Int): String { val r = SecureRandom(); return (1..n).map { ALPHABET[r.nextInt(ALPHABET.length)] }.joinToString("") }

    // ---- encryption, the same as the panel's WebCrypto ----

    private fun key(code: String, id: String): ByteArray {
        // PBKDF2-HMAC-SHA256 written out: the system's own needs Android 8.
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(code.uppercase().replace(" ", "").toByteArray(), "HmacSHA256"))
        val salt = "vivate:$id".toByteArray()
        var u = mac.doFinal(salt + byteArrayOf(0, 0, 0, 1))
        val out = u.copyOf()
        repeat(ITERATIONS - 1) { u = mac.doFinal(u); for (i in out.indices) out[i] = (out[i].toInt() xor u[i].toInt()).toByte() }
        return out
    }

    @Volatile private var cachedKey: Pair<String, ByteArray>? = null
    private fun keyFor(p: Prefs): ByteArray {
        val tag = p.code + "|" + p.deviceId
        cachedKey?.let { if (it.first == tag) return it.second }
        return key(p.code, p.deviceId).also { cachedKey = tag to it }
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun unb64(s: String) = Base64.decode(s, Base64.DEFAULT)

    private fun seal(key: ByteArray, plain: String): JSONObject {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return JSONObject().put("v", 1).put("iv", b64(iv)).put("data", b64(c.doFinal(plain.toByteArray())))
    }

    private fun open(key: ByteArray, box: JSONObject): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, unb64(box.getString("iv"))))
        return String(c.doFinal(unb64(box.getString("data"))))
    }

    // ---- GitHub ----

    private fun url(p: Prefs, file: String) = "https://api.github.com/repos/$REPO/contents/remote/${p.deviceId}/$file"

    private fun get(http: OkHttpClient, p: Prefs, file: String, raw: Boolean): String? {
        // Reading the panel's message: GitHub's raw file server, not the API. The API allows 60 unsigned requests
        // an hour per home connection, so checking from a box (or two) ran out and remote setup stopped answering.
        // The changing query skips the raw server's 5 minute cache.
        if (raw) {
            val r = Request.Builder().url("https://raw.githubusercontent.com/$REPO/$BRANCH/remote/${p.deviceId}/$file?t=${System.currentTimeMillis()}")
                .header("Cache-Control", "no-cache").build()
            http.newCall(r).execute().use { resp ->
                if (resp.code == 404) return null
                if (resp.isSuccessful) return resp.body?.string()
                _status.value = "GitHub said ${resp.code}"
            }
        }
        val b = Request.Builder().url(url(p, file) + "?ref=$BRANCH&t=${System.currentTimeMillis() / 1000}")
            .header("Accept", if (raw) "application/vnd.github.raw+json" else "application/vnd.github+json")
            .header("Cache-Control", "no-cache")
        if (p.token.isNotBlank()) b.header("Authorization", "Bearer ${p.token}")
        http.newCall(b.build()).execute().use { r -> return if (r.isSuccessful) r.body?.string() else null }
    }

    private fun put(http: OkHttpClient, p: Prefs, file: String, content: String) {
        if (p.token.isBlank()) return
        val sha = runCatching { get(http, p, file, raw = false)?.let { JSONObject(it).optString("sha") } }.getOrNull()
        val body = JSONObject().put("message", "Vivate box ${p.deviceId}").put("branch", BRANCH)
            .put("content", b64(content.toByteArray())).apply { if (!sha.isNullOrBlank()) put("sha", sha) }
        val req = Request.Builder().url(url(p, file)).header("Authorization", "Bearer ${p.token}")
            .header("Accept", "application/vnd.github+json")
            .put(body.toString().toRequestBody("application/json".toMediaType())).build()
        http.newCall(req).execute().use { r -> if (!r.isSuccessful) error("GitHub said ${r.code}") }
    }

    /** Sends the box's current setup to the panel, answering request [reqAt]. */
    private fun reply(http: OkHttpClient, p: Prefs, reqAt: Long, extra: JSONObject) {
        val msg = extra.put("at", System.currentTimeMillis()).put("reqAt", reqAt).put("device", android.os.Build.MODEL)
        put(http, p, "from-tv.json", seal(keyFor(p), msg.toString()).toString())
    }

    /**
     * Checks for the panel's messages while Vivate is open and remote setup is on.
     * [backup] makes the box's current setup (a backup), sent back when the panel asks for it.
     */
    suspend fun run(context: Context, http: OkHttpClient, backup: suspend () -> String, version: String) {
        val p = prefs(context)
        while (true) {
            if (p.enabled && p.code.isNotBlank()) {
                runCatching { withContext(Dispatchers.IO) { check(http, p, backup, version) } }
                    .onFailure { _status.value = it.message ?: "Could not reach GitHub" }
            }
            delay(20_000L)
        }
    }

    /** Checks once now (the settings' Check now button). */
    suspend fun checkNow(context: Context, http: OkHttpClient, backup: suspend () -> String, version: String) {
        val p = prefs(context)
        if (!p.enabled) return
        runCatching { withContext(Dispatchers.IO) { check(http, p, backup, version) } }
            .onFailure { _status.value = it.message ?: "Could not reach GitHub" }
    }

    private suspend fun check(http: OkHttpClient, p: Prefs, backup: suspend () -> String, version: String) {
        val text = get(http, p, "to-tv.json", raw = true) ?: run { _status.value = "Waiting for the panel"; return }
        val msg = runCatching { JSONObject(open(keyFor(p), JSONObject(text))) }.getOrElse {
            _status.value = "A message with a different code was ignored"; return
        }
        val at = msg.optLong("at")
        if (at <= p.lastAt) { _status.value = "Connected"; return }
        p.lastAt = at
        msg.optString("token").takeIf { it.isNotBlank() }?.let { p.token = it }
        when (msg.optString("kind")) {
            "pull" -> {
                reply(http, p, at, JSONObject().put("kind", "setup").put("version", version).put("locks", p.locks()).put("backup", backup()))
                _status.value = "Setup sent to the panel"
            }
            "apply" -> {
                val b = msg.optJSONObject("backup") ?: return
                val inc = Incoming(at, b.toString(), summary(b), locks = msg.optJSONObject("locks"))
                _incoming.value = inc.copy(auto = !p.ask)
            }
        }
    }

    /** The viewer's answer to [Incoming]; when [ok] the caller has already restored it. */
    suspend fun answer(context: Context, http: OkHttpClient, inc: Incoming, ok: Boolean, error: String? = null) {
        _incoming.value = null
        val p = prefs(context)
        if (ok && error == null) inc.locks?.let { p.setLocks(it) }
        runCatching { withContext(Dispatchers.IO) { reply(http, p, inc.at, JSONObject().put("kind", if (ok && error == null) "applied" else "declined").put("error", error ?: "")) } }
        _status.value = if (ok && error == null) "Setup from the panel applied" else "Setup from the panel declined"
    }

    private fun summary(b: JSONObject): String {
        val t = b.optJSONObject("tables")
        val playlists = t?.optJSONArray("playlist")?.length() ?: 0
        val guides = t?.optJSONArray("epg_source")?.length() ?: 0
        val addons = b.optJSONObject("mod")?.optJSONObject("addons")?.optJSONArray("list")?.length() ?: 0
        return "$playlists playlists, $guides extra guides, $addons addons, settings and VPN"
    }
}
