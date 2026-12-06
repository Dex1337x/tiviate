package app.tiviate.player.lite;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/** Just enough HLS for live TV: pick the best variant, list the media segments (MPEG-TS, not encrypted). */
final class Hls {
    private Hls() {}

    static final class Segment {
        final String uri;
        final long sequence;
        final long durationMs;

        Segment(String uri, long sequence, long durationMs) {
            this.uri = uri;
            this.sequence = sequence;
            this.durationMs = durationMs;
        }
    }

    static final class Media {
        long targetDurationMs = 6_000;
        boolean ended;
        /** Encrypted or fMP4 segments: not for this player. */
        boolean unsupported;
        String unsupportedWhy;
        final List<Segment> segments = new ArrayList<>();
    }

    static boolean isPlaylist(byte[] head, int len) {
        String s = new String(head, 0, Math.min(len, 64), java.nio.charset.StandardCharsets.ISO_8859_1);
        return s.startsWith("#EXTM3U") || s.startsWith("﻿#EXTM3U") || s.startsWith("ï»¿#EXTM3U");
    }

    static boolean isMaster(String text) { return text.contains("#EXT-X-STREAM-INF"); }

    /** The variant with the highest bandwidth (the TV's own connection decides the rest). */
    static String bestVariant(String text, String base) {
        String best = null;
        long bestBw = -1;
        long bw = -1;
        boolean nextIsUri = false;
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                bw = attrLong(line, "BANDWIDTH");
                nextIsUri = true;
            } else if (nextIsUri && !line.isEmpty() && !line.startsWith("#")) {
                if (bw > bestBw || best == null) { best = resolve(base, line); bestBw = bw; }
                nextIsUri = false;
            }
        }
        return best;
    }

    static Media media(String text, String base) {
        Media m = new Media();
        long seq = 0;
        long duration = 0;
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("#EXT-X-TARGETDURATION:")) {
                m.targetDurationMs = (long) (parseDouble(line.substring(22), 6) * 1000);
            } else if (line.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                seq = (long) parseDouble(line.substring(22), 0);
            } else if (line.startsWith("#EXTINF:")) {
                String v = line.substring(8);
                int comma = v.indexOf(',');
                duration = (long) (parseDouble(comma >= 0 ? v.substring(0, comma) : v, 0) * 1000);
            } else if (line.startsWith("#EXT-X-ENDLIST")) {
                m.ended = true;
            } else if (line.startsWith("#EXT-X-KEY")) {
                if (!line.contains("METHOD=NONE")) { m.unsupported = true; m.unsupportedWhy = "encrypted HLS"; }
            } else if (line.startsWith("#EXT-X-MAP")) {
                m.unsupported = true;
                m.unsupportedWhy = "fMP4 HLS";
            } else if (!line.startsWith("#")) {
                String uri = resolve(base, line);
                String path = uri.toLowerCase(java.util.Locale.ROOT);
                int q = path.indexOf('?');
                if (q >= 0) path = path.substring(0, q);
                if (path.endsWith(".mp4") || path.endsWith(".m4s") || path.endsWith(".aac") || path.endsWith(".fmp4")) {
                    m.unsupported = true;
                    m.unsupportedWhy = "non-TS segments";
                }
                m.segments.add(new Segment(uri, seq++, duration));
                duration = 0;
            }
        }
        return m;
    }

    static String resolve(String base, String ref) {
        try {
            return URI.create(base).resolve(ref.replace(" ", "%20")).toString();
        } catch (RuntimeException e) {
            if (ref.contains("://")) return ref;
            int slash = base.lastIndexOf('/');
            return slash >= 0 ? base.substring(0, slash + 1) + ref : ref;
        }
    }

    private static long attrLong(String line, String name) {
        int i = line.indexOf(name + "=");
        if (i < 0) return -1;
        int s = i + name.length() + 1;
        int e = s;
        while (e < line.length() && Character.isDigit(line.charAt(e))) e++;
        try { return Long.parseLong(line.substring(s, e)); } catch (RuntimeException ex) { return -1; }
    }

    private static double parseDouble(String s, double fallback) {
        try { return Double.parseDouble(s.trim()); } catch (RuntimeException e) { return fallback; }
    }
}
