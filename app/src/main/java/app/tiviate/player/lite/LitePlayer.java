package app.tiviate.player.lite;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTimestamp;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;
import android.view.Choreographer;
import android.view.Surface;
import android.view.SurfaceHolder;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Tiviate Lite: a small player made for one thing, live TV over MPEG-TS (plain or HLS), straight onto the box's
 * hardware decoders. Three threads: the reader (network and demuxer), the picture (MediaCodec onto the surface) and
 * the sound (MediaCodec into an AudioTrack). One clock ([AvClock]) runs on the system clock, steered by the sound's
 * real output position; pictures are handed to the display with their exact due time, lined up on the screen's
 * refresh, so motion is even. The decoder's surface is never switched while it plays (a new surface gets a new
 * decoder), and a broken audio timestamp can't stop the picture.
 *
 * Anything it can't play (no decoder for the sound, encrypted HLS, a film) is reported as unsupported, and the app
 * plays that channel with another player.
 */
public final class LitePlayer {
    private static final String TAG = "TiviateLite";

    public interface Events {
        void onPlaying();
        void onBuffering(boolean buffering);
        void onEnded();
        /** [unsupported]: this player can't play the link; another player should. */
        void onError(String message, boolean unsupported);
        void onVideoSize(int width, int height, float pixelRatio);
        void onFrameRate(float fps);
        void onTracks();
    }

    /** For the Stats overlay. */
    public static final class Stats {
        public String videoCodec, audioCodec, videoDecoder, audioDecoder, source;
        public int width, height, channels, sampleRate;
        public float fps;
        public long rendered, dropped, bufferedMs, resyncs;
    }

    /** An audio stream to choose from. */
    public static final class AudioOption {
        public final int pid;
        public final String label;
        public final boolean selected;

        AudioOption(int pid, String label, boolean selected) {
            this.pid = pid;
            this.label = label;
            this.selected = selected;
        }
    }

    private final Handler main;
    private final Events events;
    private SurfaceHolder holder;
    private volatile Surface surface;
    private Session session;
    private volatile long audioOffsetUs;
    private final Vsync vsync = new Vsync();

    public LitePlayer(Events events) {
        this.events = events;
        this.main = new Handler(Looper.getMainLooper());
    }

    // ---------------------------------------------------------------- surface

    private final SurfaceHolder.Callback surfaceCallback = new SurfaceHolder.Callback() {
        @Override public void surfaceCreated(SurfaceHolder h) { surface = h.getSurface(); }
        @Override public void surfaceChanged(SurfaceHolder h, int format, int width, int height) { surface = h.getSurface(); }
        @Override public void surfaceDestroyed(SurfaceHolder h) {
            surface = null;
            Session s = session;
            if (s != null) s.waitForVideoRelease(); // the decoder must let go before the surface goes
        }
    };

    /** The video layer's surface (null to let go of it). */
    public void setSurfaceHolder(SurfaceHolder h) {
        if (holder == h) return;
        if (holder != null) holder.removeCallback(surfaceCallback);
        holder = h;
        surface = null;
        Session s = session;
        if (s != null) s.waitForVideoRelease();
        if (h != null) {
            h.addCallback(surfaceCallback);
            Surface sf = h.getSurface();
            if (sf != null && sf.isValid()) surface = sf;
        }
    }

    /** Sound against picture (+ = sound later), as the app's audio delay setting. */
    public void setAudioOffsetUs(long us) { audioOffsetUs = us; }

    private volatile float volume = 1f;

    /** The player's own volume (gain 0..1), within the box's and the TV's. */
    public void setVolume(float gain) { volume = Math.max(0f, Math.min(1f, gain)); }

    // ---------------------------------------------------------------- control

    /** Plays [url]; [preferredLanguage] picks the sound (ISO 639, may be null). */
    public void play(String url, LiveSource.Opener opener, String preferredLanguage) {
        Session previous = session;
        if (previous != null) previous.stop();
        vsync.start();
        session = new Session(url, opener, preferredLanguage, previous);
        session.begin();
    }

    public void stop() {
        Session s = session;
        session = null;
        if (s != null) s.stop();
        vsync.stop();
    }

    public void release() {
        stop();
        setSurfaceHolder(null);
        vsync.quit();
    }

    public void pause() { Session s = session; if (s != null) s.setPaused(true); }

    public void resume() { Session s = session; if (s != null) s.setPaused(false); }

    public boolean isPlaying() { Session s = session; return s != null && s.playing && !s.paused; }

    /** Stream time on screen, ms from the start of this channel. */
    public long positionMs() {
        Session s = session;
        if (s == null || s.firstUs == Long.MIN_VALUE) return 0;
        long now = s.clock.mediaUs(System.nanoTime());
        return now == Long.MIN_VALUE ? 0 : Math.max(0, (now - s.firstUs) / 1000);
    }

    public Stats stats() { Session s = session; return s != null ? s.stats() : new Stats(); }

