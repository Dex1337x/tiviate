package app.tiviate.data

import app.tiviate.ui.I18n
import app.tiviate.ui.t
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * "Easier with your phone": while a screen shows it, the TV serves a small page on the home network. The phone
 * opens it (QR code or address), and with the 4-digit code shown on the TV sends a playlist (login, link or M3U
 * file) or API keys, or (ORGANISE) organises the channels through [onAsk], whose answer goes back as JSON.
 * Only the right code is accepted; after [MAX_WRONG] wrong ones the TV shows a new code and stops listening to codes
 * for a while that doubles each time (Vivate: a new code alone let a device on the network keep guessing, and a
 * backup holds every login). Requests sent from another web site (Origin isn't this page) are refused.
 */
class PhoneLink(
    private val form: Form,
    private val onAsk: ((Map<String, String>) -> String)? = null,
    private val onReceive: (Map<String, String>) -> Unit,
) {
    /** Vivate: EXPORT = a page with one button that downloads this TV's backup to the phone. */
    enum class Form { PLAYLIST, KEYS, ORGANISE, EXPORT }

    private val random = SecureRandom()
    private val _code = MutableStateFlow(newCode())
    val code: StateFlow<String> = _code
    @Volatile var port = 0
        private set
    @Volatile private var server: ServerSocket? = null
    private val wrong = AtomicInteger()
    /** Vivate: codes are refused until then (ms), after [MAX_WRONG] wrong ones; [lockouts] doubles the wait. */
    @Volatile private var lockedUntil = 0L
    private val lockouts = AtomicInteger()
    /** Vivate: at most this many phones talking to the TV at once (each request can carry a big file). */
    private val slots = java.util.concurrent.Semaphore(MAX_CONNECTIONS)

    /** Starts listening (first free port of 8765–8775); false when none is free. */
    fun start(): Boolean {
        if (server != null) return true
        val ss = (8765..8775).firstNotNullOfOrNull { p -> runCatching { ServerSocket(p) }.getOrNull() } ?: return false
        server = ss
        port = ss.localPort
        thread(name = "phone-link", isDaemon = true) {
            while (!ss.isClosed) {
                val socket = runCatching { ss.accept() }.getOrNull() ?: break
                if (!slots.tryAcquire()) { runCatching { socket.close() }; continue }
                thread(isDaemon = true) { try { runCatching { socket.use { handle(it) } } } finally { slots.release() } }
            }
        }
        return true
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
    }

    /** "http://192.168.1.9:8765", or null when the TV isn't on a network. */
    fun address(): String? = localAddress()?.let { "http://$it:$port" }

    /** The address with the code, for the QR code (scanning fills the code in). */
    fun link(): String? = address()?.let { "$it/?code=${code.value}" }

    private fun newCode() = "%04d".format(random.nextInt(10_000))

    private fun handle(socket: Socket) {
        socket.soTimeout = 20_000
        val input = BufferedInputStream(socket.getInputStream())
        val out = socket.getOutputStream()
        val request = readLine(input)?.split(' ') ?: return
        val method = request.getOrNull(0).orEmpty()
        val path = request.getOrNull(1).orEmpty().substringBefore('?')
        var length = 0
        var origin: String? = null
        var host: String? = null
        while (true) {
            val line = readLine(input) ?: return
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim()
            val value = line.substring(colon + 1).trim()
            when {
                name.equals("Content-Length", ignoreCase = true) -> length = value.toIntOrNull() ?: 0
                name.equals("Origin", ignoreCase = true) -> origin = value
                name.equals("Host", ignoreCase = true) -> host = value
            }
        }
        // Vivate: a page on another site can't post here from the viewer's own browser (its Origin isn't this TV's
        // page). The phone's page sends its own Origin, or none.
        if (method == "POST" && origin != null && origin != "http://$host") return respond(out, 403, JSON, """{"ok":false}""")
        when {
            method == "GET" && path == "/" -> respond(out, 200, "text/html; charset=utf-8", when (form) { Form.ORGANISE -> organiserPage(); Form.EXPORT -> exportPage(); else -> page() })
            method == "POST" && (path == "/send" || (path == "/api" && onAsk != null)) -> {
                if (length !in 0..MAX_BODY) return respond(out, 413, JSON, """{"ok":false}""")
                if (System.currentTimeMillis() < lockedUntil) return respond(out, 429, JSON, """{"ok":false,"wait":true}""")
                val body = ByteArray(length)
                var read = 0
                while (read < length) {
                    val n = input.read(body, read, length - read)
                    if (n < 0) break
                    read += n
                }
                val fields = parseForm(String(body, 0, read, Charsets.UTF_8))
                if (!MessageDigest.isEqual(fields["code"].orEmpty().trim().toByteArray(), code.value.toByteArray())) {
                    if (wrong.incrementAndGet() >= MAX_WRONG) {
                        wrong.set(0)
                        _code.value = newCode()
                        val n = lockouts.incrementAndGet().coerceAtMost(6)
                        lockedUntil = System.currentTimeMillis() + (LOCK_MS shl (n - 1)).coerceAtMost(MAX_LOCK_MS)
                        EventLog.note("Phone link", "$MAX_WRONG wrong codes: new code, codes refused for a while")
                    }
                    return respond(out, 403, JSON, """{"ok":false}""")
                }
                wrong.set(0)
                lockouts.set(0)
                if (path == "/api") {
                    val answer = runCatching { onAsk!!.invoke(fields - "code") }.getOrElse { """{"error":"failed"}""" }
                    return respond(out, 200, JSON, answer)
                }
                onReceive(fields - "code")
                respond(out, 200, JSON, """{"ok":true}""")
            }
            else -> respond(out, 404, "text/plain; charset=utf-8", "Not found")
        }
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (sb.length < 8_192) {
            val c = input.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
        }
        return null
    }

    private fun respond(out: OutputStream, status: Int, type: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val reason = when (status) { 200 -> "OK"; 403 -> "Forbidden"; 404 -> "Not Found"; 429 -> "Too Many Requests"; else -> "Error" }
        out.write("HTTP/1.1 $status $reason\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(bytes)
        out.flush()
    }

    /** The phone's page, in the app's language: the code, then the playlist (or keys) fields, then Send. */
    private fun page(): String {
        fun h(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        fun js(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("<", "\\u003c").replace(">", "\\u003e") + "\""
        fun field(label: String, name: String, type: String = "text", hint: String = "") =
            """<label for="$name">${h(label)}</label><input id="$name" name="$name" type="$type" placeholder="${h(hint)}" autocomplete="off" autocapitalize="off" spellcheck="false">"""
        val fields = when (form) {
            Form.PLAYLIST -> """
                <div class="tabs" role="radiogroup">
                  <label><input type="radio" name="type" value="xtream" checked><span>${h(t("Xtream Codes"))}</span></label>
                  <label><input type="radio" name="type" value="m3u"><span>${h(t("M3U link"))}</span></label>
                  <label><input type="radio" name="type" value="file"><span>${h(t("M3U file"))}</span></label>
                  <label><input type="radio" name="type" value="stalker"><span>${h(t("Stalker portal"))}</span></label>
                  <label><input type="radio" name="type" value="backup"><span>${h(t("Restore a backup"))}</span></label>
                </div>
                <div id="xtream">${field(t("Server"), "server", "url", "http://provider.example:8080")}${field(t("Username"), "username")}${field(t("Password"), "password", "password")}</div>
                <div id="m3u" class="hide">${field(t("Playlist address"), "url", "url", "http://…/playlist.m3u")}</div>
                <div id="file" class="hide"><label for="m3ufile">${h(t("M3U file"))}</label><input id="m3ufile" type="file" accept=".m3u,.m3u8,.txt"></div>
                <div id="stalker" class="hide">${field(t("Portal address"), "portal", "url", "http://portal.example/c/")}${field(t("MAC address"), "mac", "text", "00:1A:79:12:34:56")}</div>
                <div id="backup" class="hide"><p>${h(t("Copy another TV's whole setup here: playlists, guides, favourites, settings and the VPN. Make the backup on the other TV (Settings → Playlists → Organise from your phone → Download backup)."))}</p>
                  <label for="backupfile">${h(t("Backup file"))}</label><input id="backupfile" type="file" accept=".json,application/json"></div>
                <div id="extras">
                ${field(t("Name (optional)"), "name")}
                ${field(t("TV guide link (optional)"), "epg", "url", "https://…/epg.xml.gz")}
                <label class="check"><input type="checkbox" name="guideFirst" value="1" checked><span>${h(t("Put this guide first (above the provider's guide)"))}</span></label>
                <label class="check"><input type="checkbox" name="guideLogos" value="1" checked><span>${h(t("Prefer the guide's channel logos"))}</span></label>
                <h2 style="font-size:18px;margin:26px 0 0">${h(t("Backup accounts (optional)"))}</h2>
                <p style="margin:6px 0 0">${h(t("Used in this order when a channel can't play on the account above, or the account is busy or expired."))}</p>
                <div id="backups"></div>
                <button type="button" id="addBackup" style="background:#121c2e;color:#3fd0e0;border:1px solid #2a3a52">${h(t("Add a backup account"))}</button>
                <h2 style="font-size:18px;margin:26px 0 0">VPN (PIA, optional)</h2>
                ${field("PIA username", "piaUser", "text", "p1234567")}${field("PIA password", "piaPass", "password")}
                <label class="check"><input type="checkbox" name="piaAuto" value="1" checked><span>Connect the VPN automatically when Vivate starts</span></label>
                <h2 style="font-size:18px;margin:26px 0 0">Addons (optional)</h2>
                <p style="margin:6px 0 0">Stremio-style addon links (manifest.json or stremio://), one per line. Their movies and series appear in Movies &amp; Series.</p>
                <textarea name="addons" rows="3" style="width:100%;box-sizing:border-box;margin-top:8px" placeholder="https://…/manifest.json"></textarea>
                <label class="check"><input type="checkbox" name="p2p" value="1"><span>P2P sources (torrents)</span></label>
                </div>
            """
            Form.KEYS -> field("TMDB", "tmdb") + field("OMDb", "omdb") + field("OpenSubtitles", "opensubtitles")
            Form.ORGANISE, Form.EXPORT -> ""
        }
        val intro = if (form == Form.PLAYLIST) t("Send a playlist to your TV: your provider's login, a playlist link or an M3U file.")
            else t("Send your API keys to your TV. Fields you leave empty stay as they are.")
        return """<!doctype html><html lang="${h(I18n.current)}"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Vivate</title><style>
:root{color-scheme:dark}body{margin:0;font-family:system-ui,-apple-system,Roboto,sans-serif;background:#0b1220;color:#e8eef7}
main{max-width:520px;margin:0 auto;padding:28px 16px 48px}h1{font-size:24px;margin:0 0 6px}p{color:#9fb0c6;margin:0 0 18px;line-height:1.5}
label{display:block;font-size:14px;color:#9fb0c6;margin:16px 0 6px}
input{width:100%;box-sizing:border-box;padding:13px;border-radius:10px;border:1px solid #2a3a52;background:#121c2e;color:#e8eef7;font-size:16px}
input:focus{outline:2px solid #3fd0e0;border-color:transparent}#code{font-size:24px;letter-spacing:6px;max-width:160px}
.tabs{display:flex;gap:8px;margin-top:20px;flex-wrap:wrap}.tabs label{margin:0;padding:10px 14px;border-radius:999px;background:#121c2e;border:1px solid #2a3a52;color:#e8eef7}
.tabs input{position:absolute;opacity:0;width:1px}.tabs label:has(input:checked){border-color:#3fd0e0;color:#3fd0e0}
button{margin-top:24px;width:100%;padding:15px;border:0;border-radius:12px;background:#3fd0e0;color:#08131f;font-size:17px;font-weight:600}
#status{margin-top:16px;min-height:24px;line-height:1.5}.hide{display:none}
.check{display:flex;gap:10px;align-items:center;color:#e8eef7}.check input{width:auto;transform:scale(1.4)}
select{width:100%;box-sizing:border-box;padding:13px;border-radius:10px;border:1px solid #2a3a52;background:#121c2e;color:#e8eef7;font-size:16px}
.backup{margin-top:18px;padding:4px 14px 16px;border:1px solid #2a3a52;border-radius:12px}
</style></head><body><main><h1>Vivate</h1><p>${h(intro)}</p>
<form id="f">${field(t("Code shown on the TV"), "code", "text")}$fields
<button type="submit">${h(t("Send to the TV"))}</button><div id="status" role="status"></div></form></main>
<script>
const $ = id => document.getElementById(id);
const q = new URLSearchParams(location.search); if (q.get('code')) $('code').value = q.get('code');
window.addEventListener('load', () => { const r = q.get('type') && document.querySelector('input[name=type][value="' + q.get('type') + '"]'); if (r) { r.checked = true; r.dispatchEvent(new Event('change')); } });
$('code').setAttribute('inputmode', 'numeric'); $('code').setAttribute('maxlength', '4');
document.querySelectorAll('input[name=type]').forEach(r => r.addEventListener('change', () => {
  for (const id of ['xtream', 'm3u', 'file', 'stalker', 'backup']) $(id).classList.toggle('hide', id !== r.value);
  $('extras').classList.toggle('hide', r.value === 'backup');
}));
function addBackup() {
  const box = document.createElement('div'); box.className = 'backup';
  box.innerHTML = '<label>' + ${js(t("Type"))} + '</label><select class="bt"><option value="xtream">Xtream Codes</option><option value="m3u">' + ${js(t("M3U link"))} + '</option></select>'
    + '<label>' + ${js(t("Name (optional)"))} + '</label><input class="bn">'
    + '<div class="bx"><label>' + ${js(t("Server"))} + '</label><input class="bs" type="url" placeholder="http://provider.example:8080"><label>' + ${js(t("Username"))} + '</label><input class="bu"><label>' + ${js(t("Password"))} + '</label><input class="bp" type="password"></div>'
    + '<div class="bm hide"><label>' + ${js(t("Playlist address"))} + '</label><input class="bl" type="url"></div>';
  box.querySelector('.bt').onchange = ev => { const m = ev.target.value === 'm3u'; box.querySelector('.bx').classList.toggle('hide', m); box.querySelector('.bm').classList.toggle('hide', !m); };
  $('backups').append(box);
}
if ($('addBackup')) $('addBackup').onclick = addBackup;
$('f').addEventListener('submit', async e => {
  e.preventDefault();
  const status = $('status');
  const data = new URLSearchParams(new FormData(e.target));
  const extra = [];
  document.querySelectorAll('#backups .backup').forEach(b => extra.push({
    type: b.querySelector('.bt').value, name: b.querySelector('.bn').value, server: b.querySelector('.bs').value,
    username: b.querySelector('.bu').value, password: b.querySelector('.bp').value, url: b.querySelector('.bl').value }));
  if (extra.length) data.set('extra', JSON.stringify(extra));
  if (data.get('type') === 'file') {
    const file = $('m3ufile').files[0];
    if (!file) { status.textContent = ${js(t("Choose an M3U file first."))}; return; }
    data.set('m3u', await file.text()); data.set('filename', file.name);
  }
  if (data.get('type') === 'backup') {
    const file = $('backupfile').files[0];
    if (!file) { status.textContent = ${js(t("Choose the backup file first."))}; return; }
    data.set('backup', await file.text());
  }
  status.textContent = ${js(t("Sending…"))};
  try {
    const r = await fetch('/send', { method: 'POST', body: data });
    status.textContent = r.ok ? ${js(t("Sent. Look at your TV."))} : r.status === 403 ? ${js(t("Wrong code. Check the code on the TV."))} : r.status === 429 ? ${js(t("Too many wrong codes. Wait a minute, then type the new code shown on the TV."))} : ${js(t("The TV couldn't take it. Try again."))};
  } catch (x) { status.textContent = ${js(t("Couldn't reach the TV. Is the phone on the same Wi-Fi?"))}; }
});
</script></body></html>"""
    }


    /**
     * Vivate: export this TV's whole setup to the phone (playlists and logins, guides, favourites, channel
     * choices, settings, VPN), to restore on another TV with "Restore a backup" when adding a playlist.
     */
    private fun exportPage(): String {
        fun h(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        return """<!doctype html><html lang="${h(I18n.current)}"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Vivate: export</title><style>
:root{color-scheme:dark}body{margin:0;font-family:system-ui,-apple-system,Roboto,sans-serif;background:#0b1220;color:#e8eef7}
main{max-width:520px;margin:0 auto;padding:28px 16px 48px}h1{font-size:24px;margin:0 0 6px}p{color:#9fb0c6;margin:0 0 16px;line-height:1.5}
input{box-sizing:border-box;padding:13px;border-radius:10px;border:1px solid #2a3a52;background:#121c2e;color:#e8eef7;font-size:24px;letter-spacing:6px;max-width:160px}
button{margin-top:20px;width:100%;padding:15px;border:0;border-radius:12px;background:#3fd0e0;color:#08131f;font-size:17px;font-weight:600}
#status{margin-top:16px;min-height:24px;line-height:1.5;color:#3fd0e0}ol{color:#9fb0c6;line-height:1.6;padding-left:20px}
</style></head><body><main><h1>Export this TV's setup</h1>
<p>Saves everything on this TV to your phone: playlists and their logins, TV guides (with their order), favourites, hidden and renamed channels, settings and the VPN login.</p>
<input id="code" inputmode="numeric" maxlength="4" placeholder="Code">
<button id="go">Download the backup to this phone</button><div id="status" role="status"></div>
<p style="margin-top:28px"><b>To set up another TV with it:</b></p>
<ol><li>Install Vivate on the other TV and choose to add a playlist.</li><li>Scan the QR code it shows, open <b>Restore a backup</b> and pick this file.</li><li>Send: the TV restores everything and restarts.</li></ol>
<p>The file holds your logins: keep it private.</p>
</main><script>
const el = id => document.getElementById(id);
const q = new URLSearchParams(location.search); if (q.get('code')) el('code').value = q.get('code');
el('go').onclick = async () => {
  const code = el('code').value.trim();
  el('status').textContent = 'Getting the backup…';
  try {
    const r = await fetch('/api', { method: 'POST', body: new URLSearchParams({ code, action: 'backup' }) });
    if (r.status === 403) { el('status').textContent = 'Wrong code. Check the code on the TV.'; return; }
    if (r.status === 429) { el('status').textContent = 'Too many wrong codes. Wait a minute, then type the new code shown on the TV.'; return; }
    const text = await r.text();
    const day = new Date().toISOString().slice(0, 10);
    const a = document.createElement('a');
    a.href = URL.createObjectURL(new Blob([text], { type: 'application/json' }));
    a.download = 'tiviate-backup-' + day + '.json'; a.click();
    el('status').textContent = 'Saved to your phone as tiviate-backup-' + day + '.json';
  } catch (x) { el('status').textContent = "Couldn't reach the TV. Is the phone on the same Wi-Fi?"; }
};
</script></body></html>"""
    }

    /**
     * Organise from your phone: groups (show or hide, rename, move) with their channels (show or hide, rename,
     * favourite), and a backup to the phone or back from it. Everything goes through /api with the code.
     */
    private fun organiserPage(): String {
        fun h(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        fun js(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("<", "\\u003c").replace(">", "\\u003e") + "\""
        return """<!doctype html><html lang="${h(I18n.current)}"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Vivate</title><style>
:root{color-scheme:dark}body{margin:0;font-family:system-ui,-apple-system,Roboto,sans-serif;background:#0b1220;color:#e8eef7}
main{max-width:640px;margin:0 auto;padding:24px 14px 48px}h1{font-size:24px;margin:0 0 6px}h2{font-size:18px;margin:28px 0 8px}p{color:#9fb0c6;margin:0 0 14px;line-height:1.5}
input{box-sizing:border-box;padding:12px;border-radius:10px;border:1px solid #2a3a52;background:#121c2e;color:#e8eef7;font-size:16px}
button{padding:9px 12px;border:1px solid #2a3a52;border-radius:9px;background:#121c2e;color:#e8eef7;font-size:14px}
button.main{background:#3fd0e0;color:#08131f;border:0;font-weight:600;padding:12px 18px}
.row{display:flex;align-items:center;gap:6px;padding:10px 0;border-bottom:1px solid #1c2940;flex-wrap:wrap}.row .name{flex:1;min-width:140px}
select{padding:9px;border-radius:9px;border:1px solid #2a3a52;background:#121c2e;color:#e8eef7;font-size:14px}
.off .name{color:#6b7c93;text-decoration:line-through}.count{color:#9fb0c6;font-size:13px}.channels{margin:0 0 6px 14px}.hide{display:none}#status{min-height:22px;color:#3fd0e0}
</style></head><body><main><h1>Vivate</h1><p>${h(t("Organise this TV's channels and groups from your phone, or copy its setup to another TV."))}</p>
<div id="login"><input id="code" inputmode="numeric" maxlength="4" placeholder="${h(t("Code shown on the TV"))}"> <button class="main" id="open">${h(t("Open"))}</button></div>
<div id="status" role="status"></div>
<div id="app" class="hide">
<h2>${h(t("Account"))}</h2><div id="account" class="count"></div>
<h2>${h(t("TV guides"))}</h2><p>${h(t("Turn guides on or off and put them in order: when two guides have the same channel, the higher one wins."))}</p>
<div id="guides"></div>
<input id="guide" type="url" placeholder="https://…/guide.xml.gz" style="width:100%"> <button id="addGuide">${h(t("Add"))}</button> <button id="updateGuide">${h(t("Update guide now"))}</button>
<h2>Addons</h2><p>Paste an addon's link (manifest.json or stremio://). Its movies and series appear in Movies &amp; Series on the TV.</p>
<div id="addons"></div>
<input id="addonLink" type="url" placeholder="https://…/manifest.json" style="width:100%"> <button id="addAddon" class="main">Add addon</button>
<label class="row"><input id="p2p" type="checkbox"> <span class="name">P2P sources (torrents)</span></label>
<h2>VPN</h2><p>Only Vivate's traffic goes through the VPN. PIA logs in with its username; other providers (Surfshark, Proton, Mullvad…) use a WireGuard file.</p>
<div id="vpnState" class="count"></div>
<label for="vpnProfile" class="name">VPN in use</label><select id="vpnProfile" style="width:100%;margin:6px 0"></select>
<input id="vpnUser" placeholder="PIA username" autocomplete="off" style="width:100%;margin:6px 0">
<input id="vpnPass" type="password" placeholder="PIA password (leave empty to keep)" autocomplete="off" style="width:100%;margin:6px 0">
<select id="vpnRegion" style="width:100%;margin:6px 0"></select>
<label class="row"><input id="vpnAuto" type="checkbox"> <span class="name">Connect automatically when Vivate starts</span></label>
<button id="vpnSave">Save</button> <button id="vpnConnect" class="main">Connect</button> <button id="vpnDisconnect">Disconnect</button>
<details style="margin-top:14px"><summary>Add a WireGuard VPN (Surfshark, Proton, Mullvad…)</summary>
<p id="wgHelp"></p>
<select id="wgProvider" style="width:100%;margin:6px 0"></select>
<input id="wgName" placeholder="Name (optional), e.g. Surfshark London" autocomplete="off" style="width:100%;margin:6px 0">
<input id="wgFile" type="file" accept=".conf,text/plain" style="width:100%;margin:6px 0">
<button id="wgAdd" class="main">Add to the TV</button> <button id="wgRemove">Remove the VPN in use</button>
</details>
<h2>${h(t("Playback and logos"))}</h2><div id="prefs"></div>
<button id="clearPics">${h(t("Clear picture cache"))}</button>
<h2>${h(t("Groups"))}</h2><div id="groups"></div>
<h2>${h(t("Backup"))}</h2><p>${h(t("Copy this TV's setup to another TV: download the backup here, then restore it there."))}</p>
<button id="backup">${h(t("Download backup"))}</button> <label><button id="restorePick">${h(t("Restore a backup"))}</button><input id="restoreFile" type="file" accept=".json,application/json" class="hide"></label></div>
</main><script>
const $ = id => document.getElementById(id);
let code = new URLSearchParams(location.search).get('code') || '';
const say = s => $('status').textContent = s;
async function api(action, extra) {
  const r = await fetch('/api', { method: 'POST', body: new URLSearchParams(Object.assign({ code, action }, extra || {})) });
  if (r.status === 403) { $('app').classList.add('hide'); $('login').classList.remove('hide'); say(${js(t("Wrong code. Check the code on the TV."))}); throw 0; }
  if (r.status === 429) { $('app').classList.add('hide'); $('login').classList.remove('hide'); say(${js(t("Too many wrong codes. Wait a minute, then type the new code shown on the TV."))}); throw 0; }
  return r.json();
}
function button(label, onClick) { const b = document.createElement('button'); b.textContent = label; b.onclick = onClick; return b; }
async function groups() {
  const list = (await api('groups')).groups; const box = $('groups'); box.textContent = '';
  for (const g of list) {
    const row = document.createElement('div'); row.className = 'row' + (g.hidden ? ' off' : '');
    const name = document.createElement('span'); name.className = 'name'; name.textContent = g.label + ' '; 
    const count = document.createElement('span'); count.className = 'count'; count.textContent = g.count; name.append(count);
    const channels = document.createElement('div'); channels.className = 'channels hide';
    row.append(name,
      button(g.hidden ? ${js(t("Show"))} : ${js(t("Hide"))}, async () => { await api('hideGroup', { name: g.name, hidden: g.hidden ? '0' : '1' }); groups(); }),
      button(${js(t("Rename"))}, async () => { const n = prompt(${js(t("Group name"))}, g.label); if (n !== null) { await api('renameGroup', { name: g.name, label: n }); groups(); } }),
      button('▲', async () => { await api('moveGroup', { name: g.name, by: '-1' }); groups(); }),
      button('▼', async () => { await api('moveGroup', { name: g.name, by: '1' }); groups(); }),
      button(${js(t("Channels"))}, async () => { channels.classList.toggle('hide'); if (!channels.classList.contains('hide')) showChannels(g.name, channels); }));
    box.append(row, channels);
  }
}
async function showChannels(group, box) {
  const list = (await api('channels', { group })).channels; box.textContent = '';
  for (const c of list) {
    const row = document.createElement('div'); row.className = 'row' + (c.hidden ? ' off' : '');
    const name = document.createElement('span'); name.className = 'name'; name.textContent = c.name;
    row.append(name,
      button(c.hidden ? ${js(t("Show"))} : ${js(t("Hide"))}, async () => { await api('hideChannel', { key: c.key, hidden: c.hidden ? '0' : '1' }); showChannels(group, box); }),
      button(${js(t("Rename"))}, async () => { const n = prompt(${js(t("Channel name"))}, c.name); if (n !== null) { await api('renameChannel', { key: c.key, name: n }); showChannels(group, box); } }),
      button(c.favorite ? '★' : '☆', async () => { await api('favorite', { key: c.key }); showChannels(group, box); }));
    box.append(row);
  }
}
async function panel() {
  const s = await api('status');
  showVpn(s);
  showAddons(s);
  const acc = $('account'); acc.textContent = '';
  if (s.account) {
    const exp = s.account.expires ? new Date(s.account.expires).toLocaleDateString() : '-';
    acc.textContent = (s.account.status || '') + ' · ' + ${js(t("Expires"))} + ' ' + exp + ' · ' + ${js(t("Connections"))} + ' ' + s.account.active + '/' + s.account.max;
  } else acc.textContent = ${js(t("No account details for this playlist."))};
  const box = $('guides'); box.textContent = '';
  (s.guides || []).forEach((g, i) => {
    const row = document.createElement('div'); row.className = 'row' + (g.on ? '' : ' off');
    const name = document.createElement('span'); name.className = 'name';
    name.textContent = (i + 1) + '. ' + g.name + (g.own ? ' ' + ${js(t("(from playlist)"))} : '') + (g.error ? ' ⚠ ' + g.error : '');
    row.append(name,
      button(g.on ? ${js(t("Turn off"))} : ${js(t("Turn on"))}, async () => { await api('guideOn', { id: g.id, on: g.on ? '0' : '1' }); panel(); }),
      button('▲', async () => { await api('guideMove', { id: g.id, by: '-1' }); panel(); }),
      button('▼', async () => { await api('guideMove', { id: g.id, by: '1' }); panel(); }),
      button(${js(t("First"))}, async () => { await api('guideTop', { id: g.id }); panel(); }));
    if (!g.own) row.append(button(${js(t("Remove"))}, async () => { if (confirm(${js(t("Remove this guide?"))})) { await api('guideRemove', { id: g.id }); panel(); } }));
    box.append(row);
  });
  const prefs = $('prefs'); prefs.textContent = '';
  if (s.settings) {
    const toggle = (key, label) => {
      const row = document.createElement('div'); row.className = 'row';
      const name = document.createElement('span'); name.className = 'name'; name.textContent = label;
      row.append(name, button(s.settings[key] ? ${js(t("On"))} : ${js(t("Off"))}, async () => { await api('setting', { name: key, value: s.settings[key] ? '0' : '1' }); panel(); }));
      prefs.append(row);
    };
    toggle('simpleMode', ${js(t("Simple mode (fullscreen TV only, for older viewers)"))});
    const choose = (key, label, options) => {
      const row = document.createElement('div'); row.className = 'row';
      const name = document.createElement('span'); name.className = 'name'; name.textContent = label;
      const sel = document.createElement('select');
      (options || []).forEach(p => { const o = document.createElement('option'); o.value = p.name; o.textContent = p.label; o.selected = p.name === String(s.settings[key]); sel.append(o); });
      sel.onchange = async () => { await api('setting', { name: key, value: sel.value }); panel(); };
      row.append(name, sel); prefs.append(row);
    };
    toggle('clockVpn', ${js(t("Show the VPN's status beside the clock"))});
    toggle('clockWeather', ${js(t("Show the weather beside the clock"))});
    toggle('menuExpiry', ${js(t("Account expiry in the side menu"))});
    {
      const row = document.createElement('div'); row.className = 'row';
      const name = document.createElement('span'); name.className = 'name'; name.textContent = ${js(t("Weather for (empty: where the TV is)"))};
      const input = document.createElement('input'); input.value = s.settings.weatherTown || ''; input.placeholder = 'Limerick';
      row.append(name, input, button(${js(t("Save"))}, async () => { await api('setting', { name: 'weatherTown', value: input.value }); panel(); }));
      prefs.append(row);
    }
    toggle('lineupsOn', ${js(t("Use channel line-ups"))});
    (s.lineups || []).forEach(l => {
      const row = document.createElement('div'); row.className = 'row';
      const name = document.createElement('span'); name.className = 'name'; name.textContent = l.name;
      row.append(name, button(l.on ? ${js(t("On"))} : ${js(t("Off"))}, async () => { await api('lineupToggle', { id: l.id }); panel(); }));
      if (l.custom) row.append(button(${js(t("Delete"))}, async () => { if (confirm(${js(t("Delete this line-up?"))})) { await api('lineupDelete', { id: l.id }); panel(); } }));
      prefs.append(row);
    });
    toggle('lineupNumbers', ${js(t("Use the first line-up's channel numbers"))});
    toggle('lineupRest', ${js(t("Add the country's other channels after a line-up"))});
    {
      const box = document.createElement('div'); box.className = 'row'; box.style.flexDirection = 'column'; box.style.alignItems = 'stretch';
      const title = document.createElement('span'); title.className = 'name'; title.textContent = ${js(t("Add your own line-up: one channel per line, like 1 TVP1"))};
      const nm = document.createElement('input'); nm.placeholder = ${js(t("Name, e.g. Canal+ Polska"))};
      const co = document.createElement('input'); co.placeholder = ${js(t("Country code, e.g. pl, uk, ie"))};
      const tx = document.createElement('textarea'); tx.rows = 8; tx.placeholder = '1 TVP1\n2 TVP2\n3 Polsat'; tx.style.width = '100%';
      box.append(title, nm, co, tx, button(${js(t("Save line-up"))}, async () => { await api('lineupSave', { name: nm.value, country: co.value, text: tx.value }); panel(); }));
      prefs.append(box);
    }
    choose('simpleChannels', ${js(t("Simple mode channels"))}, s.simpleChannelChoices);
    toggle('simpleLock', ${js(t("Lock simple mode with the PIN"))});
    toggle('simpleOnStart', ${js(t("Start in simple mode"))});
    choose('simpleSize', ${js(t("Simple mode size"))}, s.simpleSizes);
    choose('simpleBannerSec', ${js(t("Simple mode banner time"))}, s.bannerSeconds);
    choose('player', ${js(t("Player"))}, s.players);
    toggle('hideSports', ${js(t("Hide Sports in the side menu"))});
    toggle('hideLibrary', ${js(t("Hide Movies & Series in the side menu"))});
    toggle('hideRecordings', ${js(t("Hide Recordings in the side menu"))});
    toggle('guideLogosFirst', ${js(t("Prefer the guide's channel logos"))});
    toggle('matchRefreshRate', ${js(t("Match the TV's refresh rate to the channel"))});
    toggle('tunneling', ${js(t("Tunneled playback"))});
    const row = document.createElement('div'); row.className = 'row';
    const name = document.createElement('span'); name.className = 'name'; name.textContent = ${js(t("Buffer size"))};
    const sel = document.createElement('select');
    (s.buffers || []).forEach(b => { const o = document.createElement('option'); o.value = b.name; o.textContent = b.label; o.selected = b.name === s.settings.buffer; sel.append(o); });
    sel.onchange = async () => { await api('setting', { name: 'buffer', value: sel.value }); say(${js(t("Saved. It applies to the next channel you open."))}); };
    row.append(name, sel); prefs.append(row);
  }
}
function showVpn(s) {
  if (!s.vpn) return;
  const v = s.vpn;
  const isPia = !v.active || v.active === 'pia';
  for (const id of ['vpnUser', 'vpnPass', 'vpnRegion', 'vpnSave']) $(id).classList.toggle('hide', !isPia);
  const ps = $('vpnProfile'); ps.textContent = '';
  (v.profiles || []).forEach(p => { const o = document.createElement('option'); o.value = p.id; o.textContent = p.name; o.selected = p.id === v.active; ps.append(o); });
  const pv = $('wgProvider');
  if (!pv.options.length) {
    (v.providers || []).forEach(p => { const o = document.createElement('option'); o.value = p.name; o.textContent = p.label; o.dataset.help = p.help; pv.append(o); });
    const help = () => { const o = pv.options[pv.selectedIndex]; $('wgHelp').textContent = o ? o.dataset.help : ''; };
    pv.onchange = help; help();
  }
  $('wgRemove').classList.toggle('hide', isPia);
  $('vpnState').textContent = v.state === 'ON' ? 'Connected' + (v.where ? ' · ' + v.where : '') : v.state === 'CONNECTING' ? 'Connecting…' : 'Not connected' + (v.message ? ': ' + v.message : '');
  if (document.activeElement !== $('vpnUser')) $('vpnUser').value = v.user || '';
  $('vpnPass').placeholder = v.hasPass ? 'PIA password (saved - leave empty to keep)' : 'PIA password';
  $('vpnAuto').checked = !!v.auto;
  const sel = $('vpnRegion'); sel.textContent = '';
  const opt = (id, name) => { const o = document.createElement('option'); o.value = id; o.textContent = name; o.selected = id === v.region; return o; };
  const ms = r => r.ping >= 0 ? r.ping : 1e9;
  const label = r => r.name + (r.ping >= 0 ? ' · ' + r.ping + ' ms' : '');
  sel.append(opt('auto', '⚡ Auto (fastest)'));
  let names = null; try { names = new Intl.DisplayNames(['en'], { type: 'region' }); } catch (x) {}
  const flag = c => /^[A-Za-z]{2}$/.test(c) ? String.fromCodePoint(...c.toUpperCase().split('').map(ch => 0x1F1E6 + ch.charCodeAt(0) - 65)) : '';
  const country = c => { try { return (names && c) ? names.of(c.toUpperCase()) : (c || 'Other'); } catch (x) { return c || 'Other'; } };
  const groups = {};
  (s.regions || []).forEach(r => { (groups[r.country] = groups[r.country] || []).push(r); });
  const best = c => Math.min.apply(null, groups[c].map(ms));
  Object.keys(groups).sort((a, b) => (best(a) - best(b)) || country(a).localeCompare(country(b))).forEach(c => {
    const g = document.createElement('optgroup'); g.label = (flag(c) + ' ' + country(c)).trim() + (best(c) < 1e9 ? ' · ' + best(c) + ' ms' : '');
    groups[c].sort((a, b) => ms(a) - ms(b)).forEach(r => g.append(opt(r.id, label(r))));
    sel.append(g);
  });
}
function showAddons(s) {
  const box = $('addons'); box.textContent = '';
  (s.addons || []).forEach(a => {
    const row = document.createElement('div'); row.className = 'row';
    const name = document.createElement('span'); name.className = 'name'; name.textContent = a.name + (a.catalogs ? ' · ' + a.catalogs + ' catalogs' : '');
    row.append(name, button('Remove', async () => { await api('addonRemove', { url: a.url }); say('Addon removed.'); panel(); }));
    box.append(row);
  });
  $('p2p').checked = !!s.p2p;
}
async function vpnSave() {
  await api('vpnSave', { user: $('vpnUser').value.trim(), pass: $('vpnPass').value, region: $('vpnRegion').value, auto: $('vpnAuto').checked ? '1' : '0' });
  $('vpnPass').value = '';
}
async function open() {
  if (!code) code = $('code').value.trim();
  try { await groups(); panel(); $('login').classList.add('hide'); $('app').classList.remove('hide'); say(''); } catch (x) { if (x !== 0) say(${js(t("Couldn't reach the TV. Is the phone on the same Wi-Fi?"))}); code = ''; }
}
$('open').onclick = () => { code = $('code').value.trim(); open(); };
$('backup').onclick = async () => {
  const text = JSON.stringify(await api('backup'));
  const a = document.createElement('a'); a.href = URL.createObjectURL(new Blob([text], { type: 'application/json' })); a.download = 'tiviate-backup.json'; a.click();
};
$('addGuide').onclick = async () => {
  const url = $('guide').value.trim(); if (!url) return;
  const r = await api('addGuide', { url });
  say(r.ok ? ${js(t("Guide link added. It loads with the next guide update."))} : ${js(t("Only web links (http or https) can be added."))});
  if (r.ok) { $('guide').value = ''; panel(); }
};
$('vpnSave').onclick = async () => { await vpnSave(); say('VPN settings saved.'); panel(); };
$('addAddon').onclick = async () => {
  const link = $('addonLink').value.trim(); if (!link) return;
  say('Adding…');
  const r = await api('addonAdd', { link });
  say(r.ok ? 'Addon added on the TV.' : (r.message || 'Couldn\'t add that addon.'));
  if (r.ok) { $('addonLink').value = ''; panel(); }
};
$('p2p').onchange = async () => { await api('addonP2p', { on: $('p2p').checked ? '1' : '0' }); say($('p2p').checked ? 'P2P sources on.' : 'P2P sources off.'); };
$('vpnConnect').onclick = async () => {
  await vpnSave();
  const r = await api('vpnConnect');
  say(r.ok ? 'Connecting on the TV…' : (r.message || 'Couldn\'t connect.'));
  setTimeout(panel, 4000);
};
$('vpnDisconnect').onclick = async () => { await api('vpnDisconnect'); say('Disconnected.'); setTimeout(panel, 1500); };
$('vpnProfile').onchange = async () => { const r = await api('vpnUse', { id: $('vpnProfile').value }); say(r.ok ? 'VPN switched on the TV.' : (r.message || 'Couldn\'t switch.')); setTimeout(panel, 2500); };
$('wgAdd').onclick = async () => {
  const file = $('wgFile').files[0];
  if (!file) { say('Choose the .conf file first.'); return; }
  if (file.size > 256 * 1024) { say('That file is too big to be a WireGuard config.'); return; }
  const r = await api('vpnAddWg', { provider: $('wgProvider').value, name: $('wgName').value.trim(), config: await file.text() });
  say(r.ok ? 'Added on the TV and picked as the VPN in use.' : (r.message || 'The TV couldn\'t use that file.'));
  if (r.ok) { $('wgFile').value = ''; $('wgName').value = ''; panel(); }
};
$('wgRemove').onclick = async () => {
  if (!confirm('Remove the VPN in use from the TV?')) return;
  await api('vpnRemove', { id: $('vpnProfile').value }); say('Removed.'); panel();
};
$('updateGuide').onclick = async () => { await api('guideUpdate'); say(${js(t("Updating the guide on the TV…"))}); };
$('clearPics').onclick = async () => { await api('clearPictures'); say(${js(t("Picture cache cleared. Logos load again."))}); };
$('restorePick').onclick = () => $('restoreFile').click();
$('restoreFile').onchange = async e => {
  const file = e.target.files[0]; if (!file) return;
  if (!confirm(${js(t("This replaces everything on this TV with the backup. Go on?"))})) return;
  const r = await api('restore', { json: await file.text() });
  say(r.ok ? ${js(t("Restored. The playlists load again on the TV."))} : ${js(t("The TV couldn't take it. Try again."))});
};
if (code) open();
</script></body></html>"""
    }

    companion object {
        private const val JSON = "application/json"
        /** Big enough for an M3U with tens of thousands of channels. */
        private const val MAX_BODY = 40 * 1024 * 1024
        private const val MAX_WRONG = 5
        /** The first wait after [MAX_WRONG] wrong codes; it doubles each time, up to [MAX_LOCK_MS]. */
        private const val LOCK_MS = 30_000L
        private const val MAX_LOCK_MS = 15 * 60_000L
        private const val MAX_CONNECTIONS = 8

        fun parseForm(body: String): Map<String, String> = body.split('&').filter { it.isNotEmpty() }.associate { pair ->
            val i = pair.indexOf('=')
            val key = if (i < 0) pair else pair.substring(0, i)
            val value = if (i < 0) "" else pair.substring(i + 1)
            URLDecoder.decode(key, "UTF-8") to URLDecoder.decode(value, "UTF-8")
        }

        /** The TV's address on the home network (Wi-Fi or Ethernet). */
        fun localAddress(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .sortedBy { if (it.name.startsWith("wlan") || it.name.startsWith("eth")) 0 else 1 }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
        }.getOrNull()
    }
}
