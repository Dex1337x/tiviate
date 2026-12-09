package app.vivate.desktop

import com.sun.jna.NativeLibrary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import uk.co.caprica.vlcj.binding.support.runtime.RuntimeUtil
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import uk.co.caprica.vlcj.player.component.EmbeddedMediaPlayerComponent
import java.io.File

/** What the video is doing, for the spinner and error text. */
data class PlayState(val buffering: Boolean = false, val playing: Boolean = false, val error: String? = null)

/**
 * Playback through libVLC (the same engine as the Android app's VLC player). Windows builds carry libVLC with them;
 * on Linux the system VLC is used (install it with your package manager).
 */
object Player {
    private val _state = MutableStateFlow(PlayState())
    val state: StateFlow<PlayState> = _state

    /** Null when libVLC could not be found: the UI then explains what to install. */
    val component: EmbeddedMediaPlayerComponent? by lazy { create() }

    private fun create(): EmbeddedMediaPlayerComponent? = runCatching {
        val bundled = System.getProperty("compose.application.resources.dir")?.let { File(it, "vlc") }?.takeIf { it.isDirectory }
        if (bundled != null) NativeLibrary.addSearchPath(RuntimeUtil.getLibVlcLibraryName(), bundled.absolutePath)
        else NativeDiscovery().discover()
        EmbeddedMediaPlayerComponent().also { c ->
            c.mediaPlayer().events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
                override fun buffering(mediaPlayer: MediaPlayer, newCache: Float) {
                    _state.value = _state.value.copy(buffering = newCache < 100f, error = null)
                }
                override fun playing(mediaPlayer: MediaPlayer) { _state.value = PlayState(playing = true) }
                override fun stopped(mediaPlayer: MediaPlayer) { _state.value = PlayState() }
                override fun error(mediaPlayer: MediaPlayer) { _state.value = PlayState(error = "This channel didn't play") }
                override fun finished(mediaPlayer: MediaPlayer) { _state.value = PlayState(error = "The stream ended") }
            })
        }
    }.getOrNull()

    val available get() = component != null

    /** Position and length in ms of what plays (films and episodes), null before it is known. */
    fun position(): Pair<Long, Long>? {
        val s = component?.mediaPlayer()?.status() ?: return null
        val len = s.length()
        return if (len > 0) s.time() to len else null
    }

    fun seekBy(ms: Long) { component?.mediaPlayer()?.controls()?.skipTime(ms) }

    fun play(url: String, userAgent: String?, referrer: String?, cfg: Config, startMs: Long = 0) {
        val mp = component?.mediaPlayer() ?: return
        _state.value = PlayState(buffering = true)
        val options = buildList {
            add(":network-caching=${cfg.bufferMs}")
            add(":live-caching=${cfg.bufferMs}")
            add(":http-user-agent=${userAgent ?: Loader.UA}")
            referrer?.let { add(":http-referrer=$it") }
            add(if (cfg.hardwareDecoding) ":avcodec-hw=any" else ":avcodec-hw=none")
            if (cfg.deinterlace) { add(":deinterlace=-1"); add(":deinterlace-mode=yadif") }
            add(":http-reconnect")
            if (startMs > 0) add(":start-time=${startMs / 1000}")
        }
        mp.media().play(url, *options.toTypedArray())
    }

    /** Vivate: next sound track; its name. */
    fun cycleAudio(): String {
        val mp = component?.mediaPlayer() ?: return "No sound tracks"
        val tracks = mp.audio().trackDescriptions().filter { it.id() >= 0 }
        if (tracks.isEmpty()) return "One sound track"
        val i = tracks.indexOfFirst { it.id() == mp.audio().track() }
        val next = tracks[(i + 1).mod(tracks.size)]
        mp.audio().setTrack(next.id())
        return "Sound: " + next.description()
    }

    /** Next subtitles (or off); their name. */
    fun cycleSubtitles(): String {
        val mp = component?.mediaPlayer() ?: return "No subtitles"
        val tracks = mp.subpictures().trackDescriptions()
        if (tracks.size <= 1) return "No subtitles"
        val i = tracks.indexOfFirst { it.id() == mp.subpictures().track() }
        val next = tracks[(i + 1).mod(tracks.size)]
        mp.subpictures().setTrack(next.id())
        return if (next.id() < 0) "Subtitles off" else "Subtitles: " + next.description()
    }

    private val shapes = listOf(null to "Original", "16:9" to "16:9", "4:3" to "4:3", "21:9" to "21:9", "fill" to "Fill the screen")
    private var shape = 0
    /** Next picture shape: original, 16:9, 4:3, 21:9, fill. */
    fun cycleShape(): String {
        val mp = component?.mediaPlayer() ?: return ""
        shape = (shape + 1) % shapes.size
        val (ratio, label) = shapes[shape]
        when (ratio) {
            null -> { mp.video().setAspectRatio(null); mp.video().setScale(0f) }
            "fill" -> { mp.video().setAspectRatio(null); mp.video().setCropGeometry(null); mp.video().setScale(0f) ; mp.video().setAspectRatio(component!!.width.toString() + ":" + component!!.height.toString()) }
            else -> mp.video().setAspectRatio(ratio)
        }
        return "Picture: $label"
    }

    fun stop() { component?.mediaPlayer()?.controls()?.stop() }

    fun togglePause() { component?.mediaPlayer()?.controls()?.pause() }

    fun toggleMute() { component?.mediaPlayer()?.audio()?.mute() }

    fun setVolume(v: Int) { component?.mediaPlayer()?.audio()?.setVolume(v.coerceIn(0, 200)) }

    fun release() { runCatching { component?.release() } }
}
