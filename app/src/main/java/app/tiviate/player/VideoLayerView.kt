package app.tiviate.player

import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.SubtitleView
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Tiviate Mod: the video layer, built the way TiviMate and Televizo show live TV. One SurfaceView, made once, that
 * fills the screen and is never resized while it plays. Where the picture goes (fullscreen, the guide preview,
 * display mode and zoom) is set by moving and scaling it ([place]), which the display hardware does for free and
 * which never touches the decoder's buffers. Resizing the surface under a running hardware decoder is what froze
 * the picture on Google TV boxes (the sound went on): the old layer resized it on every frame of the guide glide
 * and whenever a channel's picture size arrived.
 *
 * No PlayerView: just the surface, subtitles and a black cover for "black screen while switching".
 */
@OptIn(UnstableApi::class)
class VideoLayerView(context: Context) : FrameLayout(context) {
    val surface = SurfaceView(context)

    /**
     * Vivate: called each time the surface is (re)created, e.g. when Tiviate comes back from the background on Google TV.
     * The player has to be given the new surface again, or the picture stays black until the app restarts.
     */
    var onSurfaceCreated: (() -> Unit)? = null

    init {
        surface.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) { onSurfaceCreated?.invoke() }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}
            override fun surfaceDestroyed(holder: SurfaceHolder) {}
        })
    }

    private val subtitles = SubtitleView(context)
    private val shutter = View(context)
    private var picture: RectF? = null
    private var box: RectF? = null

    /**
     * Vivate: "Small video windows: resize the picture". A small picture (the guide preview, the channel list window)
     * gets the surface's real size and place once it has stopped moving, as on older boxes, instead of the full-size
     * surface scaled down: some boxes showed only part of the channel there. While it moves it is scaled as usual.
     */
    var realSizeWhenSmall = false
        set(value) {
            if (field == value) return
            field = value
            removeCallbacks(settle)
            if (value) postDelayed(settle, SETTLE_MS) else apply(real = OLD_ANDROID)
        }
    /** The surface has its real size and place now (not scaled). */
    private var realSized = false

    /**
     * Vivate: the picture's place has the layer's own shape and is shown whole (Fit, no zoom), so a player that keeps
     * the picture's shape inside its window (VLC) can do so itself; elsewhere it fills its window and is shaped here.
     */
    var playerFits = true
        set(value) {
            if (field == value) return
            field = value
            onPlayerFitsChanged?.invoke(value)
        }
    var onPlayerFitsChanged: ((Boolean) -> Unit)? = null

    /** "Black screen while switching": cover the old channel's last picture until the new one shows. */
    var blackOnSwitch = false
        set(value) {
            field = value
            if (!value) shutter.visibility = GONE
        }

    var player: Player? = null
        set(value) {
            if (field === value) return
            field?.let { old -> runCatching { old.removeListener(listener); old.clearVideoSurfaceView(surface) } }
            field = value
            subtitles.setCues(emptyList())
            value?.let { p ->
                p.setVideoSurfaceView(surface)
                p.addListener(listener)
                subtitles.setCues(p.currentCues.cues)
            }
        }

    private val listener = object : Player.Listener {
        override fun onCues(cueGroup: CueGroup) = subtitles.setCues(cueGroup.cues)
        override fun onRenderedFirstFrame() { shutter.visibility = GONE }
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (blackOnSwitch) shutter.visibility = VISIBLE
        }
    }

    init {
        isFocusable = false
        clipChildren = true
        setBackgroundColor(Color.TRANSPARENT)
        surface.pivotX = 0f
        surface.pivotY = 0f
        addView(surface, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        shutter.setBackgroundColor(Color.BLACK)
        shutter.visibility = GONE
        addView(shutter, LayoutParams(0, 0))
        // Subtitles follow the TV's caption style (Settings → Accessibility → Captions).
        subtitles.setUserDefaultStyle()
        subtitles.setUserDefaultTextSize()
        addView(subtitles, LayoutParams(0, 0))
    }

    /** Shows the picture in [picture], cut to [box] (both in this view's pixels). Moves and scales only. */
    fun place(picture: RectF, box: RectF) {
        // Vivate: whole pixels, so tiny float changes from the layout don't move the picture back and forth.
        val pic = RectF(picture.left.roundToInt().toFloat(), picture.top.roundToInt().toFloat(), picture.right.roundToInt().toFloat(), picture.bottom.roundToInt().toFloat())
        val bx = RectF(box.left.roundToInt().toFloat(), box.top.roundToInt().toFloat(), box.right.roundToInt().toFloat(), box.bottom.roundToInt().toFloat())
        if (pic == this.picture && bx == this.box) return
        this.picture = pic
        this.box = bx
        removeCallbacks(settle)
        // Vivate: before Android 10 a SurfaceView's place is updated a frame or more after the screen around it,
        // so moving it with the menus made the small picture wobble (Fire TV Stick). There it moves once the
        // menus have settled.
        if (OLD_ANDROID) {
            postDelayed(settle, SETTLE_MS)
            return
        }
        if (realSizeWhenSmall && isSmall(pic)) {
            // Already its real size (e.g. the picture size arrived): one resize once it settles, never full size
            // and back in between. Otherwise glide there scaled, then take the real size.
            if (!realSized) apply(real = false)
            postDelayed(settle, SETTLE_MS)
        } else apply(real = false)
    }

    private fun isSmall(p: RectF) = width > 0 && p.width() < width * 0.9f
    private val settle = Runnable { apply(real = OLD_ANDROID || (realSizeWhenSmall && picture?.let(::isSmall) == true)) }
    private val OLD_ANDROID = android.os.Build.VERSION.SDK_INT < 29

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        apply(real = OLD_ANDROID || realSized)
    }

    private fun apply(real: Boolean) {
        val p = picture ?: return
        val b = box ?: return
        val w = width
        val h = height
        if (w <= 0 || h <= 0 || p.width() <= 0f || p.height() <= 0f) return
        var sx = p.width() / w
        var sy = p.height() / h
        if (!real) {
            // Full size again (after a real-size small picture): the surface fills the layer and is scaled.
            val lp = surface.layoutParams as LayoutParams
            if (lp.width != LayoutParams.MATCH_PARENT || lp.height != LayoutParams.MATCH_PARENT || lp.leftMargin != 0 || lp.topMargin != 0) {
                lp.width = LayoutParams.MATCH_PARENT; lp.height = LayoutParams.MATCH_PARENT; lp.leftMargin = 0; lp.topMargin = 0
                surface.layoutParams = lp
            }
        }
        realSized = real
        if (real) {
            // Vivate: before Android 10 a scaled SurfaceView is drawn one way by the display hardware and another by
            // the GPU, and the box switches between them whenever anything on screen redraws: the small picture
            // shook by a pixel or two (Fire TV Stick). There the surface is given its real size and place instead.
            val lp = surface.layoutParams as LayoutParams
            val nw = p.width().roundToInt(); val nh = p.height().roundToInt(); val nl = p.left.roundToInt(); val nt = p.top.roundToInt()
            if (lp.width != nw || lp.height != nh || lp.leftMargin != nl || lp.topMargin != nt) {
                lp.width = nw; lp.height = nh; lp.leftMargin = nl; lp.topMargin = nt
                surface.layoutParams = lp
            }
            surface.scaleX = 1f; surface.scaleY = 1f; surface.translationX = 0f; surface.translationY = 0f
            sx = 1f; sy = 1f
        } else {
            surface.pivotX = 0f
            surface.pivotY = 0f
            surface.scaleX = sx
            surface.scaleY = sy
            surface.translationX = p.left
            surface.translationY = p.top
        }
        // Zoomed past its place: keep the picture inside it (in the surface's own, unscaled pixels).
        val l = max(p.left, b.left)
        val t = max(p.top, b.top)
        val r = min(p.right, b.right)
        val bt = min(p.bottom, b.bottom)
        val clip = Rect(((l - p.left) / sx).roundToInt(), ((t - p.top) / sy).roundToInt(), ((r - p.left) / sx).roundToInt(), ((bt - p.top) / sy).roundToInt())
        val fullW = if (real) p.width().roundToInt() else w
        val fullH = if (real) p.height().roundToInt() else h
        if (clip.left <= 0 && clip.top <= 0 && clip.right >= fullW && clip.bottom >= fullH) {
            if (surface.clipBounds != null) surface.clipBounds = null
        } else if (surface.clipBounds != clip) {
            surface.clipBounds = clip
        }
        // Subtitles and the black cover sit on the part of the picture that shows.
        val vl = max(0f, l)
        val vt = max(0f, t)
        val vr = min(w.toFloat(), r)
        val vb = min(h.toFloat(), bt)
        fit(subtitles, vl, vt, vr, vb)
        fit(shutter, vl, vt, vr, vb)
    }

    private companion object { const val SETTLE_MS = 150L }

    private fun fit(v: View, l: Float, t: Float, r: Float, b: Float) {
        val lp = v.layoutParams as LayoutParams
        val nw = max(0, (r - l).roundToInt())
        val nh = max(0, (b - t).roundToInt())
        val nl = l.roundToInt()
        val nt = t.roundToInt()
        if (lp.width == nw && lp.height == nh && lp.leftMargin == nl && lp.topMargin == nt) return
        lp.width = nw
        lp.height = nh
        lp.leftMargin = nl
        lp.topMargin = nt
        v.layoutParams = lp
    }
}
