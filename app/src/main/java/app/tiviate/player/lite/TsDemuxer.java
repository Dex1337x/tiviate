package app.tiviate.player.lite;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * MPEG-TS, as IPTV channels send it: finds the programme's video and sound (PAT, PMT), puts their PES packets back
 * together and hands out whole video pictures and single audio frames with continuous times in microseconds
 * (the 33-bit clock's wrap and the provider's jumps are smoothed out). Only the chosen video and audio are read.
 */
public final class TsDemuxer {
    public static final int KIND_VIDEO = 1;
    public static final int KIND_AUDIO = 2;
    public static final int KIND_OTHER = 3;

    /** One elementary stream of the programme. */
    public static final class Track {
        public final int pid;
        public final int kind;
        /** avc, hevc, mpeg2, aac, ac3, eac3, mp1, mp2, mp3, latm, dts, or "other". */
        public final String codec;
        public final String language;

        Track(int pid, int kind, String codec, String language) {
            this.pid = pid;
            this.kind = kind;
            this.codec = codec;
            this.language = language;
        }

        @Override public String toString() { return pid + ":" + codec + (language != null ? "(" + language + ")" : ""); }
    }

    public interface Listener {
        /** The programme's streams (again when the provider changes them). */
        void onTracks(List<Track> tracks);
        /** A whole video picture (Annex B) or one audio frame. [data] is only valid during the call. */
        void onSample(Track track, byte[] data, int offset, int length, long timeUs, boolean keyframe);
    }

    private final Listener listener;
    private final byte[] carry = new byte[188];
    private int carryLen;
    private int pmtPid = -1;
    private int pmtVersion = -1;
    private final Map<Integer, Section> sections = new HashMap<>();
    private List<Track> tracks = Collections.emptyList();
    private int videoPid = -1;
    private int audioPid = -1;
    private Pes video;
    private Pes audio;
    private AudioFramer framer;
    private final Timeline videoTime = new Timeline(3600);
    private final Timeline audioTime = new Timeline(1920);
    /** Bytes read, packets that failed sync (for the stats). */
    public long bytes;
    public int syncLosses;

    public TsDemuxer(Listener listener) {
        this.listener = listener;
    }

    public List<Track> tracks() { return tracks; }

    /** Which streams to read (-1: none). Choosing another audio stream starts it fresh. */
    public void select(int videoPid, int audioPid) {
        if (videoPid != this.videoPid) { this.videoPid = videoPid; video = videoPid >= 0 ? new Pes(videoPid) : null; videoTime.reset(); }
        if (audioPid != this.audioPid) {
            this.audioPid = audioPid;
            audio = audioPid >= 0 ? new Pes(audioPid) : null;
            audioTime.reset();
            framer = null;
            Track t = find(audioPid);
            if (t != null) {
                int c = "aac".equals(t.codec) ? AudioFramer.AAC : "ac3".equals(t.codec) ? AudioFramer.AC3
                    : "eac3".equals(t.codec) ? AudioFramer.EAC3 : t.codec.startsWith("mp") ? AudioFramer.MPEG : 0;
                if (c != 0) {
                    final Track track = t;
                    framer = new AudioFramer(c, (d, off, l, time, info) -> {
                        lastAudioFormat = info;
                        listener.onSample(track, d, off, l, time, true);
                    });
                }
            }
        }
    }

    /** The format of the last audio frame handed out (sample rate, channels, AAC config). */
    public volatile AudioFramer.AudioFormatInfo lastAudioFormat;

    public Track find(int pid) {
        for (Track t : tracks) if (t.pid == pid) return t;
        return null;
    }

