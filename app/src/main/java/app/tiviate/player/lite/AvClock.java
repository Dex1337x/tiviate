package app.tiviate.player.lite;

/**
 * The playback clock: which stream time is on screen now. It runs on the system's monotonic clock (so pictures are
 * released evenly spaced, never in jerks), and is steered gently towards where the sound really is, from the audio
 * output's own timestamps. A jump of more than [HARD_US] snaps it there; smaller drifts are taken out by running at
 * most [MAX_RATE_CHANGE] faster or slower, which nobody can see or hear. When the sound's position stops moving
 * while it should (a broken audio timestamp on some TV boxes), the clock keeps running on its own: the picture
 * never freezes because of the sound.
 */
final class AvClock {
    static final long HARD_US = 150_000;
    static final double MAX_RATE_CHANGE = 0.005;
    /** While settling (the first 2 s), any error over this snaps the clock to the sound. */
    static final long SETTLE_US = 15_000;

    private boolean started;
    private boolean paused;
    private long baseUs;
    private long baseNs;
    private double rate = 1.0;
    private long pausedAtNs;
    /** When the clock (re)started: for its first 2 s it follows the sound tightly, then gently. */
    private long startedAtNs;
    /** The last audio report, to notice a stuck audio position. */
    private long lastAudioUs = Long.MIN_VALUE;
    private long lastAudioNs;
    private long audioStuckSinceNs = -1;
    int resyncs;
    boolean audioIgnored;

    synchronized boolean started() { return started; }

    synchronized void start(long mediaUs, long nowNs) {
        started = true;
        paused = false;
        baseUs = mediaUs;
        baseNs = nowNs;
        rate = 1.0;
        startedAtNs = nowNs;
    }

    synchronized void reset() {
        started = false;
        paused = false;
        rate = 1.0;
        lastAudioUs = Long.MIN_VALUE;
        audioStuckSinceNs = -1;
        audioIgnored = false;
    }

    /** The stream time at [nowNs] (System.nanoTime()); Long.MIN_VALUE before the start. */
    synchronized long mediaUs(long nowNs) {
        if (!started) return Long.MIN_VALUE;
        long at = paused ? pausedAtNs : nowNs;
        return baseUs + (long) ((at - baseNs) / 1000.0 * rate);
    }

    /** When (System.nanoTime()) the stream time [mediaUs] is due. */
    synchronized long nanoFor(long mediaUs) {
        return baseNs + (long) ((mediaUs - baseUs) * 1000.0 / rate);
    }

    synchronized boolean paused() { return paused; }

    synchronized void pause(long nowNs) {
        if (!started || paused) return;
        paused = true;
        pausedAtNs = nowNs;
    }

    synchronized void resume(long nowNs) {
        if (!started || !paused) return;
        baseNs += nowNs - pausedAtNs;
        paused = false;
        lastAudioUs = Long.MIN_VALUE;
        audioStuckSinceNs = -1;
    }

    /** The sound at [mediaUs] is (was) heard at [atNs]. */
    synchronized void audio(long mediaUs, long atNs) {
        if (!started) { start(mediaUs, atNs); return; }
        if (paused) return;
        // A position that stays put while time goes on: the timestamp is broken, not the sound.
        if (lastAudioUs != Long.MIN_VALUE && atNs - lastAudioNs > 100_000_000L && mediaUs - lastAudioUs < (atNs - lastAudioNs) / 4000) {
            if (audioStuckSinceNs < 0) audioStuckSinceNs = lastAudioNs;
            if (atNs - audioStuckSinceNs > 400_000_000L) audioIgnored = true;
            lastAudioUs = mediaUs;
            lastAudioNs = atNs;
            return;
        }
        if (audioStuckSinceNs >= 0) { audioStuckSinceNs = -1; audioIgnored = false; }
        lastAudioUs = mediaUs;
        lastAudioNs = atNs;
        long clockUs = mediaUs(atNs);
        long err = mediaUs - clockUs; // + = the sound is ahead of the clock
        boolean settling = atNs - startedAtNs < 2_000_000_000L;
        if (Math.abs(err) > (settling ? SETTLE_US : HARD_US)) {
            if (!settling) resyncs++;
            long keep = startedAtNs;
            start(mediaUs, atNs);
            if (settling) startedAtNs = keep;
            return;
        }
        // Re-anchor at this instant (no jump), then run a touch faster or slower to take the drift out over ~2 s.
        baseUs = clockUs;
        baseNs = atNs;
        double change = Math.max(-MAX_RATE_CHANGE, Math.min(MAX_RATE_CHANGE, err / 2_000_000.0));
        rate = 1.0 + change;
    }

    synchronized double rate() { return rate; }
}