    public List<AudioOption> audioOptions() {
        Session s = session;
        if (s == null) return Collections.emptyList();
        List<AudioOption> out = new ArrayList<>();
        for (TsDemuxer.Track t : s.tracksSeen) {
            if (t.kind != TsDemuxer.KIND_AUDIO) continue;
            String label = (t.language != null && !t.language.isEmpty() ? t.language : "Track " + (out.size() + 1)) + " · " + t.codec.toUpperCase(java.util.Locale.ROOT);
            out.add(new AudioOption(t.pid, label, t.pid == s.audioPid));
        }
        return out;
    }

    public void selectAudio(int pid) { Session s = session; if (s != null) s.requestedAudioPid = pid; }

    private void post(Runnable r) { main.post(r); }

    // ---------------------------------------------------------------- decoders

    static String videoMime(String codec) {
        switch (codec) {
            case "avc": return "video/avc";
            case "hevc": return "video/hevc";
            case "mpeg2": return "video/mpeg2";
            default: return null;
        }
    }

    static String audioMime(String codec, int layer) {
        switch (codec) {
            case "aac": return "audio/mp4a-latm";
            case "ac3": return "audio/ac3";
            case "eac3": return "audio/eac3";
            case "mp1": case "mp2": case "mp3":
                return layer == 3 ? "audio/mpeg" : layer == 1 ? "audio/mpeg-L1" : "audio/mpeg-L2";
            default: return null;
        }
    }