    /** Bytes as they come from the network, in any pieces. */
    public void feed(byte[] data, int offset, int length) {
        bytes += length;
        int p = offset;
        int end = offset + length;
        // A packet split over two reads.
        if (carryLen > 0) {
            int need = 188 - carryLen;
            if (end - p < need) {
                System.arraycopy(data, p, carry, carryLen, end - p);
                carryLen += end - p;
                return;
            }
            System.arraycopy(data, p, carry, carryLen, need);
            p += need;
            carryLen = 0;
            if ((carry[0] & 0xFF) == 0x47) packet(carry, 0);
        }
        while (end - p >= 188) {
            if ((data[p] & 0xFF) != 0x47 || (end - p >= 376 && (data[p + 188] & 0xFF) != 0x47)) {
                // Lost sync: find the next place where packets line up again.
                syncLosses++;
                p++;
                while (end - p >= 188 && !((data[p] & 0xFF) == 0x47 && (end - p < 376 || (data[p + 188] & 0xFF) == 0x47))) p++;
                continue;
            }
            packet(data, p);
            p += 188;
        }
        if (end - p > 0) {
            System.arraycopy(data, p, carry, 0, end - p);
            carryLen = end - p;
        }
    }

    /** The stream ended (or the link is closing): hands out the picture still being collected. */
    public void flush() {
        if (video != null) video.finish();
        emitPendingVideo();
        if (audio != null) audio.finish();
    }

    private void packet(byte[] b, int p) {
        boolean start = (b[p + 1] & 0x40) != 0;
        int pid = ((b[p + 1] & 0x1F) << 8) | (b[p + 2] & 0xFF);
        int afc = (b[p + 3] >> 4) & 0x03;
        if ((afc & 1) == 0) return; // no payload
        int payload = p + 4;
        if ((afc & 2) != 0) payload += 1 + (b[p + 4] & 0xFF);
        int end = p + 188;
        if (payload >= end) return;
        if (pid == 0 || pid == pmtPid) {
            psi(pid, b, payload, end, start);
        } else if (video != null && pid == videoPid) {
            video.add(b, payload, end, start);
        } else if (audio != null && pid == audioPid) {
            audio.add(b, payload, end, start);
        }
    }

    // ---- PAT / PMT ----

    private static final class Section {
        byte[] data = new byte[1024];
        int len;
        int need = -1;
    }

    private void psi(int pid, byte[] b, int p, int end, boolean start) {
        Section s = sections.get(pid);
        if (s == null) { s = new Section(); sections.put(pid, s); }
        if (start) {
            int pointer = b[p] & 0xFF;
            p += 1 + pointer;
            s.len = 0;
            s.need = -1;
            if (p >= end) return;
        } else if (s.need < 0) {
            return; // waiting for a section start
        }
        int n = end - p;
        if (s.len + n > s.data.length) s.data = java.util.Arrays.copyOf(s.data, Math.max(s.data.length * 2, s.len + n));
        System.arraycopy(b, p, s.data, s.len, n);
        s.len += n;
        if (s.need < 0 && s.len >= 3) s.need = 3 + (((s.data[1] & 0x0F) << 8) | (s.data[2] & 0xFF));
        if (s.need > 0 && s.len >= s.need) {
            if (pid == 0) pat(s.data, s.need); else pmt(s.data, s.need);
            s.need = -1;
            s.len = 0;
        }
    }

    private void pat(byte[] d, int len) {
        if ((d[0] & 0xFF) != 0x00) return;
        for (int i = 8; i + 4 <= len - 4; i += 4) {
            int program = ((d[i] & 0xFF) << 8) | (d[i + 1] & 0xFF);
            int pid = ((d[i + 2] & 0x1F) << 8) | (d[i + 3] & 0xFF);
            if (program != 0) {
                if (pid != pmtPid) { pmtPid = pid; pmtVersion = -1; }
                return;
            }
        }
    }

