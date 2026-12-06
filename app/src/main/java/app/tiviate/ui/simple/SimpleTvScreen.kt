package app.tiviate.ui.simple

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Text
import app.tiviate.data.AppSettings
import app.tiviate.data.Category
import app.tiviate.data.DisplayMode
import app.tiviate.data.NowNext
import app.tiviate.ui.LocalGraph
import app.tiviate.ui.player.PlayerViewModel
import app.tiviate.ui.player.VideoSlot
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Tiviate Mod: simple mode, for older viewers. Only the TV picture, and only a few buttons do anything:
 * Up/Down (and CH+/CH-) change the channel, Left/Right change the volume, OK shows what is on, the number keys pick
 * a channel. No menus, guide or settings. Back five times in a row leaves simple mode (for whoever set it up).
 * Favourites, when there are any, are the channels it goes through; else every channel.
 */
@Composable
fun SimpleTvScreen() {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val vm: PlayerViewModel = viewModel(factory = PlayerViewModel.factory(graph))
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val playback by graph.player.engine.state.collectAsStateWithLifecycle()
    val current by vm.current.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    val category by vm.category.collectAsStateWithLifecycle()
    val favorites by vm.favoriteKeys.collectAsStateWithLifecycle()
    val numberText by vm.numberText.collectAsStateWithLifecycle()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(AppSettings())
    val audio = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    // Everything on screen grows or shrinks with Settings → General → Simple mode size.
    val k = settings.simpleSize.scale
    fun sp(v: Int) = (v * k).sp
    fun dp(v: Int) = (v * k).dp

    LifecycleStartEffect(Unit) {
        vm.ensurePlaying()
        onStopOrDispose { }
    }
    // Only favourites when there are some; else every channel.
    // Its channels: a line-up (Settings → Line-ups), every channel, or the favourites (else every channel).
    val lineupId = settings.simpleChannels.takeIf { it.startsWith("LINEUP:") && settings.lineupsOn }?.removePrefix("LINEUP:")
    val laid by app.tiviate.data.Lineups.applied.collectAsStateWithLifecycle()
    val playlistNow by vm.playlist.collectAsStateWithLifecycle()
    var lineupGroup by remember { mutableStateOf<Pair<Long, String>?>(null) }
    // A section's own numbers (1 to its last channel), shown in the banner: channel key → number.
    var sectionNumbers by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    LaunchedEffect(category, favorites.isEmpty(), settings.simpleChannels, settings.lineupsOn, playlistNow?.id, laid) {
        val pid = playlistNow?.id
        val group = if (lineupId != null && pid != null) app.tiviate.data.Lineups.groupOf(context, pid, lineupId) else null
        lineupGroup = group
        sectionNumbers = if (group != null && pid != null && lineupId != null)
            app.tiviate.data.Lineups.numbersOf(context, pid, lineupId).entries.associate { it.value to it.key } else emptyMap()
        val want = when {
            group != null -> Category.Custom(group.first, group.second)
            settings.simpleChannels == "ALL" -> Category.All
            favorites.isNotEmpty() -> Category.Favorites
            else -> Category.All
        }
        if (category != want) vm.selectCategory(want, save = false)
        // Locked to a line-up: a channel outside it gives way to the line-up's first.
        if (group != null && pid != null) {
            val members = graph.db.organise().memberKeys(group.first).toSet()
            val now = graph.player.current.value
            if (members.isNotEmpty() && (now == null || now.stableKey !in members)) graph.channels.first(pid, want)?.let { vm.tune(it) }
        }
    }
    // Number keys in a line-up: its own numbers (Polsat Box's 1, 2, 3…), or the place in it; others do nothing.
    var typed by remember { mutableStateOf("") }
    var typedJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun lineupDigit(d: Int) {
        typed = (typed + d).takeLast(4)
        typedJob?.cancel()
        typedJob = scope.launch {
            delay(1_500)
            val n = typed.toIntOrNull()
            typed = ""
            val pid = playlistNow?.id ?: return@launch
            val group = lineupGroup ?: return@launch
            val id = lineupId ?: return@launch
            if (n == null) return@launch
            val key = app.tiviate.data.Lineups.numbersOf(context, pid, id)[n]
                ?: graph.channels.list(pid, Category.Custom(group.first, group.second)).getOrNull(n - 1)?.stableKey
                ?: return@launch
            graph.db.channels().byKey(pid, key)?.let { vm.tune(it) } // the banner follows the change
        }
    }

    // What shows: the channel banner (after a change or OK), the volume, the hint for leaving simple mode.
    var infoUntil by remember { mutableLongStateOf(0L) }
    var volumeUntil by remember { mutableLongStateOf(0L) }
    var volume by remember { mutableIntStateOf(0) }
    var hint by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(500) } }
    fun showInfo() { infoUntil = System.currentTimeMillis() + settings.simpleBannerSec.coerceIn(1, 60) * 1_000L }

    // A new channel: show its name.
    LaunchedEffect(current?.stableKey, pending?.stableKey) { if (current != null || pending != null) showInfo() }

    val shown = pending ?: current
    var nowNext by remember { mutableStateOf<NowNext?>(null) }
    LaunchedEffect(shown?.epgRef, now / 60_000) {
        val ref = shown?.epgRef
        nowNext = if (ref == null) null else runCatching { graph.channels.nowNext(listOf(ref))[ref] }.getOrNull()
    }

    // Left/Right: the box's volume when it has its own (or "TV volume" is chosen: a box with fixed volume then sends
    // it to the TV over HDMI-CEC, like the remote); else the player's own volume.
    var ownVolume by remember { mutableIntStateOf(-1) }
    fun changeVolume(up: Boolean) {
        val useSystem = when (settings.simpleVolume) {
            app.tiviate.data.VolumeMode.TV -> true
            app.tiviate.data.VolumeMode.PLAYER -> false
            app.tiviate.data.VolumeMode.AUTO -> !audio.isVolumeFixed
        }
        if (useSystem) {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
            // Fixed volume (HDMI): the TV shows its own volume.
            if (!audio.isVolumeFixed) volumeUntil = System.currentTimeMillis() + 2_500
            return
        }
        val from = if (ownVolume >= 0) ownVolume else settings.playerVolume
        val next = (from + if (up) 5 else -5).coerceIn(0, 100)
        ownVolume = next
        volume = next
        volumeUntil = System.currentTimeMillis() + 2_500
        graph.player.engine.setPlayerVolume(next) // at once; saved below for next time
        scope.launch { graph.settings.update { it.copy(playerVolume = next) } }
    }

    // Back five times in a row: simple mode off. Fewer: nothing happens (just the channel's name).
    val backs = remember { ArrayList<Long>() }
    BackHandler(enabled = true) {
        val t = SystemClock.uptimeMillis()
        backs.removeAll { t - it > 4_000 }
        backs += t
        when {
            backs.size >= 5 -> {
                backs.clear()
                hint = null
                val leave = { scope.launch { graph.settings.update { it.copy(simpleMode = false) } }; Unit }
                // "Lock simple mode": the PIN first (when one is set).
                if (settings.simpleLock && settings.pinHash != null) graph.player.pinRequest.value = leave else leave()
            }
            backs.size >= 3 -> {
                hint = "Press Back ${5 - backs.size} more time${if (5 - backs.size == 1) "" else "s"} to leave simple mode"
                scope.launch { delay(4_000); hint = null }
            }
            else -> showInfo()
        }
    }

    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        for (i in 0 until 10) { if (runCatching { focus.requestFocus() }.isSuccess) break; delay(16) }
    }
    Box(
        Modifier
            .fillMaxSize()
            .testTag("simple_screen")
            .focusRequester(focus)
            .focusable()
            .onKeyEvent { e ->
                val native = e.nativeKeyEvent
                if (native.action != AndroidKeyEvent.ACTION_DOWN) return@onKeyEvent false
                val key = native.keyCode
                when (key) {
                    AndroidKeyEvent.KEYCODE_DPAD_UP, AndroidKeyEvent.KEYCODE_CHANNEL_UP, AndroidKeyEvent.KEYCODE_PAGE_UP -> {
                        if (native.repeatCount % 4 == 0) vm.zap(forward = !settings.invertChannelKeys); true
                    }
                    AndroidKeyEvent.KEYCODE_DPAD_DOWN, AndroidKeyEvent.KEYCODE_CHANNEL_DOWN, AndroidKeyEvent.KEYCODE_PAGE_DOWN -> {
                        if (native.repeatCount % 4 == 0) vm.zap(forward = settings.invertChannelKeys); true
                    }
                    // Left/Right do nothing (the remote's own volume buttons still work as always).
                    AndroidKeyEvent.KEYCODE_DPAD_RIGHT, AndroidKeyEvent.KEYCODE_DPAD_LEFT -> true
                    AndroidKeyEvent.KEYCODE_DPAD_CENTER, AndroidKeyEvent.KEYCODE_ENTER, AndroidKeyEvent.KEYCODE_NUMPAD_ENTER,
                    AndroidKeyEvent.KEYCODE_INFO, AndroidKeyEvent.KEYCODE_MENU, AndroidKeyEvent.KEYCODE_GUIDE -> {
                        // A channel that stopped: OK tries it again.
                        if (playback.issue != null) graph.player.retry()
                        showInfo(); true
                    }
                    in AndroidKeyEvent.KEYCODE_0..AndroidKeyEvent.KEYCODE_9 -> {
                        if (lineupGroup != null) lineupDigit(key - AndroidKeyEvent.KEYCODE_0) else vm.digit(key - AndroidKeyEvent.KEYCODE_0)
                        true
                    }
                    // Play/pause would leave a frozen picture an older viewer may not understand: ignored.
                    AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, AndroidKeyEvent.KEYCODE_MEDIA_PAUSE, AndroidKeyEvent.KEYCODE_MEDIA_PLAY,
                    AndroidKeyEvent.KEYCODE_MEDIA_STOP -> true
                    else -> false
                }
            },
    ) {
        VideoSlot(DisplayMode.FIT, 100, Modifier.fillMaxSize())

        // Loading or not working: said in big plain words.
        val message = when {
            playback.issue != null -> app.tiviate.ui.t("This channel isn't working right now.\nPress OK to try again, or Up or Down for another channel.")
            playback.isBuffering || (shown != null && !playback.isPlaying && playback.channelKey == null) -> app.tiviate.ui.t("Loading…")
            shown == null -> app.tiviate.ui.t("Loading…")
            else -> null
        }
        message?.let {
            Box(Modifier.align(Alignment.Center).background(Color(0xCC000000), RoundedCornerShape(dp(24))).padding(horizontal = dp(48), vertical = dp(28))) {
                Text(it, style = TextStyle(color = Color.White, fontSize = sp(40), fontWeight = FontWeight.SemiBold, lineHeight = sp(52)))
            }
        }

        // The channel typed with the number keys.
        val shownNumber = typed.ifEmpty { numberText }
        if (shownNumber.isNotEmpty()) {
            Box(Modifier.align(Alignment.TopEnd).padding(dp(40)).background(Color(0xCC000000), RoundedCornerShape(dp(20))).padding(horizontal = dp(36), vertical = dp(16))) {
                Text(shownNumber, style = TextStyle(color = Color.White, fontSize = sp(72), fontWeight = FontWeight.Bold))
            }
        }

        // Volume, big.
        if (now < volumeUntil) {
            Column(
                Modifier.align(Alignment.CenterEnd).padding(dp(48)).background(Color(0xCC000000), RoundedCornerShape(dp(24))).padding(dp(28)),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Volume", style = TextStyle(color = Color.White, fontSize = sp(32), fontWeight = FontWeight.SemiBold))
                Box(Modifier.padding(top = dp(16)).width(dp(60)).height(dp(260)).background(Color(0x55FFFFFF), RoundedCornerShape(dp(12)))) {
                    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(dp(260 * volume / 100)).background(Color(0xFF4FC3F7), RoundedCornerShape(dp(12))))
                }
                Text("$volume%", modifier = Modifier.padding(top = dp(12)), style = TextStyle(color = Color.White, fontSize = sp(36), fontWeight = FontWeight.Bold))
            }
        }

        // The channel banner: number, name, what's on, the time. Large and high-contrast.
        if (shown != null && now < infoUntil) {
            val clock = remember(now / 1000) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now)) }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(dp(40))
                    .background(Color(0xE6000000), RoundedCornerShape(dp(28))).padding(horizontal = dp(40), vertical = dp(28)),
                verticalArrangement = Arrangement.spacedBy(dp(8)),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dp(28))) {
                    app.tiviate.ui.components.ChannelLogo(shown, dp(96))
                    Text("${sectionNumbers[shown.stableKey] ?: shown.number}", style = TextStyle(color = Color(0xFF4FC3F7), fontSize = sp(64), fontWeight = FontWeight.Bold))
                    Text(
                        shown.name, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = Color.White, fontSize = sp(56), fontWeight = FontWeight.Bold),
                    )
                    Text(clock, style = TextStyle(color = Color.White, fontSize = sp(44), fontWeight = FontWeight.SemiBold))
                }
                nowNext?.now?.let { p ->
                    val until = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(p.stopMs))
                    Text(
                        app.tiviate.ui.tf("Now: %s  (until %s)", p.title, until), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = Color.White, fontSize = sp(36)),
                    )
                }
                nowNext?.next?.let { p ->
                    val at = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(p.startMs))
                    Text(
                        app.tiviate.ui.tf("Next: %s  at %s", p.title, at), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = Color(0xFFB0BEC5), fontSize = sp(30)),
                    )
                }
                Text(
                    app.tiviate.ui.t("▲ ▼ change channel"), modifier = Modifier.padding(top = dp(6)),
                    style = TextStyle(color = Color(0xFFB0BEC5), fontSize = sp(26)),
                )
            }
        }

        hint?.let {
            Box(Modifier.align(Alignment.TopCenter).padding(dp(40)).background(Color(0xE6000000), RoundedCornerShape(dp(20))).padding(horizontal = dp(32), vertical = dp(18))) {
                Text(it, style = TextStyle(color = Color.White, fontSize = sp(30)))
            }
        }
    }
}
