package app.tiviate.ui.player

import android.app.Activity
import android.graphics.RectF
import android.view.WindowManager
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import app.tiviate.data.DisplayMode
import app.tiviate.player.PlaybackEngine
import app.tiviate.player.VideoLayerView

/**
 * Tiviate Mod: the video, on its own layer ([VideoLayerView]). The layer fills the screen and keeps its size; the
 * picture is moved and scaled into [box] (in root pixels) by display mode and zoom, so the hardware decoder's
 * surface never changes size while it plays.
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoSurface(
    engine: PlaybackEngine, mode: DisplayMode, zoomPercent: Int, videoWidth: Int, videoHeight: Int, box: Rect,
    modifier: Modifier = Modifier, blackOnSwitch: Boolean = false,
) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    AndroidView(
        modifier = modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() },
        factory = { context -> VideoLayerView(context).also { engine.bindView(it) } },
        update = { layer ->
            layer.blackOnSwitch = blackOnSwitch
            if (box.width >= 1f && box.height >= 1f) {
                val frame = videoFrame(mode, zoomPercent, Math.round(box.width), Math.round(box.height), videoWidth, videoHeight)
                val left = box.left - origin.x + (box.width - frame.width) / 2f
                val top = box.top - origin.y + (box.height - frame.height) / 2f
                layer.place(
                    RectF(left, top, left + frame.width, top + frame.height),
                    RectF(box.left - origin.x, box.top - origin.y, box.right - origin.x, box.bottom - origin.y),
                )
            }
        },
        // Detach from the shared player when this layer goes away.
        onRelease = { it.player = null },
    )
}

/**
 * Keeps the TV from dimming or starting its screen saver while [on]: while something plays, on whichever screen
 * shows it (one switch, so moving between screens can't turn it off). Android TV asks apps not to do this while paused.
 */
@Composable
fun KeepScreenOn(on: Boolean) {
    val activity = LocalContext.current as? Activity
    DisposableEffect(activity, on) {
        if (on) activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
}
