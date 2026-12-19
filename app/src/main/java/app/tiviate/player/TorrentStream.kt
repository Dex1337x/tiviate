package app.tiviate.player

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import java.io.OutputStream
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Vivate: P2P (torrent) sources from addons, played while they download. The chosen file is fetched in order (the
 * pieces just ahead of the player first) and handed to the player through a small web server on this device, so any
 * of the players can play it. Off unless the viewer turns P2P on in Settings → Addons. One torrent at a time; its
 * files go to the app's cache and are removed when the next one starts or the app's cache is cleared.
 */
object TorrentStream {
    private var session: SessionManager? = null
    private var handle: TorrentHandle? = null
    private var server: ServerSocket? = null
    @Volatile private var info: TorrentInfo? = null
    @Volatile private var fileIndex = 0
    private var dir: File? = null
    /** Where the player is reading: the download stays at most [AHEAD] beyond it, so a film never fills the phone. */
    @Volatile private var readPos = 0L
    private const val AHEAD = 1_500L * 1024 * 1024
    private const val RESUME_AT = 700L * 1024 * 1024
    private const val KEEP_FREE = 2_000L * 1024 * 1024

    private val TRACKERS = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.demonii.com:1337/announce",
        "udp://tracker.openbittorrent.com:6969/announce",
        "udp://exodus.desync.com:6969/announce",
        "udp://open.stealth.si:80/announce",
    )

    private fun session(): SessionManager = session ?: SessionManager(false).also { it.start(); session = it }

    /** Starts [infoHash] and returns the local link to play; throws with a readable message when no peers are found. */
    suspend fun open(context: Context, infoHash: String, fileIdx: Int?, trackers: List<String>): String = withContext(Dispatchers.IO) {
        stop()
        val s = session()
        // Vivate: a folder of its own per film. The stop() just above deletes the last one a moment later; with one
        // shared folder that deleted the new film's download too, so every P2P film after the first failed.
        val cache = File(context.cacheDir, "p2p/${infoHash.take(16)}-${System.currentTimeMillis()}").apply { mkdirs() }
        dir = cache
        val magnet = "magnet:?xt=urn:btih:$infoHash" + (trackers + TRACKERS).distinct().joinToString("") { "&tr=" + java.net.URLEncoder.encode(it, "UTF-8") }
        val data = s.fetchMagnet(magnet, 45, cache) ?: error("No one is sharing this source right now")
        val ti = TorrentInfo(data)
        val files = ti.files()
        // The addon names the file; otherwise the biggest one is the video.
        val idx = fileIdx?.takeIf { it in 0 until files.numFiles() } ?: (0 until files.numFiles()).maxBy { files.fileSize(it) }
        val priorities = Array(files.numFiles()) { if (it == idx) Priority.DEFAULT else Priority.IGNORE }
        s.download(ti, cache, null, priorities, null, TorrentFlags.SEQUENTIAL_DOWNLOAD)
        val h = s.find(ti.infoHash()) ?: error("The torrent didn't start")
        h.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
        runCatching { h.unsetFlags(TorrentFlags.AUTO_MANAGED) }
        handle = h
        readPos = 0L
        thread(name = "VivateP2PLimit", isDaemon = true) {
            var paused = false
            while (handle === h) {
                runCatching {
                    val ahead = h.status().totalDone() - readPos
                    val full = cache.usableSpace < KEEP_FREE
                    // The player is waiting on data (it jumped back or ahead): never hold that up.
                    val waiting = !h.havePiece(ti.mapFile(idx, readPos.coerceIn(0L, files.fileSize(idx) - 1), 1).piece())
                    if (!paused && !waiting && (ahead > AHEAD || full)) { h.pause(); paused = true }
                    else if (paused && (waiting || (ahead < RESUME_AT && !full))) { h.resume(); paused = false }
                }
                Thread.sleep(3_000)
            }
        }
        info = ti
        fileIndex = idx
        val path = File(cache, files.filePath(idx))
        val size = files.fileSize(idx)
        val name = files.fileName(idx)
        val sock = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        server = sock
        thread(name = "VivateP2P", isDaemon = true) {
            while (!sock.isClosed) {
                val c = runCatching { sock.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { serve(c, path, size) }; runCatching { c.close() } }
            }
        }
        "http://127.0.0.1:${sock.localPort}/" + java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")
    }

    /** A magnet link for one file of a source. Kept as a download's address, with the file index riding along. */
    fun magnetFor(infoHash: String, fileIdx: Int?, trackers: List<String>): String =
        "magnet:?xt=urn:btih:$infoHash" + (trackers + TRACKERS).distinct().joinToString("") { "&tr=" + java.net.URLEncoder.encode(it, "UTF-8") } +
            (fileIdx?.let { "&vivateidx=$it" } ?: "")

    /**
     * Saves one file of a torrent (from [magnetFor]) through [open], with its own torrent so playing another source
     * doesn't stop it. Runs until the file is complete or the worker is cancelled; the temporary data is removed after.
     */
    suspend fun download(magnet: String, cacheRoot: File, onProgress: (Long) -> Unit, open: (String) -> OutputStream): Long = withContext(Dispatchers.IO) {
        val s = session()
        val wanted = Regex("[?&]vivateidx=(\\d+)").find(magnet)?.groupValues?.get(1)?.toIntOrNull()
        val hash = Regex("btih:([0-9a-fA-F]+)").find(magnet)?.groupValues?.get(1) ?: error("Not a torrent link")
        val cache = File(cacheRoot, "p2p-dl-${hash.take(16)}-${System.currentTimeMillis()}").apply { mkdirs() }
        var added: TorrentHandle? = null
        try {
            val data = s.fetchMagnet(magnet, 60, cache) ?: error("No one is sharing this source right now")
            val ti = TorrentInfo(data)
            val files = ti.files()
            val idx = wanted?.takeIf { it in 0 until files.numFiles() } ?: (0 until files.numFiles()).maxBy { files.fileSize(it) }
            val priorities = Array(files.numFiles()) { if (it == idx) Priority.DEFAULT else Priority.IGNORE }
            s.download(ti, cache, null, priorities, null, TorrentFlags.SEQUENTIAL_DOWNLOAD)
            val h = s.find(ti.infoHash()) ?: error("The torrent didn't start")
            added = h
            val size = files.fileSize(idx)
            while (h.status().progress() < 1f) {
                onProgress((h.status().progress() * size).toLong())
                delay(2_000)
            }
            onProgress(size)
            val src = File(cache, files.filePath(idx))
            val ext = files.fileName(idx).substringAfterLast('.', "mp4")
            open(ext).use { out -> src.inputStream().use { it.copyTo(out, 256 * 1024) } }
            size
        } finally {
            added?.let { runCatching { s.remove(it) } }
            runCatching { cache.deleteRecursively() }
        }
    }

    /** Download state for the screen: (percent of the file, download speed in kB/s, peers). */
    fun progress(): Triple<Int, Int, Int>? {
        val h = handle ?: return null
        return runCatching {
            val st = h.status()
            Triple((st.progress() * 100).toInt(), st.downloadRate() / 1024, st.numPeers())
        }.getOrNull()
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
        val h = handle
        handle = null
        info = null
        if (h != null) runCatching { session?.remove(h) }
        dir?.let { d -> thread(isDaemon = true) { Thread.sleep(2_000); d.deleteRecursively() } }
    }

    /** Waits until the pieces holding bytes [from, from+len) are downloaded, asking for them first. */
    private fun waitFor(from: Long, len: Long): Boolean {
        val ti = info ?: return false
        val h = handle ?: return false
        val first = ti.mapFile(fileIndex, from, 1).piece()
        val last = ti.mapFile(fileIndex, (from + len - 1).coerceAtLeast(from), 1).piece()
        for (p in first..last) {
            if (h.havePiece(p)) continue
            runCatching { h.resume() } // paused for being far ahead, but the player jumped here
            // The next few pieces get deadlines, nearest first, so the player never waits on far-off data.
            for (k in 0 until 8) runCatching { h.setPieceDeadline(p + k, 300 + k * 200) }
            var waited = 0
            while (!h.havePiece(p)) {
                if (handle !== h || waited > 120_000) return false
                Thread.sleep(100); waited += 100
            }
        }
        return true
    }

    private fun serve(c: Socket, path: File, size: Long) {
        val input = c.getInputStream().bufferedReader()
        val request = input.readLine() ?: return
        var rangeStart = 0L
        var rangeEnd = size - 1
        var ranged = false
        while (true) {
            val line = input.readLine() ?: break
            if (line.isEmpty()) break
            if (line.startsWith("Range:", ignoreCase = true)) {
                val spec = line.substringAfter("bytes=").trim()
                ranged = true
                rangeStart = spec.substringBefore('-').toLongOrNull() ?: 0L
                spec.substringAfter('-').toLongOrNull()?.let { rangeEnd = it.coerceAtMost(size - 1) }
            }
        }
        val out = c.getOutputStream().buffered(256 * 1024)
        val head = request.startsWith("HEAD")
        val length = rangeEnd - rangeStart + 1
        val type = when (path.extension.lowercase()) { "mkv" -> "video/x-matroska"; "mp4", "m4v" -> "video/mp4"; "avi" -> "video/x-msvideo"; "ts" -> "video/mp2t"; else -> "application/octet-stream" }
        val status = if (ranged) "206 Partial Content" else "200 OK"
        out.write(
            ("HTTP/1.1 $status\r\nContent-Type: $type\r\nAccept-Ranges: bytes\r\nContent-Length: $length\r\n" +
                (if (ranged) "Content-Range: bytes $rangeStart-$rangeEnd/$size\r\n" else "") + "Connection: close\r\n\r\n").toByteArray(),
        )
        if (head) { out.flush(); return }
        val chunk = 512 * 1024L
        val buf = ByteArray(chunk.toInt())
        var pos = rangeStart
        while (pos <= rangeEnd) {
            val n = minOf(chunk, rangeEnd - pos + 1)
            readPos = pos
            if (!waitFor(pos, n)) break
            // The file may not exist on disk until its first piece is written.
            var tries = 0
            while (!path.exists() && tries++ < 50) Thread.sleep(100)
            RandomAccessFile(path, "r").use { f ->
                f.seek(pos)
                f.readFully(buf, 0, n.toInt())
            }
            out.write(buf, 0, n.toInt())
            pos += n
        }
        out.flush()
    }
}
