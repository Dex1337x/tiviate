package app.vivate.desktop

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
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Vivate Desktop: "Easier with your phone", as on the TV: while Settings → Playlists shows it, the PC serves a page
 * on the home network. With the 4-digit code shown on the PC, the phone sends a playlist, an addon link or a
 * WireGuard file. Wrong codes lock it out for a while that doubles; posts from other web sites are refused.
 */
class PhoneLink(private val onReceive: (Map<String, String>) -> String?) {
    private val random = SecureRandom()
    @Volatile var code = newCode(); private set
    @Volatile var port = 0; private set
    @Volatile private var server: ServerSocket? = null
    private val wrong = AtomicInteger()
    private val lockouts = AtomicInteger()
    @Volatile private var lockedUntil = 0L
    private val slots = Semaphore(8)

    private fun newCode() = "%04d".format(random.nextInt(10_000))

    fun start(): Boolean {
        if (server != null) return true
        val ss = (8765..8775).firstNotNullOfOrNull { p -> runCatching { ServerSocket(p) }.getOrNull() } ?: return false
        server = ss; port = ss.localPort
        thread(name = "phone-link", isDaemon = true) {
            while (!ss.isClosed) {
                val s = runCatching { ss.accept() }.getOrNull() ?: break
                if (!slots.tryAcquire()) { runCatching { s.close() }; continue }
                thread(isDaemon = true) { try { runCatching { s.use { handle(it) } } } finally { slots.release() } }
            }
        }
        return true
    }

    fun stop() { runCatching { server?.close() }; server = null }

    fun address(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
    }.getOrNull()?.let { "http://$it:$port" }

    private fun handle(socket: Socket) {
        socket.soTimeout = 20_000
        val input = BufferedInputStream(socket.getInputStream())
        val out = socket.getOutputStream()
        val req = line(input)?.split(' ') ?: return
        val method = req.getOrNull(0).orEmpty()
        val path = req.getOrNull(1).orEmpty().substringBefore('?')
        var length = 0; var origin: String? = null; var host: String? = null
        while (true) {
            val l = line(input) ?: return
            if (l.isEmpty()) break
            val i = l.indexOf(':'); if (i <= 0) continue
            val n = l.substring(0, i).trim(); val v = l.substring(i + 1).trim()
            when { n.equals("Content-Length", true) -> length = v.toIntOrNull() ?: 0; n.equals("Origin", true) -> origin = v; n.equals("Host", true) -> host = v }
        }
        if (method == "GET" && path == "/") return respond(out, 200, "text/html; charset=utf-8", PAGE)
        if (method != "POST" || path != "/send") return respond(out, 404, "text/plain", "Not found")
        if (origin != null && origin != "http://$host") return respond(out, 403, JSON, """{"ok":false}""")
        if (length !in 0..MAX_BODY) return respond(out, 413, JSON, """{"ok":false}""")
        if (System.currentTimeMillis() < lockedUntil) return respond(out, 429, JSON, """{"ok":false}""")
        val body = ByteArray(length); var read = 0
        while (read < length) { val n = input.read(body, read, length - read); if (n < 0) break; read += n }
        val fields = String(body, 0, read, Charsets.UTF_8).split('&').filter { it.isNotEmpty() }.associate { p ->
            val i = p.indexOf('='); URLDecoder.decode(if (i < 0) p else p.substring(0, i), "UTF-8") to URLDecoder.decode(if (i < 0) "" else p.substring(i + 1), "UTF-8")
        }
        if (!MessageDigest.isEqual(fields["code"].orEmpty().trim().toByteArray(), code.toByteArray())) {
            if (wrong.incrementAndGet() >= 5) {
                wrong.set(0); code = newCode()
                val n = lockouts.incrementAndGet().coerceAtMost(6)
                lockedUntil = System.currentTimeMillis() + (30_000L shl (n - 1)).coerceAtMost(15 * 60_000L)
            }
            return respond(out, 403, JSON, """{"ok":false}""")
        }
        wrong.set(0); lockouts.set(0)
        val err = runCatching { onReceive(fields - "code") }.getOrElse { it.message ?: "failed" }
        respond(out, 200, JSON, if (err == null) """{"ok":true}""" else """{"ok":false,"message":${org.json.JSONObject.quote(err)}}""")
    }

