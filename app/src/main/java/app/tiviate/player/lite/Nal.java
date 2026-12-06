package app.tiviate.player.lite;

import java.io.ByteArrayOutputStream;

/**
 * Looks inside one video access unit (Annex B, as MPEG-TS carries it): is it a picture a decoder can start from,
 * and which parameter sets (the decoder's set-up data) does it carry.
 */
final class Nal {
    private Nal() {}

    static final int AVC = 1;
    static final int HEVC = 2;
    static final int MPEG2 = 3;

    /** The result of [scan]. */
    static final class Unit {
        boolean keyframe;
        /** Parameter sets with their start codes, ready for the decoder's csd buffers (null when absent). */
        byte[] vps, sps, pps;
        /** MPEG-2: the sequence header's picture size and shape. */
        VideoInfo mpeg2Info;
    }

    /** Index just after the next 00 00 01 at or after [from], or -1. */
    static int nextStart(byte[] d, int from, int end) {
        for (int i = from; i + 2 < end; i++) {
            if (d[i + 2] > 1) { i += 2; continue; } // fast skip: no start code can end here
            if (d[i] == 0 && d[i + 1] == 0 && d[i + 2] == 1) return i + 3;
        }
        return -1;
    }

    /** Scans one access unit of [codec] ([d] 0..[len]). */
    static Unit scan(int codec, byte[] d, int len) {
        Unit u = new Unit();
        int p = nextStart(d, 0, len);
        boolean idr = false;
        boolean iSlice = false;
        boolean sequenceHeader = false;
        while (p >= 0 && p < len) {
            int next = nextStart(d, p, len);
            // The unit runs to the next start code (minus its zero bytes) or the end.
            int end = next < 0 ? len : next - 3;
            while (end > p && d[end - 1] == 0) end--;
            if (end <= p) { p = next; continue; }
            switch (codec) {
                case AVC: {
                    int type = d[p] & 0x1F;
                    if (type == 5) idr = true;
                    else if (type == 7) u.sps = withStartCode(d, p, end);
                    else if (type == 8) { if (u.pps == null) u.pps = withStartCode(d, p, end); }
                    else if (type == 1 && !iSlice) iSlice = avcSliceIsIntra(d, p + 1, end);
                    break;
                }
                case HEVC: {
                    int type = (d[p] >> 1) & 0x3F;
                    if (type >= 16 && type <= 23) idr = true; // IRAP: IDR, CRA, BLA
                    else if (type == 32) u.vps = withStartCode(d, p, end);
                    else if (type == 33) u.sps = withStartCode(d, p, end);
                    else if (type == 34) { if (u.pps == null) u.pps = withStartCode(d, p, end); }
                    break;
                }
                case MPEG2: {
                    int code = d[p] & 0xFF;
                    if (code == 0xB3 && end - p >= 5) {
                        sequenceHeader = true;
                        u.mpeg2Info = mpeg2Sequence(d, p + 1);
                    } else if (code == 0x00 && end - p >= 3) {
                        int type = ((d[p + 2] & 0xFF) >> 3) & 0x07;
                        if (type == 1) iSlice = true;
                    }
                    break;
                }
                default:
                    break;
            }
            p = next;
        }
        switch (codec) {
            case AVC: u.keyframe = idr || (u.sps != null && iSlice); break;
            case HEVC: u.keyframe = idr; break;
            case MPEG2: u.keyframe = sequenceHeader && iSlice; break;
            default: break;
        }
        return u;
    }

    private static byte[] withStartCode(byte[] d, int from, int to) {
        byte[] out = new byte[to - from + 4];
        out[3] = 1;
        System.arraycopy(d, from, out, 4, to - from);
        return out;
    }

