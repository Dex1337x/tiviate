package app.tiviate.player

import android.content.Context
import android.net.Uri
import android.view.SurfaceView
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IVLCVout

/**
 * Tiviate Mod: VLC as a second built-in player (Settings → Playback → "Use the VLC player"), as Televizo offers.
 * VLC has its own network reader, demuxer, clock and hardware decoding, so a stream or box the Media3 player
 * struggles with often plays fine here. [Media3Engine] keeps doing everything around it (reconnects, other
 * playlists, the error card); this class only plays one link on the video layer's surface.
 */
class VlcPlayback(context: Context, private val events: Events) {
    interface Events {
        fun onPlaying()
        fun onBuffering(buffering: Boolean)
        fun onPausedOrStopped()
        fun onEnded()
        fun onError()
        fun onVideoSize(width: Int, height: Int)
    }

    private val libVlc = LibVLC(
        context.applicationContext,
        arrayListOf(
            // Vivate: films often carry 5.1 sound that this box's AudioTrack takes but never plays (0 frames out).
            // OpenSL ES plays stereo, so VLC mixes 5.1/7.1 down itself and the sound comes through.
            // Settings → Playback → Player → VLC sound output switches back (takes effect when Vivate restarts).
            *(if (context.getSharedPreferences("player_engine_memory", Context.MODE_PRIVATE).getBoolean("vlc_stereo_out", true))
                arrayOf("--aout=opensles", "--audio-resampler=soxr") else arrayOf()),
            "--http-reconnect",
            "--network-caching=1500",
            "--live-caching=1500",
            "--audio-time-stretch",
            "--avcodec-skiploopfilter=1", // cheaper software decoding of HD H.264 on small boxes
            "--no-sub-autodetect-file",
            "-v",
        ),
    )
    private val mp = MediaPlayer(libVlc)
    private var surface: SurfaceView? = null
    private var layoutListener: android.view.View.OnLayoutChangeListener? = null
    private var started = false

    init {
        mp.setEventListener { e ->
            when (e.type) {
                MediaPlayer.Event.Playing -> { events.onPlaying(); reportSize() }
                // Vivate: the picture's size is known once VLC shows it (and again if the stream changes it).
                MediaPlayer.Event.Vout, MediaPlayer.Event.ESSelected -> reportSize()
                MediaPlayer.Event.Buffering -> events.onBuffering(e.buffering < 100f)
                MediaPlayer.Event.Paused, MediaPlayer.Event.Stopped -> if (started) events.onPausedOrStopped()
                MediaPlayer.Event.EndReached -> if (started) events.onEnded()
                MediaPlayer.Event.EncounteredError -> if (started) events.onError()
            }
        }
    }

    /**
     * Only VLC's "android-display" output calls this, and it isn't used here (it needs a subtitles surface too):
     * VLC draws with OpenGL, so the picture's size comes from [reportSize]. Kept in case a box uses it anyway.
     */
    private val videoLayout = IVLCVout.OnNewVideoLayoutListener { _, width, height, visibleWidth, visibleHeight, _, _ ->
        // The pixel shape it reports can be the forced one from [fillWindow]; the stream's own comes from the track.
        if ((if (visibleWidth > 0) visibleWidth else width) > 0 && (if (visibleHeight > 0) visibleHeight else height) > 0) reportSize()
    }

    private var reportedW = 0
    private var reportedH = 0

    /** Vivate: asked each second until this stream's picture size is known (some streams say it late). */
    fun refreshSizeIfUnknown() { if (reportedW == 0 && mp.isPlaying) reportSize() }

    /**
     * Vivate: the picture's shape, from the stream (anamorphic SD, 576i 16:9, states a pixel shape: the real width
     * follows it). Vivate places and sizes the picture from this, as with the other players. Streams that don't
     * say (some HLS) leave it unknown: the picture then fills its place.
     */
    private fun reportSize() {
        val v = runCatching { mp.currentVideoTrack }.getOrNull() ?: return
        if (v.width <= 0 || v.height <= 0) return
        val shown = if (v.sarNum > 0 && v.sarDen > 0 && v.sarNum != v.sarDen) Math.round(v.width.toDouble() * v.sarNum / v.sarDen).toInt() else v.width
        if (shown == reportedW && v.height == reportedH) return
        reportedW = shown
        reportedH = v.height
        events.onVideoSize(shown, v.height)
    }

    private var windowW = 0
    private var windowH = 0

    /**
     * Vivate: true = VLC stretches the picture over its whole window, like the other players, and Vivate shapes it.
     * VLC otherwise keeps the picture's shape inside the full-screen surface itself, and Vivate then fitted that whole
     * surface into the picture's place: on a phone held upright the picture was squashed into a thin strip (shaped
     * twice), and "Fill screen" did nothing. False where VLC's own fitting is already right (full screen, the TV
     * guide): its subtitles then keep their shape.
     */
    var fillWindow = true
        set(value) {
            if (field == value) return
            field = value
            applyShape()
        }

    private fun setWindow(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        mp.vlcVout.setWindowSize(width, height)
        if (width == windowW && height == windowH) return
        windowW = width
        windowH = height
        applyShape()
    }

