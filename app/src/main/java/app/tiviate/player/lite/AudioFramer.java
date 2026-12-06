package app.tiviate.player.lite;

import java.util.ArrayDeque;

/**
 * Cuts an audio stream (as it comes out of the PES packets) into single frames, one per decoder input buffer, each
 * with its own time. A frame may start in one PES packet and end in the next; frames after the first in a packet
 * get times counted on from the packet's.
 */
final class AudioFramer {
    static final int AAC = 1;
    static final int AC3 = 2;
    static final int EAC3 = 3;
    static final int MPEG = 4;

    interface Sink {
        void onFrame(byte[] data, int offset, int length, long timeUs, AudioFormatInfo format);
    }

    /** What a frame header says. */
    static final class AudioFormatInfo {
        final int sampleRate;
        final int channels;
        final int samplesPerFrame;
        /** MPEG audio layer (1, 2, 3); 0 for others. */
        final int layer;
        /** AAC: the AudioSpecificConfig for the decoder's csd-0. */
        final byte[] aacConfig;

        AudioFormatInfo(int sampleRate, int channels, int samplesPerFrame, int layer, byte[] aacConfig) {
            this.sampleRate = sampleRate;
            this.channels = channels;
            this.samplesPerFrame = samplesPerFrame;
            this.layer = layer;
            this.aacConfig = aacConfig;
        }

        boolean sameAs(AudioFormatInfo o) {
            return o != null && o.sampleRate == sampleRate && o.channels == channels && o.layer == layer &&
                java.util.Arrays.equals(o.aacConfig, aacConfig);
        }
    }

    private final int codec;
    private final Sink sink;
    private byte[] buf = new byte[16 * 1024];
    private int len;
    /** Where in [buf] a PES packet's data began, and its time. */
    private final ArrayDeque<long[]> marks = new ArrayDeque<>();
    private long nextTimeUs = Long.MIN_VALUE;
    /** Bytes dropped from the front of [buf] so far (marks are in these absolute positions). */
    private long consumed;
    private boolean synced;

    AudioFramer(int codec, Sink sink) {
        this.codec = codec;
        this.sink = sink;
    }

    void reset() {
        len = 0;
        marks.clear();
        nextTimeUs = Long.MIN_VALUE;
        consumed = 0;
        synced = false;
    }

    /** One PES packet's payload; [timeUs] is its time, or Long.MIN_VALUE when it has none. */
    void feed(byte[] data, int offset, int length, long timeUs) {
        if (timeUs != Long.MIN_VALUE) marks.addLast(new long[] {consumed + len, timeUs});
        if (len + length > buf.length) {
            byte[] bigger = new byte[Math.max(buf.length * 2, len + length)];
            System.arraycopy(buf, 0, bigger, 0, len);
            buf = bigger;
        }
        System.arraycopy(data, offset, buf, len, length);
        len += length;
        drain();
    }

    private void drain() {
        int p = 0;
        while (len - p >= 8) {
            int[] header = header(buf, p, len);
            if (header == null) { synced = false; p++; continue; } // not a frame start: look further (lost sync)
            int frameLen = header[0];
            if (len - p < frameLen) break; // the rest comes with the next packet
            // After losing sync, a frame counts only when the next one starts right after it (no false starts in noise).
            if (!synced) {
                if (len - p < frameLen + 8) break;
                if (header(buf, p + frameLen, len) == null) { p++; continue; }
                synced = true;
            }
            AudioFormatInfo info = info(buf, p);
            if (info == null) { p++; continue; }
            // The time of the packet this frame starts in, when the frame is the packet's first; else counted on.
            long abs = consumed + p;
            Long markTime = null;
            while (!marks.isEmpty() && marks.peekFirst()[0] <= abs) markTime = marks.pollFirst()[1];
            long time = markTime != null ? markTime : nextTimeUs;
            if (time != Long.MIN_VALUE) {
                int hdr = codec == AAC ? header[1] : 0; // AAC goes to the decoder without its ADTS header
                sink.onFrame(buf, p + hdr, frameLen - hdr, time, info);
                nextTimeUs = time + info.samplesPerFrame * 1_000_000L / info.sampleRate;
            }
            p += frameLen;
        }
        if (p > 0) {
            System.arraycopy(buf, p, buf, 0, len - p);
            len -= p;
            consumed += p;
        }
    }

    /** {frame length, header length} when a valid frame header of this codec starts at [p]; else null. */
    private int[] header(byte[] b, int p, int end) {
        switch (codec) {
            case AAC: {
                if ((b[p] & 0xFF) != 0xFF || (b[p + 1] & 0xF6) != 0xF0) return null; // sync, layer 0
                int frameLen = ((b[p + 3] & 0x03) << 11) | ((b[p + 4] & 0xFF) << 3) | ((b[p + 5] & 0xE0) >> 5);
                int hdr = (b[p + 1] & 0x01) == 1 ? 7 : 9;
                int sfi = (b[p + 2] >> 2) & 0x0F;
                if (frameLen <= hdr || sfi > 12) return null;
                return new int[] {frameLen, hdr};
            }
            case AC3:
            case EAC3: {
                if ((b[p] & 0xFF) != 0x0B || (b[p + 1] & 0xFF) != 0x77) return null;
                int size = ac3FrameSize(b, p);
                return size > 0 ? new int[] {size, 0} : null;
            }
            case MPEG: {
                int size = mpegFrameSize(b, p);
                return size > 0 ? new int[] {size, 0} : null;
            }
            default:
                return null;
        }
    }

    private static final int[] AAC_RATES = {96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350};

