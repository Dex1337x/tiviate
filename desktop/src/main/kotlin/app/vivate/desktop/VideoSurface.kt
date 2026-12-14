package app.vivate.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.embedded.EmbeddedMediaPlayer
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.BufferFormat
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.BufferFormatCallback
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.RenderCallback
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.format.RV32BufferFormat
import java.nio.ByteBuffer

/**
 * Vivate Desktop: a libVLC player whose frames are drawn by Vivate itself. The old way (VLC's own window placed in
 * the app) stayed black on many PCs while the sound played; here VLC hands over each frame (32-bit, BGRA) and it is
 * shown as an image, so it works wherever the app's own drawing does.
 */
class FramePlayer(factory: MediaPlayerFactory) {
    val mediaPlayer: EmbeddedMediaPlayer = factory.mediaPlayers().newEmbeddedMediaPlayer()
    /** The latest frame, and its size; [frameNo] changes with each frame so the picture redraws. */
    @Volatile var image: ImageBitmap? = null; private set
    var frameNo by mutableStateOf(0L); private set
    @Volatile var videoSize = IntSize.Zero; private set
    @Volatile private var info: ImageInfo? = null

    init {
        val format = object : BufferFormatCallback {
            override fun getBufferFormat(sourceWidth: Int, sourceHeight: Int): BufferFormat {
                videoSize = IntSize(sourceWidth, sourceHeight)
                info = ImageInfo(sourceWidth, sourceHeight, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
                return RV32BufferFormat(sourceWidth, sourceHeight)
            }
            override fun allocatedBuffers(buffers: Array<out ByteBuffer>) {}
        }
        val render = object : RenderCallback {
            override fun display(mediaPlayer: MediaPlayer, nativeBuffers: Array<out ByteBuffer>, bufferFormat: BufferFormat) {
                // Owner's screenshot (14 Dec 2026): "Failed to Image::makeFromBitmap". One bitmap was rewritten here while
                // the window was drawing it; each frame is now its own finished image.
                val i = info ?: return
                val buf = nativeBuffers[0]
                val size = i.width * i.height * 4
                if (buf.capacity() < size) return
                val pixels = ByteArray(size)
                buf.rewind(); buf.get(pixels, 0, size)
                runCatching { org.jetbrains.skia.Image.makeRaster(i, pixels, i.width * 4).toComposeImageBitmap() }
                    .onSuccess { image = it; frameNo++ }
            }
        }
        mediaPlayer.videoSurface().set(factory.videoSurfaces().newVideoSurface(format, render, true))
    }

    fun release() = runCatching { mediaPlayer.controls().stop(); mediaPlayer.release() }
}

/** Draws [p]'s picture, fitted inside the space with black bars (or stretched with [fill]). */
@Composable
fun FrameView(p: FramePlayer, modifier: Modifier, fill: Boolean = false, ratio: Float? = null) {
    val tick = p.frameNo // read: each new frame redraws
    Canvas(modifier) {
        if (tick < 0) return@Canvas
        val img = p.image ?: return@Canvas
        runCatching { drawFitted(img, fill, ratio) }
    }
}

private fun DrawScope.drawFitted(img: ImageBitmap, fill: Boolean, ratio: Float?) {
    // A chosen shape (16:9, 4:3…) draws the picture at that shape instead of its own.
    val w = ratio?.let { img.height * it } ?: img.width.toFloat(); val h = img.height.toFloat()
    if (w <= 0 || h <= 0) return
    val scale = if (fill) 0f else minOf(size.width / w, size.height / h)
    val dw = if (fill) size.width else w * scale
    val dh = if (fill) size.height else h * scale
    drawImage(
        img, srcOffset = IntOffset.Zero, srcSize = IntSize(img.width, img.height),
        dstOffset = IntOffset(((size.width - dw) / 2).toInt(), ((size.height - dh) / 2).toInt()), dstSize = IntSize(dw.toInt(), dh.toInt()),
    )
}