    private void pmt(byte[] d, int len) {
        if ((d[0] & 0xFF) != 0x02) return;
        int version = (d[5] >> 1) & 0x1F;
        if (version == pmtVersion) return;
        pmtVersion = version;
        int infoLen = ((d[10] & 0x0F) << 8) | (d[11] & 0xFF);
        int i = 12 + infoLen;
        List<Track> out = new ArrayList<>();
        while (i + 5 <= len - 4) {
            int type = d[i] & 0xFF;
            int pid = ((d[i + 1] & 0x1F) << 8) | (d[i + 2] & 0xFF);
            int esLen = ((d[i + 3] & 0x0F) << 8) | (d[i + 4] & 0xFF);
            int descStart = i + 5;
            int descEnd = Math.min(descStart + esLen, len - 4);
            String language = null;
            boolean ac3 = false, eac3 = false, dts = false, sub = false;
            String registration = null;
            for (int k = descStart; k + 2 <= descEnd; ) {
                int tag = d[k] & 0xFF;
                int l = d[k + 1] & 0xFF;
                if (k + 2 + l > descEnd) break;
                if (tag == 0x0A && l >= 3) language = new String(d, k + 2, 3, java.nio.charset.StandardCharsets.ISO_8859_1).trim();
                else if (tag == 0x6A) ac3 = true;
                else if (tag == 0x7A) eac3 = true;
                else if (tag == 0x7B) dts = true;
                else if (tag == 0x56 || tag == 0x59) sub = true;
                else if (tag == 0x05 && l >= 4) registration = new String(d, k + 2, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
                k += 2 + l;
            }
            String codec;
            int kind;
            switch (type) {
                case 0x01: case 0x02: codec = "mpeg2"; kind = KIND_VIDEO; break;
                case 0x1B: codec = "avc"; kind = KIND_VIDEO; break;
                case 0x24: codec = "hevc"; kind = KIND_VIDEO; break;
                case 0x0F: codec = "aac"; kind = KIND_AUDIO; break;
                case 0x11: codec = "latm"; kind = KIND_AUDIO; break;
                case 0x03: case 0x04: codec = "mp2"; kind = KIND_AUDIO; break; // layer told apart by the frames
                case 0x81: codec = "ac3"; kind = KIND_AUDIO; break;
                case 0x87: codec = "eac3"; kind = KIND_AUDIO; break;
                case 0x06:
                    if (eac3 || "EAC3".equals(registration)) { codec = "eac3"; kind = KIND_AUDIO; }
                    else if (ac3 || "AC-3".equals(registration)) { codec = "ac3"; kind = KIND_AUDIO; }
                    else if (dts) { codec = "dts"; kind = KIND_AUDIO; }
                    else { codec = sub ? "subtitles" : "other"; kind = KIND_OTHER; }
                    break;
                default: codec = "other"; kind = KIND_OTHER; break;
            }
            if ("HEVC".equals(registration) && kind == KIND_OTHER) { codec = "hevc"; kind = KIND_VIDEO; }
            out.add(new Track(pid, kind, codec, language));
            i = descStart + esLen;
        }
        tracks = Collections.unmodifiableList(out);
        listener.onTracks(tracks);
    }

    // ---- PES ----

    private final class Pes {
        final int pid;
        byte[] data = new byte[64 * 1024];
        int len;
        int expected; // whole PES length when stated (0 = until the next start)
        long pts = -1;
        long dts = -1;
        boolean collecting;

        Pes(int pid) { this.pid = pid; }

        void add(byte[] b, int p, int end, boolean start) {
            if (start) {
                finish();
                if (end - p < 9 || b[p] != 0 || b[p + 1] != 0 || b[p + 2] != 1) return;
                int pesLen = ((b[p + 4] & 0xFF) << 8) | (b[p + 5] & 0xFF);
                int flags = (b[p + 7] & 0xFF) >> 6;
                int hdrLen = b[p + 8] & 0xFF;
                pts = (flags & 2) != 0 && end - p >= 14 ? timestamp(b, p + 9) : -1;
                dts = flags == 3 && end - p >= 19 ? timestamp(b, p + 14) : -1;
                int dataStart = p + 9 + hdrLen;
                expected = pesLen == 0 ? 0 : pesLen - 3 - hdrLen;
                len = 0;
                collecting = true;
                if (dataStart < end) append(b, dataStart, end);
            } else if (collecting) {
                append(b, p, end);
            }
            if (collecting && expected > 0 && len >= expected) finish();
        }

        private void append(byte[] b, int from, int to) {
            int n = to - from;
            if (len + n > data.length) data = java.util.Arrays.copyOf(data, Math.max(data.length * 2, len + n));
            System.arraycopy(b, from, data, len, n);
            len += n;
        }

        void finish() {
            if (!collecting) return;
            collecting = false;
            int n = expected > 0 ? Math.min(len, expected) : len;
            if (n <= 0) return;
            if (this == video) videoSample(this, n); else audioSample(this, n);
        }
    }

    private static long timestamp(byte[] b, int p) {
        return (((long) (b[p] & 0x0E)) << 29) | ((b[p + 1] & 0xFF) << 22) | (((b[p + 2] & 0xFE)) << 14) |
            ((b[p + 3] & 0xFF) << 7) | ((b[p + 4] & 0xFE) >> 1);
    }

    private int videoCodec() {
        Track t = find(videoPid);
        if (t == null) return 0;
        switch (t.codec) {
            case "avc": return Nal.AVC;
            case "hevc": return Nal.HEVC;
            case "mpeg2": return Nal.MPEG2;
            default: return 0;
        }
    }

    /** A picture's data whose PES had no time of its own: it belongs to the picture before (split pictures). */
    private byte[] pendingVideo = new byte[0];
    private int pendingLen;
    private long pendingTime = Long.MIN_VALUE;

    private void videoSample(Pes pes, int n) {
        if (pes.pts < 0) {
            if (pendingTime == Long.MIN_VALUE) return; // nothing to join it to
            ensurePending(pendingLen + n);
            System.arraycopy(pes.data, 0, pendingVideo, pendingLen, n);
            pendingLen += n;
            return;
        }
        emitPendingVideo();
        // Decode order runs on DTS (B-frames' PTS go back and forth): jumps are judged on it.
        long dtsRaw = pes.dts >= 0 ? pes.dts : pes.pts;
        long dtsOut = videoTime.map(dtsRaw);
        long ptsOut = dtsOut + Timeline.wrapDelta(pes.pts - dtsRaw);
        ensurePending(n);
        System.arraycopy(pes.data, 0, pendingVideo, 0, n);
        pendingLen = n;
        pendingTime = ptsOut * 100 / 9;
    }

    private void ensurePending(int size) {
        if (pendingVideo.length < size) pendingVideo = java.util.Arrays.copyOf(pendingVideo, Math.max(size, pendingVideo.length * 2));
    }

    private void emitPendingVideo() {
        if (pendingTime == Long.MIN_VALUE || pendingLen == 0) return;
        Track t = find(videoPid);
        int codec = videoCodec();
        if (t != null && codec != 0) {
            Nal.Unit u = Nal.scan(codec, pendingVideo, pendingLen);
            lastVideoUnit = u;
            listener.onSample(t, pendingVideo, 0, pendingLen, pendingTime, u.keyframe);
        }
        pendingLen = 0;
        pendingTime = Long.MIN_VALUE;
    }

    /** What the last video picture handed out contained (parameter sets, keyframe), for the player. */
    public Nal.Unit lastVideoUnit;

    private void audioSample(Pes pes, int n) {
        if (framer == null) return;
        long time = pes.pts >= 0 ? audioTime.map(pes.pts) * 100 / 9 : Long.MIN_VALUE;
        framer.feed(pes.data, 0, n, time);
    }

    /**
     * One stream's 90 kHz clock made continuous: the 33-bit wrap (every 26.5 hours) is unwrapped, and a jump of
     * more than [JUMP] (a provider switching its source) is joined on as if one picture or frame later.
     */
    static final class Timeline {
        static final long WRAP = 1L << 33;
        static final long JUMP = 3 * 90_000L;
        private long last = Long.MIN_VALUE;
        private long lastOut;
        private long offset;
        private long step;
        private final long defaultStep;

        Timeline(long defaultStep) { this.defaultStep = defaultStep; this.step = defaultStep; }

        void reset() { last = Long.MIN_VALUE; offset = 0; step = defaultStep; }

        static long wrapDelta(long d) {
            d %= WRAP;
            if (d > WRAP / 2) d -= WRAP;
            if (d < -WRAP / 2) d += WRAP;
            return d;
        }

        long map(long raw) {
            if (last == Long.MIN_VALUE) {
                last = raw;
                lastOut = raw;
                offset = 0;
                return raw;
            }
            long d = wrapDelta(raw - (last % WRAP));
            long ext = last + d;
            long out = ext + offset;
            long moved = out - lastOut;
            if (moved > JUMP || moved < -JUMP) {
                offset += lastOut + step - out;
                out = lastOut + step;
            } else if (moved > 0 && moved < 90_000) {
                step = moved;
            }
            last = ext;
            lastOut = out;
            return out;
        }
    }
}