    private fun line(input: InputStream): String? {
        val sb = StringBuilder()
        while (sb.length < 8192) { val c = input.read(); if (c < 0) return if (sb.isEmpty()) null else sb.toString(); if (c == '\n'.code) return sb.toString().trimEnd('\r'); sb.append(c.toChar()) }
        return null
    }

    private fun respond(out: OutputStream, status: Int, type: String, body: String) {
        val b = body.toByteArray(Charsets.UTF_8)
        out.write("HTTP/1.1 $status X\r\nContent-Type: $type\r\nContent-Length: ${b.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray()); out.write(b); out.flush()
    }

    companion object {
        private const val JSON = "application/json"
        private const val MAX_BODY = 40 * 1024 * 1024
        private val PAGE = """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Vivate</title>
<style>:root{color-scheme:dark}body{margin:0;font-family:system-ui,sans-serif;background:#0b1220;color:#eaf2ff}main{max-width:520px;margin:0 auto;padding:24px 16px}
label{display:block;color:#8da2c0;margin:14px 0 6px}input,select,textarea{width:100%;box-sizing:border-box;padding:12px;border-radius:10px;border:1px solid #2a3a52;background:#131c2e;color:#eaf2ff;font-size:16px}
button{margin-top:20px;width:100%;padding:14px;border:0;border-radius:12px;background:#2f80ff;color:#fff;font-size:17px;font-weight:600}.hide{display:none}</style></head><body><main>
<h1>Vivate</h1><p>Send something to Vivate on your PC.</p><form id="f">
<label>Code shown on the PC</label><input name="code" id="code" inputmode="numeric" maxlength="4">
<label>What</label><select name="type" id="type"><option value="xtream">Xtream Codes login</option><option value="m3u">M3U link</option><option value="addon">Addon link</option><option value="wireguard">WireGuard VPN file (.conf)</option></select>
<div id="xtream"><label>Server</label><input name="server" placeholder="http://provider.example:8080"><label>Username</label><input name="username"><label>Password</label><input name="password" type="password"></div>
<div id="m3u" class="hide"><label>Playlist link</label><input name="url" placeholder="http://…/playlist.m3u"></div>
<div id="addon" class="hide"><label>Addon link</label><input name="addon" placeholder="https://…/manifest.json"></div>
<div id="wireguard" class="hide"><label>Provider</label><input name="provider" placeholder="Surfshark"><label>.conf file</label><input type="file" id="conf" accept=".conf,text/plain"></div>
<label>Name (optional)</label><input name="name"><button>Send to the PC</button><p id="status"></p></form>
<script>const q=new URLSearchParams(location.search);if(q.get('code'))code.value=q.get('code');
type.onchange=()=>{for(const id of['xtream','m3u','addon','wireguard'])document.getElementById(id).classList.toggle('hide',id!==type.value)};
f.onsubmit=async e=>{e.preventDefault();const d=new URLSearchParams(new FormData(f));if(type.value==='wireguard'){const x=conf.files[0];if(!x){status.textContent='Choose the .conf file first.';return}d.set('config',await x.text())}
const r=await fetch('/send',{method:'POST',body:d});const j=await r.json().catch(()=>({}));
status.textContent=r.ok&&j.ok?'Sent. Look at your PC.':r.status===403?'Wrong code. Check the code on the PC.':r.status===429?'Too many wrong codes. Wait a minute, then use the new code on the PC.':(j.message||'The PC couldn\'t take it.')};</script></main></body></html>"""
    }
}
