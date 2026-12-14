package app.tiviate.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import app.tiviate.data.AppSettings
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient

/**
 * Media3 ExoPlayer tuned for live IPTV on TV boxes: hardware decoding with fallback, fast start,
 * live speed pinned at 1.0×, automatic reconnect with backoff and a stall watchdog.
 * Must be used from the main thread.
 */
@OptIn(UnstableApi::class)
class Media3Engine(
    private val context: Context,
    private val http: OkHttpClient,
    private var settings: AppSettings,

    private val watchdog: StallWatchdog = StallWatchdog(),
) : PlaybackEngine {

    private data class Request(
        val url: String,
        val headers: Map<String, String>,
        val userAgent: String,
        val channelKey: String,
        val forcedMime: String? = null,
        /** The other format (.ts <-> .m3u8) was already tried for this channel. */
        val triedOtherFormat: Boolean = false,
        /** The channel's own link from the playlist (url may be the other format, after a fallback). */
        val originalUrl: String = url,
        /** The stream has played at least once: later errors reconnect to the same link, no format guessing. */
        val played: Boolean = false,
        /** Decided when it first plays: a film (fixed length), not live. A live list that later ends stays live. */
        val film: Boolean = false,
        /** Resume point of a film, used for the first connection only. */
        val startAtMs: Long = 0,
        val drm: DrmSpec? = null,
        /** The stream type the playlist states (e.g. DASH for a link without ".mpd"). */
        val manifestMime: String? = null,
        /** Links still to try while nothing has played yet. */
        val alternatives: List<String> = emptyList(),
        val subtitle: ExternalSubtitle? = null,
    )

    /** Channels that only played in the other format: later tunes go straight to it (this run of the app). */
    private val workingUrl = HashMap<String, String>()

    private val main = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(PlaybackState())
    override val state: StateFlow<PlaybackState> = _state

    private var request: Request? = null

    /** Sound against picture, µs (+ = sound later); read by the audio sink on the playback thread. */
    @Volatile private var audioOffsetUs: Long = settings.audioOffsetMs * 1_000L
    private var surroundChecked = false
    private var subtitlesChecked = false
    /** Rewind live TV (Settings → Playback): the buffer on the device, and which link it holds (or couldn't). */
    private var liveBuffer: LiveBuffer? = null
    private var bufferedLink: String? = null
    private var bufferedLocal: String? = null
    private var unbufferable: String? = null
    private val bufferScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)

    /**
     * Tiviate Mod: the built-in player. Hardware decoding uses a plain Media3 player ([buildHardwarePlayer]); a
     * watchdog restarts a channel whose picture stops while the sound goes on, and a channel that freezes twice
     * plays with software decoding from then on (for this session).
     */
    private var softwareNow = false
    private val softwareLinks = HashSet<String>()
    /** Tiviate Mod: VLC plays instead of Media3 (Settings → Playback → "Use the VLC player"). */
    private var vlc: VlcPlayback? = null
    /** Tiviate Mod: which player holds the stream and the surface now. */
    private enum class Out { MEDIA3, VLC, LITE }
    private var out = Out.MEDIA3
        set(value) {
            field = value
            if (_state.value.playerLetterboxes != (value == Out.VLC)) _state.update { it.copy(playerLetterboxes = value == Out.VLC) }
        }
    private val vlcNow: Boolean get() = out == Out.VLC
    private val liteNow: Boolean get() = out == Out.LITE
    /** Tiviate Lite, Tiviate's own live-TV player, and the links it couldn't play (another player takes those). */
    private var lite: app.tiviate.player.lite.LitePlayer? = null
    private val liteUnsupported = HashSet<String>()
    private var liteRendered = -1L
    /** Tiviate Mod: the players' own volume (0..1 gain, from Settings' percent on a loudness curve). */
    @Volatile private var volumeGain = gainOf(settings.playerVolume)

    private fun gainOf(percent: Int): Float { val p = percent.coerceIn(0, 100) / 100f; return p * p }

    /** Tiviate Mod: sets the players' own volume ([percent] 0..100) on whichever plays now and those to come. */
    fun setPlayerVolume(percent: Int) {
        volumeGain = gainOf(percent)
        applyVolume()
    }

    private fun applyVolume() {
        val g = volumeGain
        player.volume = g
        vlc?.setVolume(Math.round(g * 100))
        lite?.setVolume(g)
    }
    private var liteStillSince = 0L
    /** VLC couldn't start on this device (its native code is missing): Media3 plays. */
    private var vlcBroken = false
    /** A VLC failure is remembered per link so the next attempt uses Media3. */
    private val vlcUnsupported = HashSet<String>()
    /** Remembers the last player that actually started each channel, across app launches. */
    private val engineMemory = context.getSharedPreferences("player_engine_memory", Context.MODE_PRIVATE)
    init { PlayerKinds.migrate(engineMemory) }
    private fun rememberSuccessfulEngine() {
        val key = request?.channelKey ?: return
        if (engineMemory.getString(key, null) != out.name) engineMemory.edit().putString(key, out.name).apply()
    }
    private var freezes = 0
    private var lastRendered = -1
    private var renderedAtMs = 0L

    /** Reddit (Mi Box S): MPEG-TS streams don't state their frame rate, so "Match refresh rate" measures it. */
    private val frameRateMeter = FrameRateMeter()

    /** "Select surround audio track by default": once per channel, switch to a 5.1/7.1 track if there is one. */
    private fun preferSurround(tracks: Tracks) {
        val groups = tracks.groups
        if (groups.none { it.type == C.TRACK_TYPE_AUDIO }) return
        surroundChecked = true
        val current = tracks.selectedFormat(C.TRACK_TYPE_AUDIO)
        if ((current?.channelCount ?: 0) >= 6) return
        for (group in groups) {
            if (group.type != C.TRACK_TYPE_AUDIO) continue
            for (i in 0 until group.length) {
                val f = group.getTrackFormat(i)
                if (group.isTrackSupported(i) && f.channelCount >= 6 && (current?.language == null || f.language == current.language)) {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i)).build()
                    return
                }
            }
        }
    }

    /** English channels: once per channel, show an English (or unlabelled) subtitle track if the stream has one. */
    private fun englishChannelSubtitles(tracks: Tracks) {
        val audio = tracks.selectedFormat(C.TRACK_TYPE_AUDIO) ?: return
        subtitlesChecked = true
        if (!autoSubtitles(audio.language, settings.englishSubtitles, settings.subtitlesForAll)) return
        // Closed captions only when chosen: they would otherwise cover every US channel that carries them.
        val texts = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
            .flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) && !isClosedCaptions(g.getTrackFormat(it)) }.map { g to it } }
        val pick = pickSubtitle(texts.map { (g, i) -> g.getTrackFormat(i).language }) ?: return
        val (group, index) = texts[pick]
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index)).build()
    }

    /** Called when a stream ends; returning true means the caller takes over (no reconnect). */
    var onEnded: (() -> Boolean)? = null

    /** The stream failed for good; true = the caller takes over and calls [showIssue] if nothing else plays. */
    var onGiveUp: ((PlaybackIssue, String?) -> Boolean)? = null

    /** The caller is finding another link: the spinner stays although the player is idle. */
    private var handingOver = false

    /** The link the next (re)connection will use. */
    val currentUrl: String? get() = request?.url

    /** How many times a stream connection was (re)opened; lets tests prove the guide never re-tunes. */
    var startCount: Int = 0
        private set
    private var pausedAtMs: Long? = null
    private var boundView: VideoLayerView? = null
    /** Tiviate Mod: the video decoder in use (for freeze reports). */
    private var videoDecoder: String? = null

    private val retryRunnable = Runnable { startCurrent(keepPlace = true) }
    private val reconnector: Reconnector = Reconnector(
        watchdog,
        schedule = { delay, issue ->
            _state.update { it.copy(isBuffering = true, retrying = reconnector.attempt, notice = if (issue.longRetry) BUSY_NOTICE else null) }
            main.postDelayed(retryRunnable, delay)
        },
        giveUp = { issue, detail -> gaveUp(issue, detail) },
    )

    internal fun gaveUp(issue: PlaybackIssue, detail: String?) {
        handingOver = true // set before stop(): its idle event must not hide the spinner
        player.stop() // a stalled stream still holds the account's connection
        vlc?.stop()
        when {
            onGiveUp?.invoke(issue, detail) != true -> showIssue(issue, detail)
            handingOver -> _state.update { it.copy(isBuffering = true, retrying = 0, notice = null) } // not answered at once: still looking
        }
    }

    /** The error card for [issue]. */
    fun showIssue(issue: PlaybackIssue, detail: String?) {
        handingOver = false
        _state.update {
            it.copy(isBuffering = false, isPlaying = false, issue = issue, issueDetail = detail, error = issue.title, notice = null, retrying = 0)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            val p = player
            val v = vlc
            val l = lite
            if (request != null && when (out) { Out.MEDIA3 -> p.isPlaying; Out.VLC -> v?.isPlaying == true; Out.LITE -> l?.isPlaying == true }) rememberSuccessfulEngine()
            if (request != null && pausedAtMs == null && liteNow && l != null) {
                val now = SystemClock.elapsedRealtime()
                reconnector.onSample(now, l.isPlaying, _state.value.isBuffering, l.positionMs())
                checkLite(l, now)
            } else if (request != null && pausedAtMs == null && vlcNow && v != null) {
                reconnector.onSample(SystemClock.elapsedRealtime(), v.isPlaying, _state.value.isBuffering, v.positionMs)
                v.refreshSizeIfUnknown()
            } else if (request != null && pausedAtMs == null) {
                reconnector.onSample(SystemClock.elapsedRealtime(), p.isPlaying, p.playbackState == Player.STATE_BUFFERING, p.currentPosition)
                checkFrozen(p)
            }
            main.postDelayed(this, 1_000)
        }
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            _state.update { it.copy(isBuffering = playbackState == Player.STATE_BUFFERING || handingOver) }
            // Live TV never "ends": the provider closed the connection (or the HLS list ended), so reconnect
            // instead of leaving a frozen picture with no spinner.
            if (playbackState == Player.STATE_ENDED && request != null && pausedAtMs == null && onEnded?.invoke() != true) {
                reconnector.onIssue(PlaybackIssue.NO_CONNECTION, "Stream ended")
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                reconnector.onPlaying()
                request?.let {
                    if (!it.played) {
                        app.tiviate.data.EventLog.note("Player", "Playing ${app.tiviate.data.Logs.archiveForm(it.url)}")
                        val film = if (liteNow) false else if (vlcNow) vlc?.isFilm == true else player.isCurrentMediaItemSeekable && !player.isCurrentMediaItemLive && player.duration != C.TIME_UNSET
                        request = it.copy(played = true, film = film)
                    }
                }
            }
            _state.update {
                it.copy(
                    isPlaying = isPlaying,
                    error = if (isPlaying) null else it.error,
                    issue = if (isPlaying) null else it.issue,
                    retrying = if (isPlaying) 0 else it.retrying,
                    notice = if (isPlaying) null else it.notice,
                )
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            // Vivate: anamorphic SD (576i 16:9) states a pixel shape: the picture's real width follows it.
            val par = videoSize.pixelWidthHeightRatio.takeIf { it > 0f } ?: 1f
            _state.update { it.copy(videoWidth = Math.round(videoSize.width * par), videoHeight = videoSize.height) }
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (settings.preferSurround && !surroundChecked) preferSurround(tracks)
            if (!subtitlesChecked) englishChannelSubtitles(tracks)
            val video = tracks.selectedFormat(C.TRACK_TYPE_VIDEO)
            val audio = tracks.selectedFormat(C.TRACK_TYPE_AUDIO)
            _state.update {
                it.copy(frameRate = video?.frameRate?.takeIf { f -> f > 0 } ?: it.frameRate, audioLabel = audio?.let(::audioBadge))
            }
        }

        override fun onPlayerError(error: PlaybackException) = handleError(error)
    }

    // Declared after the listener/runnables above: Kotlin initialises properties in order.
    var player: ExoPlayer = buildPlayer(settings, settings.preferSoftwareDecoder)
        private set

    /** Tiviate Mod: what VLC reports, fed into the same handling as the Media3 player's events. */
    private val vlcEvents = object : VlcPlayback.Events {
        override fun onPlaying() {
            _state.update { it.copy(isBuffering = false) }
            listener.onIsPlayingChanged(true)
        }
        override fun onBuffering(buffering: Boolean) {
            _state.update { it.copy(isBuffering = buffering || handingOver) }
        }
        override fun onPausedOrStopped() = listener.onIsPlayingChanged(false)
        override fun onEnded() {
            listener.onIsPlayingChanged(false)
            listener.onPlaybackStateChanged(Player.STATE_ENDED)
        }
        override fun onError() {
            val r = request ?: return
            app.tiviate.data.EventLog.note("Player", "VLC couldn't play ${app.tiviate.data.Logs.archiveForm(r.url)}, played=${r.played}")
            val next = r.alternatives.firstOrNull()
            if (next != null && !r.played) {
                request = r.copy(url = next, originalUrl = next, forcedMime = null, alternatives = r.alternatives.drop(1))
                startCurrent()
                return
            }
            vlcUnsupported += r.url
            startCurrent(keepPlace = true)
        }
        override fun onVideoSize(width: Int, height: Int) {
            _state.update { it.copy(videoWidth = width, videoHeight = height) }
        }
    }

    /** Tiviate Mod: what Tiviate Lite says, fed into the same handling as the other players' events. */
    private val liteEvents = object : app.tiviate.player.lite.LitePlayer.Events {
        override fun onPlaying() {
            _state.update { it.copy(isBuffering = false) }
            listener.onIsPlayingChanged(true)
        }
        override fun onBuffering(buffering: Boolean) {
            _state.update { it.copy(isBuffering = buffering || handingOver) }
        }
        override fun onEnded() {
            listener.onIsPlayingChanged(false)
            listener.onPlaybackStateChanged(Player.STATE_ENDED)
        }
        override fun onError(message: String, unsupported: Boolean) {
            val r = request ?: return
            if (unsupported) {
                // Not for Tiviate Lite (sound it has no decoder for, encrypted HLS…): VLC (or Media3) plays it.
                app.tiviate.data.EventLog.note("Player", "Vivate Lite can't play ${app.tiviate.data.Logs.archiveForm(r.url)} ($message): another player takes it")
                liteUnsupported += r.url
                startCurrent(keepPlace = true)
                return
            }
            app.tiviate.data.EventLog.note("Player", "Vivate Lite: ${app.tiviate.data.Logs.archiveForm(r.url)}: $message, played=${r.played}")
            val status = Regex("HTTP (\\d{3})").find(message)?.groupValues?.get(1)?.toIntOrNull()
            val issue = if (status != null) PlaybackIssue.classify(status, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS) else PlaybackIssue.NO_CONNECTION
            reconnector.onIssue(issue, status?.let { "HTTP $it" } ?: message)
        }
        override fun onVideoSize(width: Int, height: Int, pixelRatio: Float) {
            _state.update { it.copy(videoWidth = Math.round(width * pixelRatio), videoHeight = height) }
        }
        override fun onFrameRate(fps: Float) {
            _state.update { it.copy(frameRate = fps) }
        }
        override fun onTracks() = Unit
    }

    /** Tiviate Mod: a picture that stopped for 5 s while Tiviate Lite plays: that channel goes to another player. */
    private fun checkLite(l: app.tiviate.player.lite.LitePlayer, now: Long) {
        val r = request ?: return
        val st = l.stats()
        if (!l.isPlaying || st.videoCodec == null || _state.value.isBuffering) { liteStillSince = now; liteRendered = st.rendered; return }
        if (st.rendered != liteRendered) { liteRendered = st.rendered; liteStillSince = now; return }
        if (now - liteStillSince < 5_000) return
        app.tiviate.data.EventLog.note("Player", "Vivate Lite: picture stopped on ${app.tiviate.data.Logs.archiveForm(r.url)} (${st.videoDecoder}): another player takes it")
        liteUnsupported += r.url
        liteStillSince = now
        startCurrent(keepPlace = true)
    }

    /** Tiviate Mod: live channels over HTTP (TS or HLS) only: films, archives and Rewind live TV need seeking. */
    private fun liteEligible(r: Request): Boolean {
        if (archiveSpan != null || r.channelKey.startsWith("vod:") || r.startAtMs > 0 || r.alternatives.isNotEmpty() || settings.liveRewind) return false
        val url = UdpProxy.rewrite(r.url, settings.udpProxy)
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false
        val name = url.substringBefore('?').substringAfterLast('/').lowercase(Locale.ROOT)
        val ext = if ('.' in name) name.substringAfterLast('.') else ""
        return ext.isEmpty() || ext in setOf("ts", "m3u8", "m3u", "mpegts")
    }

    /** Tiviate Mod: the player for the current link: the one chosen in Settings, when it can play it. */
    private fun wantedOut(): Out {
        val r = request
        if (r?.drm != null) return Out.MEDIA3 // only Media3 plays DRM
        val remembered = r?.channelKey?.let { engineMemory.getString(it, null) }
            ?.let { runCatching { app.tiviate.data.PlayerChoice.valueOf(it) }.getOrNull() }
            // Vivate: films and series (playlist or addon) can have their own player (Settings → Playback → Player).
            // 4K films and episodes go to Media3 (the box's own 4K/HDR decoders) unless the viewer chose otherwise.
            ?: app.tiviate.data.PlayerChoice.MEDIA3.takeIf {
                val kind = PlayerKinds.of(r?.channelKey)
                kind != PlayerKinds.LIVE && !PlayerKinds.chosen(engineMemory, kind) && runCatching { PlayerKinds.is4k(r?.url) }.getOrDefault(false)
            }
            ?: PlayerKinds.choice(engineMemory, PlayerKinds.of(r?.channelKey))
            ?: settings.player
        val order = when (remembered) {
            app.tiviate.data.PlayerChoice.VLC -> listOf(app.tiviate.data.PlayerChoice.VLC, app.tiviate.data.PlayerChoice.MEDIA3, app.tiviate.data.PlayerChoice.LITE)
            app.tiviate.data.PlayerChoice.MEDIA3 -> listOf(app.tiviate.data.PlayerChoice.MEDIA3, app.tiviate.data.PlayerChoice.VLC, app.tiviate.data.PlayerChoice.LITE)
            app.tiviate.data.PlayerChoice.LITE -> listOf(app.tiviate.data.PlayerChoice.LITE, app.tiviate.data.PlayerChoice.VLC, app.tiviate.data.PlayerChoice.MEDIA3)
        }
        val target = order.firstOrNull { choice ->
            if (!engineMemory.getBoolean("engine_enabled_${choice.name}", true)) false else when (choice) {
                app.tiviate.data.PlayerChoice.MEDIA3 -> true
                app.tiviate.data.PlayerChoice.VLC -> !vlcBroken && (r == null || r.url !in vlcUnsupported)
                app.tiviate.data.PlayerChoice.LITE -> r != null && liteEligible(r) && r.url !in liteUnsupported
            }
        } ?: app.tiviate.data.PlayerChoice.MEDIA3
        return when (target) {
            app.tiviate.data.PlayerChoice.MEDIA3 -> Out.MEDIA3
            app.tiviate.data.PlayerChoice.VLC -> Out.VLC
            app.tiviate.data.PlayerChoice.LITE -> Out.LITE
        }
    }
    /** Hands the stream and the picture from one player to another: one at a time holds them. */
    private fun switchTo(target: Out) {
        if (target == out) return
        when (out) {
            Out.MEDIA3 -> { player.stop(); player.clearMediaItems(); boundView?.player = null }
            Out.VLC -> { vlc?.stop(); vlc?.detach() }
            Out.LITE -> { lite?.stop(); lite?.setSurfaceHolder(null) }
        }
        out = Out.MEDIA3
        when (target) {
            Out.MEDIA3 -> boundView?.player = player
            Out.VLC -> {
                val v = vlc ?: runCatching { VlcPlayback(context, vlcEvents) }
                    .onFailure {
                        vlcBroken = true
                        app.tiviate.data.EventLog.note("Player", "VLC isn't available on this device: ${it.message}")
                        _state.update { s -> s.copy(notice = "VLC isn't available on this device: playing with the built-in player") }
                    }
                    .getOrNull()
                if (v == null) { boundView?.player = player; return }
                vlc = v
                v.fillWindow = boundView?.playerFits != true
                v.setVolume(Math.round(volumeGain * 100))
                boundView?.let { v.attach(it.surface) }
                out = Out.VLC
            }
            Out.LITE -> {
                val l = lite ?: app.tiviate.player.lite.LitePlayer(liteEvents).also { lite = it }
                l.setAudioOffsetUs(audioOffsetUs)
                l.setVolume(volumeGain)
                boundView?.let { l.setSurfaceHolder(it.surface.holder) }
                liteRendered = -1
                out = Out.LITE
            }
        }
    }

    /** Tiviate Mod: Tiviate Lite opens links with the channel's user agent and referrer, on the app's client. */
    private val liteHttp by lazy { http.newBuilder().readTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build() }

    private fun liteOpener(r: Request) = app.tiviate.player.lite.LiveSource.Opener { u ->
        val req = okhttp3.Request.Builder().url(u).header("User-Agent", r.userAgent)
            .apply { r.headers.forEach { (k, v) -> header(k, v) } }
            .build()
        val call = liteHttp.newCall(req)
        val resp = call.execute()
        if (!resp.isSuccessful) {
            val code = resp.code
            resp.close()
            throw java.io.IOException("HTTP $code")
        }
        object : app.tiviate.player.lite.LiveSource.Connection {
            override fun stream(): java.io.InputStream = resp.body.byteStream()
            override fun finalUrl(): String = resp.request.url.toString()
            override fun close() { call.cancel(); resp.close() }
        }
    }

    /** Tiviate Mod: software for everything when chosen in Settings, or for a channel that froze on hardware twice. */
    private fun wantsSoftware(url: String?): Boolean = settings.preferSoftwareDecoder || (url != null && url in softwareLinks)

    /** Tiviate Mod: rebuilds the player when this channel needs the other decoder. */
    private fun ensureDecoder(url: String?) {
        val target = wantedOut()
        if (target != out) switchTo(target)
        if (out != Out.MEDIA3) return
        val software = wantsSoftware(url)
        if (software == softwareNow) return
        player.removeListener(listener)
        player.release()
        player = buildPlayer(settings, software)
        applyPreferences(settings)
        boundView?.player = player
    }

    /**
     * Tiviate Mod: the picture stopped (no new frame on screen for [FREEZE_MS] while playing) but the sound goes on:
     * restart the stream; the second time on the same channel, switch it to software decoding.
     */
    private fun checkFrozen(p: ExoPlayer) {
        val r = request
        if (r == null || softwareNow || !p.isPlaying || p.videoFormat == null) { lastRendered = -1; return }
        val counters = p.videoDecoderCounters ?: return
        counters.ensureUpdated()
        val rendered = counters.renderedOutputBufferCount
        val now = SystemClock.elapsedRealtime()
        if (rendered != lastRendered) { lastRendered = rendered; renderedAtMs = now; return }
        // Vivate (owner's report #6583, Google TV Streamer): live IPTV streams often show a few frames and then wait
        // for the next keyframe at start; 2.5 s called that a freeze, restarted the channel again and again (the
        // glitching) and then moved it to software decoding (the lag). A start gets longer, and so does a real freeze.
        val limit = if (rendered < STARTUP_FRAMES) STARTUP_FREEZE_MS else FREEZE_MS
        if (now - renderedAtMs < limit) return
        lastRendered = -1
        freezes++
        val f = p.videoFormat
        app.tiviate.data.EventLog.note(
            "Player",
            "Picture froze with hardware decoding (time $freezes): decoder ${videoDecoder ?: "?"}, " +
                "${f?.sampleMimeType} ${f?.codecs ?: ""} ${f?.width}x${f?.height} ${f?.frameRate}fps, " +
                "rendered ${counters.renderedOutputBufferCount}, dropped ${counters.droppedBufferCount}, skipped ${counters.skippedOutputBufferCount}, " +
                "android ${android.os.Build.VERSION.SDK_INT} ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
        )
        // Owner's report #5886 (TeenNick, 1080 H.264 on the Streamer's MediaTek decoder): the box's decoder stops
        // after ~12 frames on some channels every time. VLC plays those; software decoding of 1080 lags. So a channel
        // that freezes moves to VLC (remembered, like any engine fallback), and software is the last resort.
        val vlcOk = !vlcBroken && r.url !in vlcUnsupported && engineMemory.getBoolean("engine_enabled_VLC", true)
        if (vlcOk) {
            // VLC uses the same box decoder by default, which froze the same way (report #7724: TeenNick black in VLC
            // too), so for this channel VLC decodes in software (libavcodec, cheaper loop filter).
            engineMemory.edit().putString(r.channelKey, Out.VLC.name).putBoolean("vlc_sw_${r.channelKey}", true).apply()
            app.tiviate.data.EventLog.note("Player", "moved a channel that froze on the box's decoder to VLC")
            _state.update { it.copy(notice = "This channel froze on the box's decoder: playing it with VLC") }
            startCurrent(keepPlace = true)
            return
        }
        if (freezes >= 3) {
            softwareLinks += r.url
            _state.update { it.copy(notice = "This channel froze with hardware decoding: playing it with software decoding") }
        }
        startCurrent(keepPlace = true)
    }

    init {
        applyPreferences(settings)
        main.post(tick)
    }

    /**
     * "For all channels" choices: the preferred audio language, and subtitles on (with a language)
     * or off. Per-channel picks are overrides that a channel change clears again.
     */
    private fun applyPreferences(s: AppSettings) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverrides()
            .setPreferredAudioLanguages(*listOfNotNull(s.preferredAudioLanguage).toTypedArray())
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !s.subtitlesForAll)
            .setPreferredTextLanguages(*listOfNotNull(s.preferredTextLanguage.takeIf { s.subtitlesForAll }).toTypedArray())
            .setSelectUndeterminedTextLanguage(s.subtitlesForAll)
            // Highest quality by default; "automatic" lets the stream drop to a lower one on a slow connection.
            .setForceHighestSupportedBitrate(s.highestQuality)
            .build()
    }

    private fun buildPlayer(s: AppSettings, software: Boolean): ExoPlayer {
        softwareNow = software
        if (!software) return buildHardwarePlayer(s)
        val renderers = object : DefaultRenderersFactory(context) {
            // Audio sync: the picture follows the audio clock, so shifting the reported clock shifts sound against picture.
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink? {
                val sink = if (s.audioPassthrough) {
                    super.buildAudioSink(context, enableFloatOutput, enableAudioOutputPlaybackParams) ?: return null
                } else {
                    // "Audio passthrough" off: the sink claims plain stereo PCM only, so Dolby/DTS are decoded here (FFmpeg if need be).
                    @Suppress("DEPRECATION")
                    androidx.media3.exoplayer.audio.DefaultAudioSink.Builder()
                        .setAudioCapabilities(androidx.media3.exoplayer.audio.AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES)
                        .setEnableFloatOutput(enableFloatOutput)
                        .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
                        .setAudioProcessors(arrayOf(stereoDownmix()))
                        .build()
                }
                return object : ForwardingAudioSink(sink) {
                    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
                        return shiftAudioClock(super.getCurrentPositionUs(sourceEnded), audioOffsetUs)
                    }
                }
            }
        }
            .setEnableDecoderFallback(true)
            // FFmpeg audio only when the device has no decoder for the track (AC3/DTS on many TV chips).
            .setExtensionRendererMode(if (s.preferSoftwareAudio) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        renderers.setMediaCodecSelector(SOFTWARE_FIRST) // this player is only built for software decoding now

        val preset = s.bufferPreset
        // Tiviate Mod: the buffer is also capped in bytes by the device's memory. Time-only buffering could keep
        // minutes of a high-bitrate stream in RAM and run a 2 GB box (Chromecast with Google TV) out of memory.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(preset.minMs, preset.maxMs, preset.startMs, preset.restartMs)
            .setTargetBufferBytes(bufferByteCap(context))
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        val trackSelector = DefaultTrackSelector(context).apply {
            setParameters(buildUponParameters().setTunnelingEnabled(s.tunneling && !s.videoTextureView)) // tunnelling needs a SurfaceView
        }
        return ExoPlayer.Builder(context, renderers)
            .setLoadControl(loadControl)
            .setTrackSelector(trackSelector)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                /* handleAudioFocus = */ true,
            )
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
            .apply {
                // Tiviate Mod: no frame-rate hints to the display unless refresh-rate matching is on (on some Google TV
                // boxes the hint alone makes the picture stall).
                videoChangeFrameRateStrategy = if (s.matchRefreshRate) C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS else C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
                // shortcut: tunnelled playback reports no frames here, so a TS stream's rate stays unknown with tunnelling on.
                setVideoFrameMetadataListener { presentationTimeUs, _, format, _ ->
                    if (format.frameRate <= 0) frameRateMeter.onFrame(presentationTimeUs)?.let { fps ->
                        if (_state.value.frameRate != fps) _state.update { s -> s.copy(frameRate = fps) }
                    }
                }
                playWhenReady = true
                volume = volumeGain
                addListener(listener)
            }
    }

    /** Rebuilds the player when buffer/decoder/tunneling settings change, resuming the current channel. */
    /**
     * Tiviate Mod: hardware decoding with a plain Media3 player, as most Android TV apps use it: the device's own
     * decoders (Media3 falls back to another when one fails), FFmpeg only for sound the device can't decode
     * (AC3 / E-AC3 / DTS), Media3's own audio output (passthrough when the TV or amplifier supports it), a buffer
     * capped by the device's memory, no tunnelling and no frame-rate hints to the display. None of the old player's
     * extras (custom audio sink, per-frame frame-rate meter) sit in the video path any more.
     */
    private fun buildHardwarePlayer(s: AppSettings): ExoPlayer {
        // Tiviate moves the picture between screens (channel list, guide, fullscreen), which hands the decoder a new
        // surface while it plays. Hardware decoders on some boxes (Chromecast with Google TV) freeze when switched
        // over live (MediaCodec.setOutputSurface) while the sound goes on. Media3's own workaround for such devices,
        // used here for every decoder, releases the decoder and starts it again on the new surface instead.
        val renderers = object : DefaultRenderersFactory(context) {
            // Tiviate Mod: "Audio passthrough" off (the default now): Dolby and DTS are decoded here, not sent to the TV as
            // they are. On TV boxes a passthrough output can report its position wrongly, and the picture, which follows
            // the sound's clock, then stops while the sound goes on. Phones never pass through, which is why they played.
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink? {
                if (s.audioPassthrough) return super.buildAudioSink(context, enableFloatOutput, enableAudioOutputPlaybackParams)
                @Suppress("DEPRECATION")
                return androidx.media3.exoplayer.audio.DefaultAudioSink.Builder()
                    .setAudioCapabilities(androidx.media3.exoplayer.audio.AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
                    .setAudioProcessors(arrayOf(stereoDownmix()))
                    .build()
            }

            override fun buildVideoRenderers(
                context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector, enableDecoderFallback: Boolean,
                eventHandler: Handler, eventListener: androidx.media3.exoplayer.video.VideoRendererEventListener, allowedVideoJoiningTimeMs: Long,
                out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>,
            ) {
                out.add(
                    SurfaceSafeVideoRenderer(
                        androidx.media3.exoplayer.video.MediaCodecVideoRenderer.Builder(context)
                            .setMediaCodecSelector(mediaCodecSelector)
                            .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
                            .setEnableDecoderFallback(enableDecoderFallback)
                            .setEventHandler(eventHandler)
                            .setEventListener(eventListener)
                            .setMaxDroppedFramesToNotify(50),
                    ),
                )
            }
        }
            .setEnableDecoderFallback(true)
            // Vivate: "Software audio decoding" puts FFmpeg first for all sound (fixes silent AC3/E-AC3/DTS on some boxes).
            .setExtensionRendererMode(if (s.preferSoftwareAudio) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        val preset = s.bufferPreset
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(preset.minMs, preset.maxMs, preset.startMs, preset.restartMs)
            .setTargetBufferBytes(bufferByteCap(context))
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        return ExoPlayer.Builder(context, renderers)
            .setLoadControl(loadControl)
            .setTrackSelector(DefaultTrackSelector(context))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                /* handleAudioFocus = */ true,
            )
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
            .apply {
                videoChangeFrameRateStrategy = C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
                playWhenReady = true
                volume = volumeGain
                addListener(listener)
                addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
                    override fun onVideoDecoderInitialized(
                        eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, decoderName: String,
                        initializedTimestampMs: Long, initializationDurationMs: Long,
                    ) { videoDecoder = decoderName }
                })
            }
    }

    fun reconfigure(newSettings: AppSettings) {
        val needsRebuild = newSettings.bufferPreset != settings.bufferPreset ||
            newSettings.preferSoftwareDecoder != settings.preferSoftwareDecoder ||
            newSettings.preferSoftwareAudio != settings.preferSoftwareAudio ||
            newSettings.audioPassthrough != settings.audioPassthrough ||
            newSettings.tunneling != settings.tunneling ||
            newSettings.videoTextureView != settings.videoTextureView ||
            newSettings.player != settings.player
        val prefsChanged = newSettings.preferredAudioLanguage != settings.preferredAudioLanguage ||
            newSettings.subtitlesForAll != settings.subtitlesForAll ||
            newSettings.preferredTextLanguage != settings.preferredTextLanguage ||
            newSettings.highestQuality != settings.highestQuality
        audioOffsetUs = newSettings.audioOffsetMs * 1_000L
        lite?.setAudioOffsetUs(audioOffsetUs)
        if (newSettings.playerVolume != settings.playerVolume) setPlayerVolume(newSettings.playerVolume)
        settings = newSettings
        if (!needsRebuild) {
            if (prefsChanged) applyPreferences(newSettings)
            return
        }
        player.removeListener(listener)
        player.release()
        player = buildPlayer(newSettings, wantsSoftware(request?.url))
        applyPreferences(newSettings)
        if (out == Out.MEDIA3) boundView?.player = player
        if (request != null) startCurrent(keepPlace = true) else if (out != wantedOut()) switchTo(wantedOut())
    }

    override fun play(
        url: String, headers: Map<String, String>, userAgent: String, channelKey: String, startAtMs: Long, drm: DrmSpec?, manifestMime: String?,
        alternatives: List<String>, subtitle: ExternalSubtitle?, quick: Boolean,
    ) {
        main.removeCallbacks(retryRunnable)
        request = Request(
            workingUrl[channelKey]?.takeIf { StreamFallback.otherFormat(it) == url } ?: url, headers, userAgent, channelKey,
            originalUrl = url, startAtMs = startAtMs, drm = drm, manifestMime = manifestMime, alternatives = alternatives, subtitle = subtitle,
        )
        reconnector.reset()
        reconnector.quick = quick
        pausedAtMs = null
        applyPreferences(settings) // a new channel starts from the "for all channels" choices
        surroundChecked = false
        subtitlesChecked = false
        frameRateMeter.reset()
        freezes = 0
        lastRendered = -1
        if (player.playbackParameters.speed != 1f) player.setPlaybackSpeed(1f) // a film's speed never carries over
        _state.value = PlaybackState(channelKey = channelKey, isBuffering = true)
        startCurrent()
    }

    /** A film keeps its place when reconnecting or resuming after a long pause. */
    private fun isFilm(): Boolean = request?.film == true || archiveSpan != null

    private fun startCurrent(keepPlace: Boolean = false) {
        val r = request ?: return
        ensureDecoder(r.url)
        handingOver = false
        // A film reconnecting mid-way carries on where it was (at its end it starts again, as before).
        val place = if (keepPlace && isFilm() && player.playbackState != Player.STATE_ENDED) player.currentPosition
            else r.startAtMs.takeIf { it > 0 && !r.played }
                // An archive starts at the programme's start: some servers hand it as a list the player reads as live, whose
                // default place is its live end, "now" (GitHub #16, EDEM). 1 ms, not 0: Media3 reads a start of 0 as "no start given".
                ?: 1L.takeIf { archiveSpan != null }
        // (A reconnecting archive stays where it was too: starting over would replay what was seen.)
        startCount++
        main.removeCallbacks(retryRunnable)
        reconnector.onStarted()
        // A player-side client: same pool as the app's, plus the catch-up end tag (see SealCatchupInterceptor).
        val network = OkHttpDataSource.Factory(http.newBuilder().addInterceptor(SealCatchupInterceptor()).build())
            .setUserAgent(r.userAgent)
            .setDefaultRequestProperties(r.headers)
        // Links go over the network; recordings (file://) and picked files (content://) are read locally.
        // Stalker portal channels are stored as stalker:// links: each connect (and reconnect) asks the portal for a fresh one.
        val dataSource = androidx.media3.datasource.ResolvingDataSource.Factory(androidx.media3.datasource.DefaultDataSource.Factory(context, network)) { spec ->
            val proxied = UdpProxy.rewrite(spec.uri.toString(), settings.udpProxy)
            if (proxied != spec.uri.toString()) spec.withUri(android.net.Uri.parse(proxied))
            else if (spec.uri.scheme != app.tiviate.data.stalker.StalkerLinks.SCHEME) spec
            else spec.withUri(android.net.Uri.parse(app.tiviate.data.stalker.StalkerLinks.resolve(spec.uri.toString()) ?: throw java.io.IOException("The portal gave no link for this channel")))
        }
        // Rewind live TV: an ordinary live link plays from the buffer once it has a few seconds (else as usual).
        val local = if (bufferable(r)) bufferedLocal?.takeIf { bufferedLink == r.url && liveBuffer?.alive == true } ?: run { startBuffer(r); return } else null
        // Tiviate Mod: Tiviate Lite plays live links itself.
        lite?.takeIf { liteNow }?.let { l ->
            l.play(UdpProxy.rewrite(r.url, settings.udpProxy), liteOpener(r), settings.preferredAudioLanguage)
            if (pausedAtMs != null) l.pause()
            return
        }
        // Tiviate Mod: VLC plays the link itself (with the same user agent and referrer).
        vlc?.takeIf { vlcNow }?.let { v ->
            val proxied = UdpProxy.rewrite(r.url, settings.udpProxy)
            v.play(local ?: proxied, r.userAgent, r.headers, place?.takeIf { it > 1 } ?: 0L, hardware = engineMemory.getBoolean("vlc_hw_${PlayerKinds.of(r.channelKey)}", true) &&
                !engineMemory.getBoolean("vlc_sw_${r.channelKey}", false))
            if (pausedAtMs != null) v.pause()
            return
        }
        val item = MediaItem.Builder()
            .setUri(local ?: r.url)
            .setMimeType(if (local != null) androidx.media3.common.MimeTypes.APPLICATION_M3U8 else r.forcedMime ?: r.manifestMime ?: StreamType.mimeFromUrl(r.url))
            .setLiveConfiguration(MediaItem.LiveConfiguration.Builder().setMinPlaybackSpeed(1f).setMaxPlaybackSpeed(1f).build())
            .apply {
                r.subtitle?.let { s ->
                    val mime = if (s.path.endsWith(".vtt", ignoreCase = true)) androidx.media3.common.MimeTypes.TEXT_VTT else androidx.media3.common.MimeTypes.APPLICATION_SUBRIP
                    setSubtitleConfigurations(
                        listOf(
                            MediaItem.SubtitleConfiguration.Builder(android.net.Uri.fromFile(java.io.File(s.path)))
                                .setMimeType(mime).setLanguage(s.language).setLabel(s.label).setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build(),
                        ),
                    )
                }
            }
            .build()
        // Tiviate Mod: hardware decoders start only from real keyframes (see EXTRACTORS_HARDWARE).
        val factory = DefaultMediaSourceFactory(dataSource, if (softwareNow) EXTRACTORS else EXTRACTORS_HARDWARE)
        r.drm?.let { spec -> val manager = DrmSupport.sessionManager(spec, network); factory.setDrmSessionManagerProvider { manager } }
        val source = factory.createMediaSource(item)
        if (place != null) player.setMediaSource(source, place) else player.setMediaSource(source, /* resetPosition = */ true)
        player.prepare()
        if (pausedAtMs == null) player.play() else player.pause()
    }

    /** Live (not a film or an archive), a web link with no DRM or DASH, and not already found unbufferable. */
    private fun bufferable(r: Request): Boolean = settings.liveRewind && !isFilm() && r.drm == null && unbufferable != r.url &&
        r.manifestMime != androidx.media3.common.MimeTypes.APPLICATION_MPD && (r.url.startsWith("http://") || r.url.startsWith("https://")) &&
        !r.url.substringBefore('?').endsWith(".mpd") && UdpProxy.rewrite(r.url, settings.udpProxy) == r.url

    private fun startBuffer(r: Request) {
        val window = settings.liveRewindMinutes * 60_000L
        val buffer = liveBuffer?.takeIf { it.windowMs == window } ?: LiveBuffer(java.io.File(context.cacheDir, "live"), http, window).also { liveBuffer?.clear(); liveBuffer = it }
        bufferedLink = r.url
        bufferedLocal = null
        bufferScope.launch {
            val local = buffer.start(r.url, r.userAgent, r.headers)
            if (request?.url != r.url) { if (request == null) buffer.clear(); return@launch } // another channel meanwhile, or stopped
            if (local == null) unbufferable = r.url else bufferedLocal = local
            startCurrent()
        }
    }

    private fun handleError(error: PlaybackException) {
        val r = request ?: return
        when {
            error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> {
                player.seekToDefaultPosition()
                player.prepare()
                return
            }
            error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED && r.forcedMime == null && !r.played -> {
                // URL without an extension that is actually HLS: retry once as HLS.
                request = r.copy(forcedMime = MimeTypes.APPLICATION_M3U8)
                startCurrent()
                return
            }
        }
        val status = httpStatus(error)
        val issue = PlaybackIssue.classify(status, error.errorCode)
        // The server doesn't know this link: the next form of it.
        val next = r.alternatives.firstOrNull()
        if (next != null && !r.played && StreamFallback.nextFormWorthTrying(issue)) {
            app.tiviate.data.EventLog.note("Player", "${app.tiviate.data.Logs.archiveForm(r.url)} failed (${status?.let { "HTTP $it" } ?: error.errorCodeName}); next: ${app.tiviate.data.Logs.archiveForm(next)}")
            request = r.copy(url = next, originalUrl = next, forcedMime = null, alternatives = r.alternatives.drop(1))
            startCurrent()
            return
        }
        // A catch-up link is built from the playlist's own catchup template: swapping the extension
        // produces a URL the provider never promised. On Huawei UWP archives the .ts form of a playseek
        // link 404s unconditionally, so when such a link hiccuped mid-playback the swap abandoned the
        // working stream for a dead one and the reconnect loop kept hitting 404.
        val other = if (r.url.contains("playseek=", ignoreCase = true)) null else StreamFallback.otherFormat(r.url)
        if (other != null && !r.played && StreamFallback.worthTrying(issue, r.triedOtherFormat)) {
            request = r.copy(url = other, forcedMime = null, triedOtherFormat = true)
            workingUrl[r.channelKey] = other // kept only if it plays (cleared below on a second failure)
            startCurrent()
            return
        }
        if (r.triedOtherFormat && !r.played) {
            // The other format failed too: reconnect attempts (and "Try again") use the channel's own link.
            workingUrl.remove(r.channelKey)
            request = r.copy(url = r.originalUrl, forcedMime = null)
        }
        val what = "${app.tiviate.data.Logs.archiveForm(r.url)}: ${status?.let { "HTTP $it" } ?: error.errorCodeName} (${issue.name}), played=${r.played}"
        // A stream Tiviate can't decode is Tiviate's to fix; dead channels and busy accounts are the provider's.
        if (issue == PlaybackIssue.UNSUPPORTED_FORMAT) app.tiviate.data.EventLog.problem("Player", what) else app.tiviate.data.EventLog.note("Player", what)
        reconnector.onIssue(issue, status?.let { "HTTP $it" } ?: error.errorCodeName)
    }

    override fun togglePause() {
        if (request == null) return
        val paused = pausedAtMs
        if (paused == null) {
            when (out) { Out.VLC -> vlc?.pause(); Out.LITE -> lite?.pause(); Out.MEDIA3 -> player.pause() }
            pausedAtMs = SystemClock.elapsedRealtime()
            _state.update { it.copy(isPaused = true) }
        } else {
            pausedAtMs = null
            _state.update { it.copy(isPaused = false) }
            when {
                isFilm() -> if (vlcNow) vlc?.resume() else player.play() // a paused film carries on from the same place (never Lite)
                // Long pauses on live streams: rejoin the live edge with a fresh connection.
                SystemClock.elapsedRealtime() - paused > LIVE_REJOIN_MS -> startCurrent()
                else -> when (out) { Out.VLC -> vlc?.resume(); Out.LITE -> lite?.resume(); Out.MEDIA3 -> player.play() }
            }
        }
    }

    /** A resync changed the playing channel's link (e.g. a rotated token): later reconnects use it. */
    fun updateUrl(channelKey: String, url: String) {
        val r = request ?: return
        if (r.channelKey != channelKey || r.originalUrl == url) return
        // Playing on the other format: follow the new link in that same format.
        val onFallback = r.url != r.originalUrl
        request = r.copy(url = if (onFallback) StreamFallback.otherFormat(url) ?: url else url, originalUrl = url, forcedMime = null)
    }

    /** Leaves a pause and rejoins the live edge with a fresh connection. */
    fun goLive() {
        if (request == null) return
        pausedAtMs = null
        _state.update { it.copy(isPaused = false) }
        startCurrent()
    }

    override fun retryNow() {
        // "Try again" starts over from the best known link, with format guessing allowed again.
        request = request?.let { r ->
            r.copy(url = workingUrl[r.channelKey] ?: r.originalUrl, forcedMime = null, triedOtherFormat = false, played = false)
        }
        reconnector.reset()
        _state.update { it.copy(error = null, issue = null, issueDetail = null, isBuffering = true) }
        startCurrent(keepPlace = true)
    }

    /**
     * The archived programme playing (start, stop), or null for live TV. Some providers hand catch-up as a
     * list the player reads as live — the duration it reports then covers the last few segments — so the
     * programme's own span is what the bar measures against.
     */
    @Volatile var archiveSpan: Pair<Long, Long>? = null

    override fun seekInfo(): SeekInfo? {
        if (liteNow) return null // live only
        vlc?.takeIf { vlcNow }?.let { v ->
            archiveSpan?.let { span ->
                val total = (span.second - span.first).coerceAtLeast(1L)
                return SeekInfo(v.positionMs.coerceIn(0, total), total, live = false)
            }
            if (request == null || !v.isFilm) return null
            return SeekInfo(v.positionMs.coerceIn(0, v.lengthMs), v.lengthMs, live = false)
        }
        val p = player
        // An archive knows its own span before the player has parsed anything: the bar is there from the
        // first moment of the stretch, so it does not blink away between one stretch and the next.
        archiveSpan?.let { span ->
            val total = (span.second - span.first).coerceAtLeast(1L)
            return SeekInfo(p.currentPosition.coerceIn(0, total), total, live = false)
        }
        if (request == null || !p.isCurrentMediaItemSeekable) return null
        val duration = p.duration
        if (duration == C.TIME_UNSET || duration <= 0) return null
        val live = p.isCurrentMediaItemLive
        // A live list's last few segments aren't worth a bar; Tiviate's own buffer (Rewind live TV) has one from the start.
        val ownBuffer = bufferedLocal != null && bufferedLink == request?.url
        if (live && duration < MIN_REWIND_MS && !ownBuffer) return null
        return SeekInfo(p.currentPosition.coerceIn(0, duration), duration, live)
    }

    override fun seekTo(positionMs: Long) {
        val info = seekInfo() ?: return
        if (liteNow) return
        if (vlcNow) { vlc?.seekTo(positionMs.coerceIn(0, info.durationMs)); return }
        val target = positionMs.coerceIn(0, info.durationMs)
        if (archiveSpan != null) app.tiviate.data.EventLog.note("Player", "Archive seek ${info.positionMs / 1000}s → ${target / 1000}s of ${info.durationMs / 1000}s")
        // Forward into the live end of a rewind window: back to the live edge (going back always goes back, even in a short window).
        if (info.live && target >= info.durationMs - LIVE_EDGE_MS && target > info.positionMs) player.seekToDefaultPosition() else player.seekTo(target)
    }

    override fun seekBy(deltaMs: Long) {
        seekInfo()?.let { seekTo(it.positionMs + deltaMs) }
    }

    override fun setSpeed(speed: Float) { if (liteNow) return; if (vlcNow) vlc?.rate = speed else player.setPlaybackSpeed(speed) }

    override val speed: Float get() = if (liteNow) 1f else if (vlcNow) vlc?.rate ?: 1f else player.playbackParameters.speed

    override fun stop() {
        // Callers may arrive from a background coroutine (e.g. after a playlist sync): the player only runs on its own thread.
        if (Looper.myLooper() != player.applicationLooper) { main.post { stop() }; return }
        main.removeCallbacks(retryRunnable)
        request = null
        pausedAtMs = null
        handingOver = false
        player.stop()
        player.clearMediaItems()
        vlc?.stop()
        lite?.stop()
        _state.value = PlaybackState()
        liveBuffer?.clear()
        bufferedLink = null
    }

    override fun release() {
        main.removeCallbacksAndMessages(null)
        liveBuffer?.clear()
        player.removeListener(listener)
        player.release()
        vlc?.release()
        vlc = null
        lite?.release()
        lite = null
        out = Out.MEDIA3
    }

    override fun audioTracks(): List<TrackOption> = when (out) {
        Out.LITE -> lite?.audioOptions().orEmpty().map { TrackOption(0, it.pid, it.label, it.selected) }
        Out.VLC -> vlc?.audioTracks().orEmpty()
        Out.MEDIA3 -> options(C.TRACK_TYPE_AUDIO)
    }
    override fun textTracks(): List<TrackOption> = when (out) {
        Out.LITE -> emptyList()
        Out.VLC -> vlc?.textTracks().orEmpty()
        Out.MEDIA3 -> options(C.TRACK_TYPE_TEXT)
    }
    override fun videoTracks(): List<TrackOption> = when (out) {
        Out.LITE -> emptyList()
        Out.VLC -> vlc?.videoTracks().orEmpty()
        Out.MEDIA3 -> options(C.TRACK_TYPE_VIDEO)
    }

    override fun selectVideo(option: TrackOption?) {
        if (liteNow) return
        if (vlcNow) { vlc?.selectVideo(option?.trackIndex); return }
        val builder = player.trackSelectionParameters.buildUpon()
        if (option == null) {
            builder.clearOverridesOfType(C.TRACK_TYPE_VIDEO)
        } else {
            val group = player.currentTracks.groups.getOrNull(option.groupIndex) ?: return
            builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex.takeIf { it < group.length } ?: return))
        }
        player.trackSelectionParameters = builder.build()
    }

    /** True unless the viewer picked a fixed quality for this channel. */
    fun isAutoQuality(): Boolean = player.trackSelectionParameters.overrides.values.none { it.type == C.TRACK_TYPE_VIDEO }

    override fun stats(): PlaybackStats {
        lite?.takeIf { liteNow }?.let { l ->
            val st = l.stats()
            return PlaybackStats(
                videoCodec = st.videoCodec?.uppercase(Locale.ROOT),
                width = st.width,
                height = st.height,
                frameRate = st.fps.takeIf { it > 0 },
                audioCodec = st.audioCodec?.uppercase(Locale.ROOT),
                audioChannels = st.channels,
                sampleRate = st.sampleRate,
                bufferedMs = st.bufferedMs,
                droppedFrames = st.dropped.toInt(),
            )
        }
        vlc?.takeIf { vlcNow }?.let { return it.stats() }
        val v = player.videoFormat
        val a = player.audioFormat
        return PlaybackStats(
            videoCodec = v?.let { codecName(it) },
            width = v?.width?.takeIf { it > 0 } ?: 0,
            height = v?.height?.takeIf { it > 0 } ?: 0,
            frameRate = v?.frameRate?.takeIf { it > 0 } ?: _state.value.frameRate,
            videoBitrate = v?.bitrate?.takeIf { it > 0 },
            audioCodec = a?.let { codecName(it) },
            audioChannels = a?.channelCount?.takeIf { it > 0 } ?: 0,
            sampleRate = a?.sampleRate?.takeIf { it > 0 } ?: 0,
            bufferedMs = player.totalBufferedDuration,
            droppedFrames = player.videoDecoderCounters?.droppedBufferCount ?: 0,
            bandwidthKbps = androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.getSingletonInstance(context).bitrateEstimate / 1000,
        )
    }

    private fun codecName(f: Format): String =
        (f.codecs?.substringBefore('.')?.takeIf { it.isNotBlank() } ?: f.sampleMimeType?.substringAfter('/') ?: "?").uppercase(Locale.ROOT)

    override fun selectAudio(option: TrackOption) {
        if (liteNow) { lite?.selectAudio(option.trackIndex); return }
        if (vlcNow) { vlc?.selectAudio(option.trackIndex); return }
        val group = player.currentTracks.groups.getOrNull(option.groupIndex) ?: return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex.takeIf { it < group.length } ?: return))
            .build()
    }

    override fun selectText(option: TrackOption?) {
        if (liteNow) return
        if (vlcNow) { vlc?.selectText(option?.trackIndex); return }
        val builder = player.trackSelectionParameters.buildUpon()
        if (option == null) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            val group = player.currentTracks.groups.getOrNull(option.groupIndex) ?: return
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex.takeIf { it < group.length } ?: return))
        }
        player.trackSelectionParameters = builder.build()
    }

    override fun bindView(view: VideoLayerView) {
        boundView = view
        // Vivate: VLC keeps the picture's shape itself where that already fits (full screen, the TV guide), and fills
        // its window where it doesn't (a phone held upright), as the video layer works out from where it's shown.
        view.onPlayerFitsChanged = { fits -> vlc?.fillWindow = !fits }
        vlc?.fillWindow = !view.playerFits
        when (out) {
            Out.VLC -> vlc?.attach(view.surface)
            Out.LITE -> lite?.setSurfaceHolder(view.surface.holder)
            Out.MEDIA3 -> view.player = player
        }
        // Vivate: a new surface after the app was in the background needs the picture put back on it.
        view.onSurfaceCreated = {
            when (out) {
                Out.VLC -> vlc?.reattach(view.surface)
                Out.LITE -> lite?.setSurfaceHolder(view.surface.holder)
                Out.MEDIA3 -> player.setVideoSurfaceView(view.surface)
            }
        }
    }

    private fun options(type: Int): List<TrackOption> {
        val out = ArrayList<TrackOption>()
        player.currentTracks.groups.forEachIndexed { gi, group ->
            if (group.type != type) return@forEachIndexed
            for (ti in 0 until group.length) {
                if (!group.isTrackSupported(ti)) continue
                val f = group.getTrackFormat(ti)
                val name = f.label ?: if (isClosedCaptions(f)) "CC" else f.language?.let { Locale.forLanguageTag(it).displayLanguage.takeIf(String::isNotBlank) } ?: "Track ${out.size + 1}"
                val label = when (type) {
                    C.TRACK_TYPE_AUDIO -> listOfNotNull(name, audioBadge(f)).joinToString(" · ")
                    C.TRACK_TYPE_VIDEO -> listOfNotNull(
                        "${f.width} × ${f.height}".takeIf { f.width > 0 && f.height > 0 },
                        f.bitrate.takeIf { it > 0 }?.let { "%.1f Mbps".format(Locale.ROOT, it / 1_000_000f) },
                    ).joinToString(" · ").ifBlank { "Track ${out.size + 1}" }
                    else -> name
                }
                out += TrackOption(gi, ti, label, group.isTrackSelected(ti), f.language)
            }
        }
        return out
    }

    private fun Tracks.selectedFormat(type: Int): Format? {
        for (group in groups) {
            if (group.type != type) continue
            for (i in 0 until group.length) if (group.isTrackSelected(i)) return group.getTrackFormat(i)
        }
        return null
    }

    private fun httpStatus(error: PlaybackException): Int? {
        var t: Throwable? = error
        while (t != null) {
            if (t is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) return t.responseCode
            t = t.cause
        }
        return null
    }

    companion object {
        private const val LIVE_REJOIN_MS = 30_000L
        /** Live channels get a seek bar only when the provider keeps at least this much to rewind. */
        private const val MIN_REWIND_MS = 2 * 60_000L
        private const val LIVE_EDGE_MS = 10_000L
        private const val BUSY_NOTICE = "Your account is busy on another device — waiting for it to free up…"

        private val EXTRACTORS = DefaultExtractorsFactory()
            .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS)
            .setConstantBitrateSeekingEnabled(true)
            // Closed captions ride inside the video, and IPTV streams seldom announce them: offer them anyway, as
            // ExoPlayer once did (Reddit, 5 Dec 2026). A channel without any shows nothing when they are chosen.
            .setTsSubtitleFormats(listOf(Format.Builder().setSampleMimeType(MimeTypes.APPLICATION_CEA608).build()))

        /**
         * Tiviate Mod: without FLAG_ALLOW_NON_IDR_KEYFRAMES. Starting a stream on a picture that isn't a full (IDR)
         * keyframe is fine for software decoders, but hardware ones (Amlogic: Chromecast with Google TV and many
         * boxes) can freeze a few seconds in. Playback now starts at the next real keyframe instead.
         */
        /** Tiviate Mod: no new frame on screen for this long while playing = frozen. */
        private const val FREEZE_MS = 6_000L
        private const val STARTUP_FREEZE_MS = 12_000L
        private const val STARTUP_FRAMES = 100L

        private val EXTRACTORS_HARDWARE = DefaultExtractorsFactory()
            .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS)
            .setConstantBitrateSeekingEnabled(true)

        private val SOFTWARE_FIRST = MediaCodecSelector { mimeType, secure, tunneling ->
            MediaCodecUtil.getDecoderInfos(mimeType, secure, tunneling).sortedBy { it.hardwareAccelerated }
        }

        fun audioBadge(f: Format): String? {
            val codec = when (f.sampleMimeType) {
                MimeTypes.AUDIO_AAC -> "AAC"
                MimeTypes.AUDIO_AC3 -> "Dolby Digital"
                MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Digital+"
                MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD -> "DTS"
                MimeTypes.AUDIO_MPEG -> "MP3"
                MimeTypes.AUDIO_MPEG_L2 -> "MP2"
                MimeTypes.AUDIO_OPUS -> "Opus"
                else -> null
            }
            val channels = when (f.channelCount) {
                1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 8 -> "7.1"; Format.NO_VALUE -> null; else -> "${f.channelCount}ch"
            }
            return listOfNotNull(codec, channels).joinToString(" ").ifEmpty { null }
        }
    }
}