    private fun applyShape() {
        runCatching {
            if (fillWindow && windowW > 0 && windowH > 0) mp.setAspectRatio("$windowW:$windowH") else mp.setAspectRatio(null)
            mp.setScale(0f)
        }
    }

    /** Puts VLC's picture on [view] (the video layer's surface, which never changes size). */
    fun attach(view: SurfaceView) {
        if (surface === view && mp.vlcVout.areViewsAttached()) return
        detach()
        surface = view
        val vout = mp.vlcVout
        vout.setVideoView(view)
        vout.attachViews(videoLayout)
        setWindow(view.width, view.height)
        val l = android.view.View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> setWindow(v.width, v.height) }
        view.addOnLayoutChangeListener(l)
        layoutListener = l
    }

    /** Vivate: the surface was destroyed and made again (app back from the background): attach to the new one. */
    fun reattach(view: SurfaceView) {
        detach()
        attach(view)
    }

    fun detach() {
        val view = surface ?: return
        layoutListener?.let { view.removeOnLayoutChangeListener(it) }
        layoutListener = null
        surface = null
        runCatching { mp.vlcVout.detachViews() }
    }

    /** Plays [url] from [startAtMs] (0 = the start, or the live edge). */
    fun play(url: String, userAgent: String, headers: Map<String, String>, startAtMs: Long, hardware: Boolean = true) {
        started = true
        reportedW = 0
        reportedH = 0
        val uri = when {
            url.startsWith("/") -> Uri.fromFile(java.io.File(url))
            url.startsWith("file:") -> Uri.fromFile(java.io.File(java.net.URI(url))) // Rewind live TV's own list
            else -> Uri.parse(url)
        }
        val media = Media(libVlc, uri)
        // Vivate: software decoding when the viewer turns hardware decoding off for this kind of source.
        media.setHWDecoderEnabled(hardware, false)
        media.addOption(":http-user-agent=$userAgent")
        headers.entries.firstOrNull { it.key.equals("Referer", ignoreCase = true) }?.let { media.addOption(":http-referrer=${it.value}") }
        if (startAtMs > 0) media.addOption(":start-time=${startAtMs / 1000.0}")
        // Owner's report #2444 (TeenNick, HE-AAC 24 kHz): VLC chased the stream's clock, flooded
        // "could not convert timestamp", called the audio "way too early" and played silence. Pacing by the
        // box's own clock with more room for an uneven provider keeps the sound.
        media.addOption(":clock-jitter=0")
        media.addOption(":clock-synchro=0")
        media.addOption(":network-caching=3000")
        mp.setMedia(media)
        media.release()
        mp.play()
    }

    fun pause() = mp.pause()
    /** 0..100. */
    fun setVolume(percent: Int) { mp.setVolume(percent.coerceIn(0, 100)) }
    fun resume() = mp.play()

    fun stop() {
        started = false
        runCatching { mp.stop() }
    }

    fun release() {
        stop()
        detach()
        runCatching { mp.setEventListener(null) }
        runCatching { mp.release() }
        runCatching { libVlc.release() }
    }

    val isPlaying: Boolean get() = mp.isPlaying
    val positionMs: Long get() = mp.time
    val lengthMs: Long get() = mp.length
    val seekable: Boolean get() = mp.isSeekable
    fun seekTo(ms: Long) { mp.setTime(ms) }
    var rate: Float
        get() = mp.rate
        set(value) { mp.setRate(value) }

    /** A film: a fixed length that can be moved through (live streams report none). */
    val isFilm: Boolean get() = mp.length > 0 && mp.isSeekable

    // Tracks: VLC numbers them itself; the option's trackIndex is VLC's id. Subtitles "off" is id -1.
    fun audioTracks(): List<TrackOption> = tracks(mp.audioTracks, mp.audioTrack)
    fun textTracks(): List<TrackOption> = tracks(mp.spuTracks, mp.spuTrack).filter { it.trackIndex >= 0 }
    fun videoTracks(): List<TrackOption> = tracks(mp.videoTracks, mp.videoTrack).filter { it.trackIndex >= 0 }
    fun selectAudio(id: Int) { mp.setAudioTrack(id) }
    fun selectText(id: Int?) { mp.setSpuTrack(id ?: -1) }
    fun selectVideo(id: Int?) { if (id != null) mp.setVideoTrack(id) }

    private fun tracks(list: Array<MediaPlayer.TrackDescription>?, selected: Int): List<TrackOption> =
        list.orEmpty().map { TrackOption(0, it.id, it.name ?: "Track ${it.id}", it.id == selected) }

    /** What the Stats overlay can show for VLC. */
    fun stats(): PlaybackStats {
        val video = mp.currentVideoTrack
        return PlaybackStats(
            videoCodec = video?.codec?.takeIf { it.isNotBlank() }?.uppercase(java.util.Locale.ROOT),
            width = video?.width ?: 0,
            height = video?.height ?: 0,
            frameRate = video?.let { if (it.frameRateDen > 0) it.frameRateNum.toFloat() / it.frameRateDen else null },
            videoBitrate = video?.bitrate?.takeIf { it > 0 },
        )
    }
}