    private AudioFormatInfo info(byte[] b, int p) {
        switch (codec) {
            case AAC: {
                int profile = (b[p + 2] >> 6) & 0x03;
                int sfi = (b[p + 2] >> 2) & 0x0F;
                int ch = ((b[p + 2] & 0x01) << 2) | ((b[p + 3] >> 6) & 0x03);
                int blocks = (b[p + 6] & 0x03) + 1;
                int aot = profile + 1;
                byte[] asc = {(byte) ((aot << 3) | (sfi >> 1)), (byte) (((sfi & 1) << 7) | (ch << 3))};
                return new AudioFormatInfo(AAC_RATES[sfi], ch == 7 ? 8 : Math.max(ch, 1), 1024 * blocks, 0, asc);
            }
            case AC3:
            case EAC3: {
                int bsid = (b[p + 5] & 0xFF) >> 3;
                if (bsid > 10) { // E-AC-3
                    int fscod = (b[p + 4] & 0xFF) >> 6;
                    int rate, blocks;
                    if (fscod == 3) {
                        int fscod2 = (b[p + 4] >> 4) & 0x03;
                        rate = fscod2 == 0 ? 24000 : fscod2 == 1 ? 22050 : 16000;
                        blocks = 6;
                    } else {
                        rate = fscod == 0 ? 48000 : fscod == 1 ? 44100 : 32000;
                        int code = (b[p + 4] >> 4) & 0x03;
                        blocks = code == 0 ? 1 : code == 1 ? 2 : code == 2 ? 3 : 6;
                    }
                    int acmod = (b[p + 4] >> 1) & 0x07;
                    int lfe = b[p + 4] & 0x01;
                    return new AudioFormatInfo(rate, ACMOD_CHANNELS[acmod] + lfe, 256 * blocks, 0, null);
                }
                int fscod = (b[p + 4] & 0xFF) >> 6;
                int rate = fscod == 0 ? 48000 : fscod == 1 ? 44100 : 32000;
                BitReader r = new BitReader(b, p + 6, 2);
                int acmod = r.bits(3);
                if ((acmod & 1) != 0 && acmod != 1) r.skip(2); // centre mix level
                if ((acmod & 4) != 0) r.skip(2); // surround mix level
                if (acmod == 2) r.skip(2); // Dolby Surround mode
                int lfe = r.bits(1);
                return new AudioFormatInfo(rate, ACMOD_CHANNELS[acmod] + lfe, 1536, 0, null);
            }
            case MPEG: {
                int version = (b[p + 1] >> 3) & 0x03;
                int layerBits = (b[p + 1] >> 1) & 0x03;
                int layer = 4 - layerBits;
                int sri = (b[p + 2] >> 2) & 0x03;
                int rate = MPEG_RATES[sri] / (version == 3 ? 1 : version == 2 ? 2 : 4);
                int mode = (b[p + 3] >> 6) & 0x03;
                int samples = layer == 1 ? 384 : (layer == 3 && version != 3) ? 576 : 1152;
                return new AudioFormatInfo(rate, mode == 3 ? 1 : 2, samples, layer, null);
            }
            default:
                return null;
        }
    }

    private static final int[] ACMOD_CHANNELS = {2, 1, 2, 3, 3, 4, 4, 5};
    private static final int[] AC3_BITRATES = {32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384, 448, 512, 576, 640};

    /** Bytes in the AC-3 / E-AC-3 frame starting at [p] (its 0B 77 sync word), or 0. */
    static int ac3FrameSize(byte[] b, int p) {
        int bsid = (b[p + 5] & 0xFF) >> 3;
        if (bsid > 10 && bsid <= 16) {
            int words = (((b[p + 2] & 0x07) << 8) | (b[p + 3] & 0xFF)) + 1;
            return words * 2;
        }
        if (bsid > 10) return 0;
        int fscod = (b[p + 4] & 0xFF) >> 6;
        int code = b[p + 4] & 0x3F;
        if (fscod == 3 || code >= 38) return 0;
        int kbps = AC3_BITRATES[code / 2];
        switch (fscod) {
            case 0: return kbps * 2 * 2;
            case 1: return (kbps * 1000 * 1536 / 44100 / 16 + (code & 1)) * 2;
            default: return kbps * 3 * 2;
        }
    }

    private static final int[] MPEG_RATES = {44100, 48000, 32000};
    private static final int[][] MPEG1_KBPS = {
        {0, 32, 64, 96, 128, 160, 192, 224, 256, 288, 320, 352, 384, 416, 448}, // layer I
        {0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384},    // layer II
        {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320},     // layer III
    };
    private static final int[][] MPEG2_KBPS = {
        {0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256},    // layer I
        {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160},         // layers II and III
        {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160},
    };

    /** Bytes in the MPEG audio frame starting at [p], or 0 when no valid header starts there. */
    static int mpegFrameSize(byte[] b, int p) {
        if ((b[p] & 0xFF) != 0xFF || (b[p + 1] & 0xE0) != 0xE0) return 0;
        int version = (b[p + 1] >> 3) & 0x03;
        int layerBits = (b[p + 1] >> 1) & 0x03;
        int bri = (b[p + 2] >> 4) & 0x0F;
        int sri = (b[p + 2] >> 2) & 0x03;
        if (version == 1 || layerBits == 0 || bri == 0 || bri == 15 || sri == 3) return 0;
        int layer = 4 - layerBits;
        int kbps = (version == 3 ? MPEG1_KBPS : MPEG2_KBPS)[layer - 1][bri];
        int rate = MPEG_RATES[sri] / (version == 3 ? 1 : version == 2 ? 2 : 4);
        int pad = (b[p + 2] >> 1) & 0x01;
        if (layer == 1) return (12 * kbps * 1000 / rate + pad) * 4;
        if (layer == 3 && version != 3) return 72 * kbps * 1000 / rate + pad;
        return 144 * kbps * 1000 / rate + pad;
    }
}