/**
 * Audio sync: the picture follows the audio clock, so reporting the clock [offsetUs] ahead shows
 * pictures sooner, which makes the sound come later. Unknown positions pass through.
 */
internal fun shiftAudioClock(positionUs: Long, offsetUs: Long): Long =
    if (positionUs == AudioSink.CURRENT_POSITION_NOT_SET) positionUs else (positionUs + offsetUs).coerceAtLeast(0)

private fun isEnglish(language: String?) = language?.lowercase()?.let { it == "en" || it == "eng" || it.startsWith("en-") } == true

/** Subtitles on by default? Only for English sound, when the setting is on and "for all channels" is not deciding. */
internal fun autoSubtitles(audioLanguage: String?, enabled: Boolean, forAll: Boolean): Boolean =
    enabled && !forAll && isEnglish(audioLanguage)

internal fun isClosedCaptions(f: Format): Boolean =
    listOf(f.sampleMimeType, f.codecs).any { it == MimeTypes.APPLICATION_CEA608 || it == MimeTypes.APPLICATION_CEA708 }

/** Which subtitle track: English first, then one without a language; none otherwise. */
internal fun pickSubtitle(languages: List<String?>): Int? =
    languages.indexOfFirst(::isEnglish).takeIf { it >= 0 } ?: languages.indexOfFirst { it == null || it == "und" }.takeIf { it >= 0 }

