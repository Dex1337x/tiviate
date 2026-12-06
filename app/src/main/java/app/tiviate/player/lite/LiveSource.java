package app.tiviate.player.lite;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;

/**
 * The channel's bytes as one MPEG-TS stream: a plain TS link is read as it comes; an HLS link (live) has its
 * segments fetched one after another, the list reloaded as the provider adds to it.
 */
public final class LiveSource extends InputStream {
    /** An open link. */
    public interface Connection extends Closeable {
        InputStream stream();
        /** The address after redirects (HLS lists name their segments relative to it). */
        String finalUrl();
    }

    /** Opens links with the channel's user agent and headers (the app's HTTP client). */
    public interface Opener {
        Connection open(String url) throws IOException;
    }

    /** The link plays, but not with this player (encrypted or fMP4 HLS, for instance). */
    public static final class UnsupportedException extends IOException {
        public UnsupportedException(String why) { super(why); }
    }

    private final String url;
    private final Opener opener;
    private volatile boolean closed;
    private Connection connection;
    private InputStream in;
    private boolean started;
    private boolean hls;
    private String mediaUrl;
    private long nextSequence = -1;
    private final java.util.ArrayDeque<Hls.Segment> queue = new java.util.ArrayDeque<>();
    private long targetMs = 6_000;
    private boolean ended;
    /** What kind of link it turned out to be (for the stats and the log). */
    public volatile String kind = "?";

    public LiveSource(String url, Opener opener) {
        this.url = url;
        this.opener = opener;
    }

    @Override
    public int read() throws IOException {
        byte[] one = new byte[1];
        int n = read(one, 0, 1);
        return n <= 0 ? -1 : one[0] & 0xFF;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        if (closed) return -1;
        if (!started) start();
        while (true) {
            if (closed) return -1;
            if (in != null) {
                int n = in.read(b, off, len);
                if (n > 0) return n;
                closeConnection();
                if (!hls) return -1;
            }
            if (!nextSegment()) return -1;
        }
    }

    private void start() throws IOException {
        started = true;
        Connection c = opener.open(url);
        connection = c;
        PushbackInputStream peek = new PushbackInputStream(c.stream(), 64);
        byte[] head = new byte[64];
        int n = readFully(peek, head, 64);
        if (n > 0) peek.unread(head, 0, n);
        if (n > 0 && Hls.isPlaylist(head, n)) {
            hls = true;
            kind = "HLS";
            String text = readText(peek);
            String base = c.finalUrl() != null ? c.finalUrl() : url;
            closeConnection();
            if (Hls.isMaster(text)) {
                String variant = Hls.bestVariant(text, base);
                if (variant == null) throw new UnsupportedException("HLS list without variants");
                mediaUrl = variant;
                loadMedia();
            } else {
                mediaUrl = base;
                addSegments(Hls.media(text, base), true);
            }
        } else {
            kind = "TS";
            in = peek;
        }
    }

    private void loadMedia() throws IOException {
        Connection c = opener.open(mediaUrl);
        try {
            String text = readText(c.stream());
            if (c.finalUrl() != null) mediaUrl = c.finalUrl();
            addSegments(Hls.media(text, mediaUrl), nextSequence < 0);
        } finally {
            c.close();
        }
    }

    private void addSegments(Hls.Media m, boolean first) throws IOException {
        if (m.unsupported) throw new UnsupportedException(m.unsupportedWhy);
        targetMs = Math.max(1_000, m.targetDurationMs);
        ended = m.ended;
        java.util.List<Hls.Segment> s = m.segments;
        if (s.isEmpty()) return;
        if (first) {
            // Live: start three segments from the end, as players usually do (VOD lists from the start).
            int from = m.ended ? 0 : Math.max(0, s.size() - 3);
            for (int i = from; i < s.size(); i++) queue.add(s.get(i));
            nextSequence = s.get(s.size() - 1).sequence + 1;
            return;
        }
        for (Hls.Segment seg : s) {
            if (seg.sequence >= nextSequence) {
                queue.add(seg);
                nextSequence = seg.sequence + 1;
            }
        }
        // Fell behind the list (it moved past what we had): carry on from its start.
        if (queue.isEmpty() && s.get(0).sequence > nextSequence) {
            for (Hls.Segment seg : s) queue.add(seg);
            nextSequence = s.get(s.size() - 1).sequence + 1;
        }
    }

    private boolean nextSegment() throws IOException {
        int idle = 0;
        while (queue.isEmpty()) {
            if (ended || closed) return false;
            sleep(Math.max(500, targetMs / 2));
            loadMedia();
            if (queue.isEmpty() && ++idle > 20) throw new IOException("HLS list stopped growing");
        }
        Hls.Segment seg = queue.poll();
        connection = opener.open(seg.uri);
        in = connection.stream();
        return true;
    }

    private void sleep(long ms) throws IOException {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new java.io.InterruptedIOException();
        }
    }

    private static int readFully(InputStream s, byte[] b, int len) throws IOException {
        int n = 0;
        while (n < len) {
            int r = s.read(b, n, len - n);
            if (r < 0) break;
            n += r;
        }
        return n;
    }

    private static String readText(InputStream s) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int r;
        while ((r = s.read(buf)) >= 0) {
            out.write(buf, 0, r);
            if (out.size() > 4 * 1024 * 1024) throw new IOException("list too big");
        }
        return out.toString("UTF-8");
    }

    private void closeConnection() {
        Connection c = connection;
        connection = null;
        in = null;
        if (c != null) try { c.close(); } catch (IOException ignored) { }
    }

    @Override
    public void close() {
        closed = true;
        closeConnection();
    }
}
