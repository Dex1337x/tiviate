package app.vivate.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uk.co.caprica.vlcj.player.component.EmbeddedMediaPlayerComponent

/**
 * Vivate Desktop: multi-view, up to 4 channels at once in a grid (as on Android). Each tile has its own libVLC
 * player; only the picked tile has sound. Channels are added with right-click → Add to multi-view in the list.
 */
object MultiView {
    val channels = mutableStateListOf<Channel>()
    var sound by mutableStateOf(0)
    private val players = HashMap<String, EmbeddedMediaPlayerComponent>()

    fun add(c: Channel): Boolean {
        if (channels.any { it.key == c.key }) return true
        if (channels.size >= 4) return false
        channels += c
        return true
    }

    fun remove(c: Channel) {
        channels.remove(c)
        players.remove(c.key)?.let { runCatching { it.release() } }
        sound = sound.coerceAtMost((channels.size - 1).coerceAtLeast(0))
    }

    fun player(c: Channel, cfg: Config): EmbeddedMediaPlayerComponent? = players[c.key] ?: runCatching {
        Player.component ?: return null // libVLC found and set up by the main player
        EmbeddedMediaPlayerComponent().also { comp ->
            players[c.key] = comp
            comp.mediaPlayer().media().play(c.url, ":network-caching=${cfg.bufferMs}", ":http-user-agent=${c.userAgent ?: Loader.UA}", ":http-reconnect")
        }
    }.getOrNull()

    fun applySound() = channels.forEachIndexed { i, c -> players[c.key]?.mediaPlayer()?.audio()?.isMute = i != sound }

    fun stopAll() { players.values.forEach { runCatching { it.release() } }; players.clear() }
}

@Composable
fun MultiViewScreen(app: AppState) {
    val list = MultiView.channels
    LaunchedEffect(Unit) { Player.stop() }
    // Leaving multi-view stops its tiles (their sound went on behind other screens); they start again on return.
    DisposableEffect(Unit) { onDispose { MultiView.stopAll() } }
    LaunchedEffect(MultiView.sound, list.size) { MultiView.applySound() }
    if (list.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Right-click channels in Live TV and choose Add to multi-view (up to 4).", style = TextStyle(color = C.TextSecondary, fontSize = 16.sp))
        }
        return
    }
    val rows = if (list.size <= 2) 1 else 2
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (r in 0 until rows) {
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (col in 0 until 2) {
                    val i = r * 2 + col
                    val c = list.getOrNull(i) ?: continue
                    Box(Modifier.weight(1f).fillMaxHeight().border(3.dp, if (i == MultiView.sound) C.Accent else Color.Transparent, C.small).background(Color.Black)) {
                        MultiView.player(c, app.config)?.let { comp -> SwingPanel(background = Color.Black, modifier = Modifier.fillMaxSize(), factory = { comp }) }
                        Row(Modifier.align(Alignment.TopStart).background(C.Surface.copy(alpha = 0.85f)).padding(horizontal = 10.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text((if (i == MultiView.sound) "🔊 " else "") + c.name, style = TextStyle(color = C.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold))
                            Text("Sound", Modifier.clickable { MultiView.sound = i }, style = TextStyle(color = C.Accent, fontSize = 14.sp))
                            Text("Remove", Modifier.clickable { MultiView.remove(c) }, style = TextStyle(color = C.TextSecondary, fontSize = 14.sp))
                        }
                    }
                }
            }
        }
    }
}