    /** Decoders for [mime], hardware ones first. */
    static List<String> decoders(String mime) {
        List<String> hw = new ArrayList<>();
        List<String> sw = new ArrayList<>();
        try {
            for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                if (info.isEncoder()) continue;
                boolean match = false;
                for (String t : info.getSupportedTypes()) if (t.equalsIgnoreCase(mime)) { match = true; break; }
                if (!match) continue;
                String name = info.getName();
                if (name.endsWith(".secure")) continue;
                boolean software = Build.VERSION.SDK_INT >= 29 ? info.isSoftwareOnly()
                    : name.startsWith("OMX.google.") || name.startsWith("c2.android.") || name.startsWith("OMX.ffmpeg.");
                (software ? sw : hw).add(name);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "codec list", e);
        }
        hw.addAll(sw);
        return hw;
    }

    // ---------------------------------------------------------------- vsync

    /** The display's refresh, so a picture's release time can sit just before the refresh that shows it. */
    static final class Vsync implements Choreographer.FrameCallback {
        private HandlerThread thread;
        private Handler handler;
        private volatile boolean running;
        volatile long lastNs;
        volatile long periodNs;

        synchronized void start() {
            if (thread == null) {
                thread = new HandlerThread("TiviateLiteVsync");
                thread.start();
                handler = new Handler(thread.getLooper());
            }
            if (running) return;
            running = true;
            handler.post(() -> Choreographer.getInstance().postFrameCallback(this));
        }

        synchronized void stop() { running = false; }

        synchronized void quit() {
            running = false;
            if (thread != null) thread.quitSafely();
            thread = null;
        }

        @Override public void doFrame(long frameTimeNanos) {
            long last = lastNs;
            if (last > 0) {
                long d = frameTimeNanos - last;
                // A smoothed refresh period (single missed callbacks are ignored).
                if (d > 4_000_000L && d < 50_000_000L) periodNs = periodNs == 0 ? d : (periodNs * 15 + d) / 16;
            }
            lastNs = frameTimeNanos;
            if (running) Choreographer.getInstance().postFrameCallback(this);
        }

        /** [desiredNs] moved to 80% of a refresh period before the refresh nearest to it (as Media3 does). */
        long snap(long desiredNs) {
            long period = periodNs;
            long last = lastNs;
            if (period <= 0 || last <= 0) return desiredNs;
            long k = Math.round((double) (desiredNs - last) / period);
            long vsyncAt = last + k * period;
            return vsyncAt - period * 8 / 10;
        }
    }

    // ---------------------------------------------------------------- one channel

    private final class Session {
        final String url;
        final LiveSource.Opener opener;
        final String preferredLanguage;
        Session previous;
        final AvClock clock = new AvClock();
        final SampleQueue videoQueue = new SampleQueue(4_000_000, 24L * 1024 * 1024);
        final SampleQueue audioQueue = new SampleQueue(4_000_000, 2L * 1024 * 1024);
        volatile boolean stopping;
        volatile boolean paused;
        volatile boolean playing;
        volatile boolean ended;
        volatile List<TsDemuxer.Track> tracksSeen = Collections.emptyList();
        volatile int audioPid = -1;
        volatile int videoPid = -1;
        volatile int requestedAudioPid = -1;
        volatile int audioGeneration;
        volatile String videoCodec, audioCodec, videoDecoderName, audioDecoderName;
        volatile int width, height, channels, sampleRate;
        volatile float fps;
        volatile long rendered, dropped;
        /** The first picture's time (video starts the sound) and the first stream time at all. */
        volatile long videoStartUs = Long.MIN_VALUE;
        volatile long firstUs = Long.MIN_VALUE;
        volatile boolean videoReleased = true;
        final Object videoLock = new Object();
        LiveSource source;
        Thread reader, video, audio;
        boolean errorSent;

        Session(String url, LiveSource.Opener opener, String preferredLanguage, Session previous) {
            this.url = url;
            this.opener = opener;
            this.preferredLanguage = preferredLanguage;
            this.previous = previous;
        }

        void begin() {
            reader = new Thread(this::readLoop, "TiviateLiteReader");
            reader.start();
        }

        void stop() {
            stopping = true;
            LiveSource s = source;
            if (s != null) s.close();
            videoQueue.close();
            audioQueue.close();
            if (reader != null) reader.interrupt();
            if (video != null) video.interrupt();
            if (audio != null) audio.interrupt();
        }

        void join(long ms) {
            long until = System.currentTimeMillis() + ms;
            for (Thread t : new Thread[] {reader, video, audio}) {
                if (t == null) continue;
                long left = until - System.currentTimeMillis();
                if (left <= 0) break;
                try { t.join(left); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
            }
        }

        void setPaused(boolean on) {
            paused = on;
            long now = System.nanoTime();
            if (on) clock.pause(now); else clock.resume(now);
        }

        /** Called on the main thread when the surface goes: the picture thread lets go of its decoder first. */
        void waitForVideoRelease() {
            synchronized (videoLock) {
                long until = System.currentTimeMillis() + 700;
                while (!videoReleased && !stopping) {
                    long left = until - System.currentTimeMillis();
                    if (left <= 0) break;
                    try { videoLock.wait(left); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                }
            }
        }

        void fail(String message, boolean unsupported, Throwable t) {
            if (stopping || errorSent) return;
            errorSent = true;
            Log.w(TAG, message, t);
            post(() -> { if (session == this) events.onError(message, unsupported); });
        }

        Stats stats() {
            Stats st = new Stats();
            st.videoCodec = videoCodec;
            st.audioCodec = audioCodec;
            st.videoDecoder = videoDecoderName;
            st.audioDecoder = audioDecoderName;
            st.width = width;
            st.height = height;
            st.fps = fps;
            st.rendered = rendered;
            st.dropped = dropped;
            st.channels = channels;
            st.sampleRate = sampleRate;
            st.bufferedMs = Math.max(videoQueue.durationUs(), audioQueue.durationUs()) / 1000;
            st.resyncs = clock.resyncs;
            LiveSource s = source;
            st.source = s != null ? s.kind : null;
            return st;
        }

        // ---------------- reader

        void readLoop() {
            // The last channel's decoders must be gone first: TV boxes have only one or two.
            if (previous != null) { previous.join(1_500); previous = null; }
            if (stopping) return;
            LiveSource src = new LiveSource(url, opener);
            source = src;
            final TsDemuxer demuxer = new TsDemuxer(new TsDemuxer.Listener() {
                @Override public void onTracks(List<TsDemuxer.Track> tracks) { chooseTracks(tracks); }
                @Override public void onSample(TsDemuxer.Track track, byte[] data, int offset, int length, long timeUs, boolean keyframe) {
                    queueSample(track, data, offset, length, timeUs, keyframe);
                }
            });
            this.demuxer = demuxer;
            byte[] buf = new byte[64 * 1024];
            try {
                while (!stopping) {
                    int want = requestedAudioPid;
                    if (want >= 0 && want != audioPid) {
                        requestedAudioPid = -1;
                        switchAudio(want);
                    }
                    int n = src.read(buf, 0, buf.length);
                    if (n < 0) break;
                    demuxer.feed(buf, 0, n);
                    if (errorSent) return;
                }
                if (!stopping) {
                    demuxer.flush();
                    ended = true;
                    // Let what is queued play out, then tell the app (live: it reconnects).
                    while (!stopping && (videoQueue.size() > 0 || audioQueue.size() > 0)) Thread.sleep(50);
                    if (!stopping) post(() -> { if (session == this) events.onEnded(); });
                }
            } catch (LiveSource.UnsupportedException e) {
                fail(e.getMessage(), true, null);
            } catch (IOException e) {
                fail("Connection: " + e.getMessage(), false, e);
            } catch (InterruptedException e) {
                // stopping
            } catch (RuntimeException e) {
                fail("Stream: " + e, false, e);
            } finally {
                src.close();
            }
        }

        TsDemuxer demuxer;

        void chooseTracks(List<TsDemuxer.Track> tracks) {
            tracksSeen = tracks;
            TsDemuxer.Track v = null;
            List<TsDemuxer.Track> audios = new ArrayList<>();
            for (TsDemuxer.Track t : tracks) {
                if (t.kind == TsDemuxer.KIND_VIDEO && v == null) v = t;
                if (t.kind == TsDemuxer.KIND_AUDIO) audios.add(t);
            }
            if (v != null) {
                String mime = videoMime(v.codec);
                if (mime == null || decoders(mime).isEmpty()) { fail("No decoder for " + v.codec + " video", true, null); return; }
            }
            TsDemuxer.Track a = null;
            // The preferred language first, then the first one this box can decode.
            for (int pass = 0; pass < 2 && a == null; pass++) {
                for (TsDemuxer.Track t : audios) {
                    if (pass == 0 && (preferredLanguage == null || t.language == null || !t.language.equalsIgnoreCase(preferredLanguage))) continue;
                    if (audioPlayable(t.codec)) { a = t; break; }
                }
            }
            if (!audios.isEmpty() && a == null) { fail("No decoder for " + audios.get(0).codec + " sound", true, null); return; }
            if (v == null && a == null) { fail("Nothing to play in this stream", true, null); return; }
            videoPid = v != null ? v.pid : -1;
            audioPid = a != null ? a.pid : -1;
            videoCodec = v != null ? v.codec : null;
            audioCodec = a != null ? a.codec : null;
            demuxer.select(videoPid, audioPid);
            post(() -> { if (session == this) events.onTracks(); });
            if (v != null && video == null) { video = new Thread(this::videoLoop, "TiviateLiteVideo"); video.setPriority(Thread.MAX_PRIORITY - 1); video.start(); }
            if (a != null && audio == null) { audio = new Thread(this::audioLoop, "TiviateLiteAudio"); audio.setPriority(Thread.MAX_PRIORITY); audio.start(); }
        }

        boolean audioPlayable(String codec) {
            // MPEG audio in TV streams is layer II (MP2), which most boxes have no decoder for: another player then.
            if (codec.startsWith("mp")) return !decoders("audio/mpeg-L2").isEmpty();
            String mime = audioMime(codec, 0);
            return mime != null && !decoders(mime).isEmpty();
        }

        void switchAudio(int pid) {
            TsDemuxer.Track t = demuxer.find(pid);
            if (t == null || t.kind != TsDemuxer.KIND_AUDIO || !audioPlayable(t.codec)) return;
            audioPid = pid;
            audioCodec = t.codec;
            audioGeneration++;
            audioQueue.clear();
            demuxer.select(videoPid, pid);
            if (audio == null) { audio = new Thread(this::audioLoop, "TiviateLiteAudio"); audio.start(); }
        }

        void queueSample(TsDemuxer.Track track, byte[] data, int offset, int length, long timeUs, boolean keyframe) {
            if (firstUs == Long.MIN_VALUE) firstUs = timeUs;
            boolean isVideo = track.kind == TsDemuxer.KIND_VIDEO;
            SampleQueue q = isVideo ? videoQueue : audioQueue;
            SampleQueue.Sample s = q.obtain(length);
            System.arraycopy(data, offset, s.data, 0, length);
            s.length = length;
            s.timeUs = timeUs;
            s.keyframe = keyframe;
            s.generation = audioGeneration;
            if (isVideo) {
                if (keyframe) s.unit = demuxer.lastVideoUnit;
            } else {
                s.audio = demuxer.lastAudioFormat;
            }
            try {
                // A stalled decoder must not stall the other stream: after a short wait the sample is dropped.
                if (!q.offer(s, 300) && isVideo) needVideoKeyframe = true;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        volatile boolean needVideoKeyframe;

        // ---------------- picture

        void videoLoop() {
            try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY); } catch (RuntimeException ignored) { }
            MediaCodec codec = null;
            Surface on = null;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int pending = -1;
            long pendingUs = 0;
            long lastRenderNs = 0;
            long lastOutUs = Long.MIN_VALUE;
            float[] gaps = new float[32];
            int gapCount = 0;
            int lateRun = 0;
            long firstFrameNs = 0;
            try {
                while (!stopping) {
                    Surface now = surface;
                    // No surface, or a new one: the decoder goes (never moved to another surface while it plays).
                    if (codec != null && (now == null || now != on || !now.isValid())) {
                        releaseCodec(codec);
                        codec = null;
                        pending = -1;
                        videoQueue.dropUntilKeyframe();
                        setVideoReleased(true);
                    }
                    if (codec == null) {
                        if (now == null || !now.isValid()) { videoQueue.dropUntilKeyframe(); Thread.sleep(10); continue; }
                        SampleQueue.Sample head = videoQueue.peek();
                        if (head == null) { Thread.sleep(5); continue; }
                        if (!head.keyframe) { videoQueue.poll(); videoQueue.recycle(head); continue; }
                        setVideoReleased(false);
                        codec = openVideo(head, now);
                        if (codec == null) { setVideoReleased(true); fail("No working decoder for " + videoCodec + " video", true, null); return; }
                        on = now;
                        lateRun = 0;
                    }
                    if (needVideoKeyframe) {
                        // Pictures were lost (decoder stalled): start again from the next keyframe.
                        needVideoKeyframe = false;
                        videoQueue.dropUntilKeyframe();
                    }

                    // Feed the decoder.
                    while (!stopping) {
                        SampleQueue.Sample s = videoQueue.peek();
                        if (s == null) break;
                        int in = codec.dequeueInputBuffer(0);
                        if (in < 0) break;
                        videoQueue.poll();
                        ByteBuffer b = codec.getInputBuffer(in);
                        if (b == null || b.capacity() < s.length) {
                            codec.queueInputBuffer(in, 0, 0, s.timeUs, 0);
                            videoQueue.recycle(s);
                            needVideoKeyframe = true;
                            continue;
                        }
                        b.clear();
                        b.put(s.data, 0, s.length);
                        codec.queueInputBuffer(in, 0, s.length, s.timeUs, s.keyframe ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                        videoQueue.recycle(s);
                    }

                    // Take a decoded picture.
                    if (pending < 0) {
                        int out = codec.dequeueOutputBuffer(info, 4_000);
                        if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            videoFormat(codec.getOutputFormat());
                            continue;
                        }
                        if (out < 0) continue;
                        if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) { codec.releaseOutputBuffer(out, false); continue; }
                        pending = out;
                        pendingUs = info.presentationTimeUs;
                        if (lastOutUs != Long.MIN_VALUE) {
                            long gap = pendingUs - lastOutUs;
                            if (gap > 5_000 && gap < 200_000) {
                                gaps[gapCount++ % gaps.length] = gap;
                                if (gapCount == 16 || gapCount % 64 == 0) reportFrameRate(gaps, Math.min(gapCount, gaps.length));
                            }
                        }
                        lastOutUs = pendingUs;
                    }

                    // Show it when it's due.
                    long nowNs = System.nanoTime();
                    if (!clock.started()) {
                        if (videoStartUs == Long.MIN_VALUE) {
                            // The first picture shows at once; the sound starts from it.
                            videoStartUs = pendingUs;
                            codec.releaseOutputBuffer(pending, true);
                            pending = -1;
                            rendered++;
                            lastRenderNs = nowNs;
                            firstFrameNs = nowNs;
                            firstPicture();
                            continue;
                        }
                        // No sound (or it's late): the picture runs the clock.
                        if (audio == null || nowNs - firstFrameNs > 1_500_000_000L) clock.start(pendingUs, nowNs);
                        else { Thread.sleep(2); continue; }
                    }
                    if (paused || clock.paused()) { Thread.sleep(5); continue; }
                    long dueNs = clock.nanoFor(pendingUs) - audioOffsetUs * 1000;
                    long earlyNs = dueNs - nowNs;
                    if (earlyNs > 45_000_000L) {
                        // Early: wait (a little at a time, feeding the decoder meanwhile).
                        Thread.sleep(Math.min(10, (earlyNs - 40_000_000L) / 1_000_000L + 1));
                        continue;
                    }
                    if (earlyNs < -40_000_000L && nowNs - lastRenderNs < 500_000_000L) {
                        // Late: dropped (but at least two pictures a second are shown however late).
                        codec.releaseOutputBuffer(pending, false);
                        dropped++;
                        if (++lateRun > 50) {
                            // Far behind (the decoder can't keep up for a moment): skip ahead to the next keyframe.
                            lateRun = 0;
                            codec.flush();
                            videoQueue.dropUntilKeyframe();
                            pending = -1;
                            continue;
                        }
                    } else {
                        codec.releaseOutputBuffer(pending, vsync.snap(Math.max(dueNs, nowNs)));
                        rendered++;
                        lateRun = 0;
                        lastRenderNs = nowNs;
                    }
                    pending = -1;
                }
            } catch (InterruptedException e) {
                // stopping
            } catch (RuntimeException e) {
                fail("Video decoder: " + e, false, e);
            } finally {
                if (codec != null) releaseCodec(codec);
                setVideoReleased(true);
            }
        }

        void setVideoReleased(boolean released) {
            synchronized (videoLock) {
                videoReleased = released;
                videoLock.notifyAll();
            }
        }

        MediaCodec openVideo(SampleQueue.Sample key, Surface target) {
            String mime = videoMime(videoCodec);
            Nal.Unit u = key.unit;
            int w = 1920, h = 1080;
            VideoInfo vi = null;
            if (u != null && "avc".equals(videoCodec) && u.sps != null) vi = Nal.avcSps(u.sps);
            if (u != null && u.mpeg2Info != null) vi = u.mpeg2Info;
            if (vi != null && vi.width > 0 && vi.height > 0) { w = vi.width; h = vi.height; }
            MediaFormat f = MediaFormat.createVideoFormat(mime, w, h);
            int maxW = Math.max(w, 1920), maxH = Math.max(h, 1080);
            f.setInteger(MediaFormat.KEY_MAX_WIDTH, maxW);
            f.setInteger(MediaFormat.KEY_MAX_HEIGHT, maxH);
            f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, Math.max(2 * 1024 * 1024, maxW * maxH));
            f.setInteger(MediaFormat.KEY_PRIORITY, 0); // real time
            if (u != null) {
                if ("avc".equals(videoCodec) && u.sps != null && u.pps != null) {
                    f.setByteBuffer("csd-0", ByteBuffer.wrap(u.sps));
                    f.setByteBuffer("csd-1", ByteBuffer.wrap(u.pps));
                } else if ("hevc".equals(videoCodec) && u.vps != null && u.sps != null && u.pps != null) {
                    byte[] all = new byte[u.vps.length + u.sps.length + u.pps.length];
                    System.arraycopy(u.vps, 0, all, 0, u.vps.length);
                    System.arraycopy(u.sps, 0, all, u.vps.length, u.sps.length);
                    System.arraycopy(u.pps, 0, all, u.vps.length + u.sps.length, u.pps.length);
                    f.setByteBuffer("csd-0", ByteBuffer.wrap(all));
                }
            }
            final VideoInfo shown = vi;
            if (shown != null) post(() -> { if (session == this) events.onVideoSize(shown.width, shown.height, shown.pixelRatio); });
            width = w;
            height = h;
            pixelRatio = vi != null ? vi.pixelRatio : 1f;
            for (String name : decoders(mime)) {
                MediaCodec c = null;
                try {
                    c = MediaCodec.createByCodecName(name);
                    c.configure(f, target, null, 0);
                    c.start();
                    videoDecoderName = name;
                    Log.i(TAG, "video " + mime + " " + w + "x" + h + " on " + name);
                    return c;
                } catch (IOException | RuntimeException e) {
                    Log.w(TAG, "video decoder " + name + " failed", e);
                    if (c != null) try { c.release(); } catch (RuntimeException ignored) { }
                }
            }
            return null;
        }

        volatile float pixelRatio = 1f;

        void videoFormat(MediaFormat f) {
            int w = f.containsKey(MediaFormat.KEY_WIDTH) ? f.getInteger(MediaFormat.KEY_WIDTH) : width;
            int h = f.containsKey(MediaFormat.KEY_HEIGHT) ? f.getInteger(MediaFormat.KEY_HEIGHT) : height;
            if (f.containsKey("crop-right") && f.containsKey("crop-left")) w = f.getInteger("crop-right") - f.getInteger("crop-left") + 1;
            if (f.containsKey("crop-bottom") && f.containsKey("crop-top")) h = f.getInteger("crop-bottom") - f.getInteger("crop-top") + 1;
            if (w <= 0 || h <= 0) return;
            width = w;
            height = h;
            final int fw = w, fh = h;
            final float par = pixelRatio;
            post(() -> { if (session == this) events.onVideoSize(fw, fh, par); });
        }

        void reportFrameRate(float[] gaps, int n) {
            float[] g = java.util.Arrays.copyOf(gaps, n);
            java.util.Arrays.sort(g);
            float median = g[n / 2];
            if (median <= 0) return;
            float rate = Math.round(1_000_000f / median * 100f) / 100f;
            if (Math.abs(rate - fps) < 0.05f) return;
            fps = rate;
            post(() -> { if (session == this) events.onFrameRate(rate); });
        }

        void firstPicture() {
            playing = true;
            post(() -> { if (session == this) { events.onBuffering(false); events.onPlaying(); } });
        }

        void releaseCodec(MediaCodec c) {
            try { c.stop(); } catch (RuntimeException ignored) { }
            try { c.release(); } catch (RuntimeException ignored) { }
        }

        // ---------------- sound

        void audioLoop() {
            try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO); } catch (RuntimeException ignored) { }
            MediaCodec codec = null;
            AudioTrack track = null;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int generation = -1;
            AudioFramer.AudioFormatInfo format = null;
            String mime = null;
            // Output position → stream time: frames written at each point the times restarted.
            long anchorFrames = 0, anchorUs = Long.MIN_VALUE, framesWritten = 0, expectedUs = Long.MIN_VALUE;
            int outRate = 48000, outChannels = 2;
            boolean trackPlaying = false;
            long lastClockNs = 0;
            long starvedSinceNs = -1;
            boolean buffering = false;
            AudioTimestamp ts = new AudioTimestamp();
            int pendingOut = -1;
            ByteBuffer pendingPcm = null;
            float appliedVolume = -1f;
            outputStarted = false;
            try {
                while (!stopping) {
                    SampleQueue.Sample s = audioQueue.peek();
                    // A new audio stream (or format): new decoder and output.
                    if (s != null && (codec == null || s.generation != generation || (s.audio != null && !s.audio.sameAs(format)))) {
                        if (codec != null) { releaseCodec(codec); codec = null; }
                        format = s.audio;
                        generation = s.generation;
                        if (format == null) { audioQueue.poll(); audioQueue.recycle(s); continue; }
                        mime = audioMime(audioCodec, format.layer);
                        codec = openAudio(mime, format);
                        if (codec == null) { fail("No working decoder for " + audioCodec + " sound", true, null); return; }
                        anchorUs = Long.MIN_VALUE;
                        expectedUs = Long.MIN_VALUE;
                    }
                    if (codec == null) { Thread.sleep(5); continue; }

                    // Before the first picture, wait for it (picture and sound start together); sound older than it goes.
                    if (videoPid >= 0 && videoStartUs == Long.MIN_VALUE && !clock.started()) {
                        long waited = firstUs == Long.MIN_VALUE ? 0 : (audioQueue.durationUs());
                        if (waited < 3_000_000L) {
                            // Keep only the last ~3 s while the video looks for its first keyframe.
                            Thread.sleep(5);
                            continue;
                        }
                    }
                    long start = videoStartUs;
                    if (!trackPlaying && start != Long.MIN_VALUE) {
                        SampleQueue.Sample head = audioQueue.peek();
                        while (head != null && head.timeUs + 30_000 < start) { audioQueue.poll(); audioQueue.recycle(head); head = audioQueue.peek(); }
                    }

                    // Feed.
                    while (!stopping) {
                        SampleQueue.Sample in = audioQueue.peek();
                        if (in == null || in.generation != generation || (in.audio != null && !in.audio.sameAs(format))) break;
                        int idx = codec.dequeueInputBuffer(0);
                        if (idx < 0) break;
                        audioQueue.poll();
                        ByteBuffer b = codec.getInputBuffer(idx);
                        if (b == null || b.capacity() < in.length) { codec.queueInputBuffer(idx, 0, 0, in.timeUs, 0); audioQueue.recycle(in); continue; }
                        b.clear();
                        b.put(in.data, 0, in.length);
                        codec.queueInputBuffer(idx, 0, in.length, in.timeUs, 0);
                        audioQueue.recycle(in);
                    }

                    // Sound still waiting to go into the output from last time.
                    if (pendingOut >= 0) {
                        if (!writePcm(track, pendingPcm)) {
                            if (!trackPlaying && !paused) startOutput(track, anchorUs);
                            trackPlaying = trackPlaying || outputStarted;
                        } else {
                            codec.releaseOutputBuffer(pendingOut, false);
                            pendingOut = -1;
                            pendingPcm = null;
                        }
                        trackPlaying = trackPlaying || outputStarted;
                    }

                    // Take decoded sound.
                    int out = pendingOut >= 0 ? MediaCodec.INFO_TRY_AGAIN_LATER : codec.dequeueOutputBuffer(info, 5_000);
                    if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        MediaFormat of = codec.getOutputFormat();
                        int rate = of.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? of.getInteger(MediaFormat.KEY_SAMPLE_RATE) : format.sampleRate;
                        int ch = of.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? of.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : format.channels;
                        if (track == null || rate != outRate || ch != outChannels) {
                            if (track != null) { releaseTrack(track); track = null; trackPlaying = false; outputStarted = false; }
                            outRate = rate;
                            outChannels = ch;
                            track = openTrack(rate, ch);
                            appliedVolume = -1f;
                            framesWritten = 0;
                            anchorFrames = 0;
                            anchorUs = Long.MIN_VALUE;
                            sampleRate = rate;
                            channels = ch;
                        }
                        continue;
                    }
                    if (out >= 0) {
                        if (track == null) {
                            outRate = format.sampleRate;
                            outChannels = format.channels;
                            track = openTrack(outRate, outChannels);
                            sampleRate = outRate;
                            channels = outChannels;
                        }
                        ByteBuffer pcm = codec.getOutputBuffer(out);
                        int size = info.size;
                        long frameBytes = 2L * outChannels;
                        if (pcm != null && size > 0) {
                            long t = info.presentationTimeUs;
                            // The times restarted (first frame, a gap, a provider jump): a new anchor.
                            if (anchorUs == Long.MIN_VALUE || Math.abs(t - expectedUs) > 60_000) {
                                anchorUs = t;
                                anchorFrames = framesWritten;
                            }
                            long frames = size / frameBytes;
                            framesWritten += frames;
                            expectedUs = t + frames * 1_000_000L / outRate;
                            pcm.position(info.offset);
                            pcm.limit(info.offset + size);
                            // Never a blocking write: a paused or full output must not hold up stop or pause.
                            if (writePcm(track, pcm)) {
                                codec.releaseOutputBuffer(out, false);
                            } else {
                                pendingOut = out;
                                pendingPcm = pcm;
                                // The output's buffer is full before it started: time to start it.
                                if (!trackPlaying && !paused) startOutput(track, anchorUs);
                            }
                        } else {
                            codec.releaseOutputBuffer(out, false);
                        }
                        if (!trackPlaying && !paused && (framesWritten * 1000L / outRate >= 60 || ended)) startOutput(track, anchorUs);
                        trackPlaying = trackPlaying || outputStarted;
                        starvedSinceNs = -1;
                    } else if (trackPlaying && pendingOut < 0 && audioQueue.size() == 0 && !buffering) {
                        // Nothing to play: after a moment, pause everything and wait for the network.
                        long nowNs = System.nanoTime();
                        if (starvedSinceNs < 0) starvedSinceNs = nowNs;
                        else if (nowNs - starvedSinceNs > 250_000_000L && !ended) {
                            buffering = true;
                            track.pause();
                            clock.pause(nowNs);
                            post(() -> { if (session == this) events.onBuffering(true); });
                        }
                    }
                    if (buffering && (audioQueue.durationUs() >= 500_000L || ended || stopping)) {
                        buffering = false;
                        starvedSinceNs = -1;
                        track.play();
                        clock.resume(System.nanoTime());
                        post(() -> { if (session == this) events.onBuffering(false); });
                    }
                    if (pendingOut >= 0 && out < 0) Thread.sleep(trackPlaying && !paused && !buffering ? 2 : 10);

                    // The player's own volume.
                    if (track != null && appliedVolume != volume) {
                        appliedVolume = volume;
                        track.setVolume(appliedVolume);
                    }

                    // Pause and resume.
                    if (track != null && trackPlaying) {
                        boolean isPlaying = track.getPlayState() == AudioTrack.PLAYSTATE_PLAYING;
                        if (paused && isPlaying) track.pause();
                        else if (!paused && !buffering && !isPlaying) track.play();
                    }

                    // Steer the clock with where the sound really is (about 5 times a second).
                    long nowNs = System.nanoTime();
                    boolean due = !clock.started() || nowNs - lastClockNs > 200_000_000L;
                    if (track != null && trackPlaying && !paused && !buffering && anchorUs != Long.MIN_VALUE && due) {
                        lastClockNs = nowNs;
                        if (track.getTimestamp(ts) && ts.framePosition > anchorFrames && ts.nanoTime > outputStartNs) {
                            long us = anchorUs + (ts.framePosition - anchorFrames) * 1_000_000L / outRate;
                            clock.audio(us, ts.nanoTime);
                        } else if (!clock.started() && nowNs - outputStartNs > 500_000_000L) {
                            // No timestamps from this output: start from the play head, with the buffer as delay.
                            long head = track.getPlaybackHeadPosition() & 0xFFFFFFFFL;
                            long us = anchorUs + Math.max(0, head - anchorFrames) * 1_000_000L / outRate;
                            clock.start(us, nowNs + 50_000_000L);
                        }
                    }
                }
            } catch (InterruptedException e) {
                // stopping
            } catch (RuntimeException e) {
                fail("Audio decoder: " + e, false, e);
            } finally {
                if (codec != null) releaseCodec(codec);
                if (track != null) releaseTrack(track);
            }
        }

        /** The audio output has been started (play()), and the clock with it. */
        boolean outputStarted;

        void startOutput(AudioTrack track, long anchorUs) {
            if (track == null || outputStarted || anchorUs == Long.MIN_VALUE) return;
            track.play();
            outputStarted = true;
            outputStartNs = System.nanoTime();
            // The clock starts from the output's first real timestamp (see the steering below).
            if (!playing) firstPicture();
        }

        long outputStartNs;

        /** Writes what fits; true when all of [pcm] went in. */
        boolean writePcm(AudioTrack track, ByteBuffer pcm) {
            while (pcm.remaining() > 0) {
                int w = track.write(pcm, pcm.remaining(), AudioTrack.WRITE_NON_BLOCKING);
                if (w < 0) throw new IllegalStateException("AudioTrack write " + w);
                if (w == 0) return false;
            }
            return true;
        }

        MediaCodec openAudio(String mime, AudioFramer.AudioFormatInfo f) {
            List<String> names = decoders(mime);
            MediaFormat fmt = MediaFormat.createAudioFormat(mime, f.sampleRate, f.channels);
            if (f.aacConfig != null) fmt.setByteBuffer("csd-0", ByteBuffer.wrap(f.aacConfig));
            fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024);
            for (String name : names) {
                MediaCodec c = null;
                try {
                    c = MediaCodec.createByCodecName(name);
                    c.configure(fmt, null, null, 0);
                    c.start();
                    audioDecoderName = name;
                    Log.i(TAG, "audio " + mime + " " + f.sampleRate + " Hz " + f.channels + " ch on " + name);
                    return c;
                } catch (IOException | RuntimeException e) {
                    Log.w(TAG, "audio decoder " + name + " failed", e);
                    if (c != null) try { c.release(); } catch (RuntimeException ignored) { }
                }
            }
            return null;
        }

        AudioTrack openTrack(int rate, int channels) {
            int mask;
            switch (channels) {
                case 1: mask = AudioFormat.CHANNEL_OUT_MONO; break;
                case 4: mask = AudioFormat.CHANNEL_OUT_QUAD; break;
                case 6: mask = AudioFormat.CHANNEL_OUT_5POINT1; break;
                case 8: mask = AudioFormat.CHANNEL_OUT_7POINT1_SURROUND; break;
                default: mask = AudioFormat.CHANNEL_OUT_STEREO; break;
            }
            int min = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT);
            // About 100 ms: enough against hiccups, little enough that the sound follows the picture closely.
            int size = Math.max(min * 2, rate * channels * 2 / 10);
            return new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(size)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        }

        void releaseTrack(AudioTrack t) {
            try { t.pause(); t.flush(); } catch (RuntimeException ignored) { }
            try { t.release(); } catch (RuntimeException ignored) { }
        }
    }
}
