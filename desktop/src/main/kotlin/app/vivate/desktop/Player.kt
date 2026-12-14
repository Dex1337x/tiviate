package app.vivate.desktop

import com.sun.jna.NativeLibrary
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import uk.co.caprica.vlcj.binding.support.runtime.RuntimeUtil
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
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

    /** libVLC, found once: bundled with the Windows build, the system VLC on Linux. Null when it isn't there. */
    val factory: uk.co.caprica.vlcj.factory.MediaPlayerFactory? by lazy {
        runCatching {
            val bundled = System.getProperty("compose.application.resources.dir")?.let { File(it, "vlc") }?.takeIf { it.isDirectory }
            if (bundled != null) NativeLibrary.addSearchPath(RuntimeUtil.getLibVlcLibraryName(), bundled.absolutePath)
            else NativeDiscovery().discover()
            uk.co.caprica.vlcj.factory.MediaPlayerFactory("--no-video-title-show")
        }.getOrNull()
    }

    /** Null when libVLC could not be found: the UI then explains what to install. Frames are drawn by Vivate. */
    val component: FramePlayer? by lazy { create().also { ready = true } }

    /** True once libVLC has started (it starts in the background, so the window opens straight away). */
    var ready by androidx.compose.runtime.mutableStateOf(false)
        private set

    private fun create(): FramePlayer? = runCatching {
        FramePlayer(factory ?: return@runCatching null).also { c ->
            c.mediaPlayer.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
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
        val s = component?.mediaPlayer?.status() ?: return null
        val len = s.length()
        return if (len > 0) s.time() to len else null
    }

    fun seekBy(ms: Long) { component?.mediaPlayer?.controls()?.skipTime(ms) }

    fun play(url: String, userAgent: String?, referrer: String?, cfg: Config, startMs: Long = 0) {
        val mp = component?.mediaPlayer ?: return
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
            // Vivate: preferred sound and subtitle languages (Settings → Playback).
            cfg.audioLanguage.takeIf { it.isNotBlank() }?.let { add(":audio-language=$it") }
            if (cfg.subtitlesOn) add(":sub-language=" + cfg.subtitleLanguage.ifBlank { "any" })
        }
        mp.media().play(url, *options.toTypedArray())
    }

    /** Vivate: next sound track; its name. */
    fun cycleAudio(): String {
        val mp = component?.mediaPlayer ?: return "No sound tracks"
        val tracks = mp.audio().trackDescriptions().filter { it.id() >= 0 }
        if (tracks.isEmpty()) return "One sound track"
        val i = tracks.indexOfFirst { it.id() == mp.audio().track() }
        val next = tracks[(i + 1).mod(tracks.size)]
        mp.audio().setTrack(next.id())
        return "Sound: " + next.description()
    }

    /** Next subtitles (or off); their name. */
    fun cycleSubtitles(): String {
        val mp = component?.mediaPlayer ?: return "No subtitles"
        val tracks = mp.subpictures().trackDescriptions()
        if (tracks.size <= 1) return "No subtitles"
        val i = tracks.indexOfFirst { it.id() == mp.subpictures().track() }
        val next = tracks[(i + 1).mod(tracks.size)]
        mp.subpictures().setTrack(next.id())
        return if (next.id() < 0) "Subtitles off" else "Subtitles: " + next.description()
    }

    private val shapes = listOf(null to "Original", 16f / 9f to "16:9", 4f / 3f to "4:3", 21f / 9f to "21:9", -1f to "Fill the screen")
    private var shape = 0
    /** The picture's drawn shape (null = its own; -1 = fill the space). */
    var ratio by androidx.compose.runtime.mutableStateOf<Float?>(null); private set
    /** Next picture shape: original, 16:9, 4:3, 21:9, fill. */
    fun cycleShape(): String {
        shape = (shape + 1) % shapes.size
        ratio = shapes[shape].first
        return "Picture: " + shapes[shape].second
    }

    fun stop() { component?.mediaPlayer?.controls()?.stop() }

    fun togglePause() { component?.mediaPlayer?.controls()?.pause() }

    fun toggleMute() { component?.mediaPlayer?.audio()?.mute() }

    fun setVolume(v: Int) { component?.mediaPlayer?.audio()?.setVolume(v.coerceIn(0, 200)) }

    fun release() { runCatching { component?.release() } }
}
