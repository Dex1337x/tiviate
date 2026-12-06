package app.tiviate.player.lite;

import java.util.ArrayDeque;

/**
 * Pictures or audio frames waiting for their decoder. Bounded by time and bytes; the arrays are reused so a long
 * evening of TV makes almost no garbage.
 */
final class SampleQueue {
    static final class Sample {
        byte[] data;
        int length;
        long timeUs;
        boolean keyframe;
        /** Video keyframes: the parameter sets found in it. */
        Nal.Unit unit;
        /** Audio: the frame's format. */
        AudioFramer.AudioFormatInfo audio;
        /** Audio: which audio stream (changes when the viewer picks another). */
        int generation;
    }

    private final ArrayDeque<Sample> queue = new ArrayDeque<>();
    private final ArrayDeque<Sample> spare = new ArrayDeque<>();
    private final long maxDurationUs;
    private final long maxBytes;
    private long bytes;
    private boolean closed;

    SampleQueue(long maxDurationUs, long maxBytes) {
        this.maxDurationUs = maxDurationUs;
        this.maxBytes = maxBytes;
    }

    /** A sample to fill (from the spares when there is one big enough). */
    synchronized Sample obtain(int size) {
        Sample s = spare.pollFirst();
        if (s == null) s = new Sample();
        if (s.data == null || s.data.length < size) s.data = new byte[Math.max(size, 4096) + size / 4];
        s.length = 0;
        s.unit = null;
        s.audio = null;
        s.keyframe = false;
        return s;
    }

    synchronized void recycle(Sample s) {
        if (s != null && spare.size() < 64) spare.addLast(s);
    }

    /** Adds [s], waiting up to [waitMs] while the queue is full. False (and [s] recycled) when it stayed full. */
    synchronized boolean offer(Sample s, long waitMs) throws InterruptedException {
        long until = System.nanoTime() + waitMs * 1_000_000L;
        while (!closed && full()) {
            long left = (until - System.nanoTime()) / 1_000_000L;
            if (left <= 0) { recycle(s); return false; }
            wait(left);
        }
        if (closed) { recycle(s); return false; }
        queue.addLast(s);
        bytes += s.length;
        notifyAll();
        return true;
    }

    private boolean full() {
        if (queue.isEmpty()) return false;
        return bytes >= maxBytes || durationUs() >= maxDurationUs;
    }

    synchronized Sample peek() { return queue.peekFirst(); }

    synchronized Sample poll() {
        Sample s = queue.pollFirst();
        if (s != null) { bytes -= s.length; notifyAll(); }
        return s;
    }

    /** Waits up to [ms] for a sample. */
    synchronized Sample pollWait(long ms) throws InterruptedException {
        if (queue.isEmpty() && !closed) wait(ms);
        return poll();
    }

    /** Drops everything before the next keyframe (or everything, when none is queued). */
    synchronized void dropUntilKeyframe() {
        while (!queue.isEmpty() && !queue.peekFirst().keyframe) recycle(poll());
    }

    synchronized void clear() {
        while (!queue.isEmpty()) recycle(poll());
    }

    synchronized void close() {
        closed = true;
        notifyAll();
    }

    synchronized int size() { return queue.size(); }

    /** Time from the first to the last sample queued. */
    synchronized long durationUs() {
        if (queue.size() < 2) return 0;
        return Math.max(0, queue.peekLast().timeUs - queue.peekFirst().timeUs);
    }
}
