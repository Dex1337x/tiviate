package app.tiviate.player.lite;

/** What a video stream's own headers say about its picture: size and the shape of its pixels. */
final class VideoInfo {
    final int width;
    final int height;
    /** Pixel width / height (anamorphic SD 16:9 is about 1.42); 1 for square pixels. */
    final float pixelRatio;

    VideoInfo(int width, int height, float pixelRatio) {
        this.width = width;
        this.height = height;
        this.pixelRatio = pixelRatio > 0 ? pixelRatio : 1f;
    }

    @Override public String toString() { return width + "x" + height + " par " + pixelRatio; }
}