    /** H.264 slice header: first_mb_in_slice, then slice_type (2 or 7 = I). */
    private static boolean avcSliceIsIntra(byte[] d, int from, int to) {
        try {
            byte[] clean = unescape(d, from, Math.min(to - from, 16));
            BitReader r = new BitReader(clean, 0, clean.length);
            r.ue();
            int type = r.ue();
            return type % 5 == 2;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Removes the emulation-prevention bytes (00 00 03 → 00 00). */
    static byte[] unescape(byte[] d, int off, int len) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(len);
        int zeros = 0;
        for (int i = off; i < off + len; i++) {
            int b = d[i] & 0xFF;
            if (zeros >= 2 && b == 3) { zeros = 0; continue; }
            out.write(b);
            zeros = b == 0 ? zeros + 1 : 0;
        }
        return out.toByteArray();
    }

    private static final int[][] SAR = {
        {0, 0}, {1, 1}, {12, 11}, {10, 11}, {16, 11}, {40, 33}, {24, 11}, {20, 11}, {32, 11},
        {80, 33}, {18, 11}, {15, 11}, {64, 33}, {160, 99}, {4, 3}, {3, 2}, {2, 1},
    };

    /** H.264 SPS (with its start code): the coded picture size after cropping, and the pixel shape. */
    static VideoInfo avcSps(byte[] sps) {
        try {
            byte[] c = unescape(sps, 5, sps.length - 5); // after 00 00 00 01 and the NAL header byte
            BitReader r = new BitReader(c, 0, c.length);
            int profile = r.bits(8);
            r.skip(16); // constraint flags, level
            r.ue(); // sps id
            int chroma = 1;
            boolean separatePlanes = false;
            if (profile == 100 || profile == 110 || profile == 122 || profile == 244 || profile == 44 || profile == 83 ||
                profile == 86 || profile == 118 || profile == 128 || profile == 138 || profile == 139 || profile == 134 || profile == 135) {
                chroma = r.ue();
                if (chroma == 3) separatePlanes = r.flag();
                r.ue(); r.ue(); // bit depths
                r.skip(1);
                if (r.flag()) { // scaling matrices
                    int lists = chroma != 3 ? 8 : 12;
                    for (int i = 0; i < lists; i++) {
                        if (r.flag()) skipScalingList(r, i < 6 ? 16 : 64);
                    }
                }
            }
            r.ue(); // log2_max_frame_num
            int pocType = r.ue();
            if (pocType == 0) {
                r.ue();
            } else if (pocType == 1) {
                r.skip(1);
                r.se(); r.se();
                int n = r.ue();
                for (int i = 0; i < n; i++) r.se();
            }
            r.ue(); // max refs
            r.skip(1);
            int wMbs = r.ue() + 1;
            int hUnits = r.ue() + 1;
            boolean frameOnly = r.flag();
            if (!frameOnly) r.skip(1);
            r.skip(1);
            int width = wMbs * 16;
            int height = (2 - (frameOnly ? 1 : 0)) * hUnits * 16;
            if (r.flag()) { // cropping
                int l = r.ue(), rt = r.ue(), t = r.ue(), b = r.ue();
                int chromaType = separatePlanes ? 0 : chroma;
                int cropX = chromaType == 0 ? 1 : (chromaType == 3 ? 1 : 2);
                int cropY = (chromaType == 0 ? 1 : (chromaType == 1 ? 2 : 1)) * (frameOnly ? 1 : 2);
                width -= (l + rt) * cropX;
                height -= (t + b) * cropY;
            }
            float par = 1f;
            if (r.flag() && r.flag()) { // VUI, aspect ratio info
                int idc = r.bits(8);
                if (idc == 255) {
                    int sw = r.bits(16), sh = r.bits(16);
                    if (sw > 0 && sh > 0) par = (float) sw / sh;
                } else if (idc > 0 && idc < SAR.length) {
                    par = (float) SAR[idc][0] / SAR[idc][1];
                }
            }
            return new VideoInfo(width, height, par);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static void skipScalingList(BitReader r, int size) {
        int last = 8, next = 8;
        for (int j = 0; j < size; j++) {
            if (next != 0) next = (last + r.se() + 256) % 256;
            last = next == 0 ? last : next;
        }
    }

    /** MPEG-2 sequence header (just after its start code): size and display shape. */
    static VideoInfo mpeg2Sequence(byte[] d, int p) {
        int w = ((d[p] & 0xFF) << 4) | ((d[p + 1] & 0xFF) >> 4);
        int h = ((d[p + 1] & 0x0F) << 8) | (d[p + 2] & 0xFF);
        int aspect = (d[p + 3] & 0xFF) >> 4;
        if (w <= 0 || h <= 0) return null;
        float dar;
        switch (aspect) {
            case 2: dar = 4f / 3f; break;
            case 3: dar = 16f / 9f; break;
            case 4: dar = 2.21f; break;
            default: return new VideoInfo(w, h, 1f);
        }
        return new VideoInfo(w, h, dar * h / w);
    }
}
