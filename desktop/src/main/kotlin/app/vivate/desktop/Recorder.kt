package app.vivate.desktop

import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.player.base.MediaPlayer
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Timer
import kotlin.concurrent.schedule

/**
 * Vivate Desktop: recordings. A second, hidden libVLC player copies the channel's stream to a .ts file in
 * Videos/Vivate (or the home folder) from the programme's start to its end, while you watch anything else.
 */
object Recorder {
    data class Job(val id: String, val title: String, val channel: String, val file: File, val endMs: Long)

    private val factory by lazy { runCatching { Player.component; MediaPlayerFactory("--no-video-title-show") }.getOrNull() }
    private val running = HashMap<String, Pair<Job, MediaPlayer>>()
    private val timer = Timer("recordings", true)

    val folder: File get() {
        val videos = File(System.getProperty("user.home"), "Videos")
        return File(if (videos.isDirectory) videos else File(System.getProperty("user.home")), "Vivate").apply { mkdirs() }
    }

    fun active(): List<Job> = synchronized(running) { running.values.map { it.first } }

    /** Records [c] from [startMs] (now if past) to [endMs]; the file's name, or an error. */
    fun schedule(c: Channel, title: String, startMs: Long, endMs: Long, cfg: Config): String {
        val f = factory ?: return "Recording needs VLC (libVLC)"
        val safe = (title.ifBlank { c.name }).replace(Regex("[^A-Za-z0-9 ._-]"), "").trim().take(60).ifBlank { "Recording" }
        val file = File(folder, "$safe ${SimpleDateFormat("yyyy-MM-dd HHmm").format(Date(maxOf(startMs, System.currentTimeMillis())))}.ts")
        val job = Job(file.name, title, c.name, file, endMs)
        val begin = {
            val mp = f.mediaPlayers().newMediaPlayer()
            synchronized(running) { running[job.id] = job to mp }
            val dst = file.absolutePath.replace("\\", "/")
            mp.media().play(c.url, ":sout=#std{access=file,mux=ts,dst=\"$dst\"}", ":sout-keep", ":http-user-agent=${c.userAgent ?: Loader.UA}", ":network-caching=${cfg.bufferMs}", ":http-reconnect")
            timer.schedule((endMs - System.currentTimeMillis()).coerceAtLeast(1_000L)) { stop(job.id) }
        }
        val wait = startMs - System.currentTimeMillis()
        if (wait > 0) timer.schedule(wait) { begin() } else begin()
        return file.name
    }

    fun stop(id: String) {
        val (_, mp) = synchronized(running) { running.remove(id) } ?: return
        runCatching { mp.controls().stop(); mp.release() }
    }

    fun stopAll() { active().forEach { stop(it.id) } }
}