/**
 * Tiviate Mod: the most video the player may hold in memory: low-RAM devices 32 MB, 2 GB boxes 48 MB,
 * 3-4 GB (Google TV Streamer) 96 MB, more 160 MB. Still 30+ seconds of HD on any of them.
 */
internal fun bufferByteCap(context: Context): Int {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager ?: return 48 * 1024 * 1024
    val info = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
    val totalMb = info.totalMem / (1024L * 1024L)
    val mb = when {
        am.isLowRamDevice -> 32
        totalMb <= 2_300L -> 48
        totalMb <= 4_300L -> 96
        else -> 160
    }
    return mb * 1024 * 1024
}

/**
 * Tiviate Mod: a video renderer that never switches a running hardware decoder to a new surface: it releases the
 * decoder and starts it again there (Media3's workaround for devices known to get MediaCodec.setOutputSurface wrong).
 */
@OptIn(UnstableApi::class)
internal class SurfaceSafeVideoRenderer(builder: androidx.media3.exoplayer.video.MediaCodecVideoRenderer.Builder) :
    androidx.media3.exoplayer.video.MediaCodecVideoRenderer(builder) {
    override fun codecNeedsSetOutputSurfaceWorkaround(name: String): Boolean = true

}

/**
 * Owner's report #1987 (film, AC-3 5.1, Google TV Streamer): with passthrough off the sink only claims stereo, the box's
 * Dolby decoder handed it 6 channels, and the film played silent until the player was changed. Everything with more than
 * two channels is mixed down to stereo here (Android channel order: L R C LFE BL BR SL SR).
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun stereoDownmix(): androidx.media3.common.audio.ChannelMixingAudioProcessor {
    val mixer = androidx.media3.common.audio.ChannelMixingAudioProcessor()
    val c = 0.7071f
    // Per input channel: (to left, to right).
    val layouts = mapOf(
        1 to listOf(1f to 1f),
        2 to listOf(1f to 0f, 0f to 1f),
        3 to listOf(1f to 0f, 0f to 1f, c to c),
        4 to listOf(1f to 0f, 0f to 1f, c to 0f, 0f to c),
        5 to listOf(1f to 0f, 0f to 1f, c to c, c to 0f, 0f to c),
        6 to listOf(1f to 0f, 0f to 1f, c to c, 0f to 0f, c to 0f, 0f to c),
        7 to listOf(1f to 0f, 0f to 1f, c to c, 0f to 0f, c to 0f, 0f to c, 0.5f to 0.5f),
        8 to listOf(1f to 0f, 0f to 1f, c to c, 0f to 0f, c to 0f, 0f to c, c to 0f, 0f to c),
    )
    for ((count, rows) in layouts) {
        // Scaled so a loud scene can't clip once everything lands on two speakers.
        val gain = 1f / maxOf(rows.sumOf { it.first.toDouble() }, 1.0).toFloat()
        val coefficients = FloatArray(count * 2)
        rows.forEachIndexed { input, (l, r) -> coefficients[input * 2] = l * gain; coefficients[input * 2 + 1] = r * gain }
        runCatching { mixer.putChannelMixingMatrix(androidx.media3.common.audio.ChannelMixingMatrix(count, 2, coefficients)) }
    }
    return mixer
}
