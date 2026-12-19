package app.tiviate.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import coil3.compose.AsyncImage
import app.tiviate.ui.components.FocusSurface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import app.tiviate.data.VodPlay
import app.tiviate.data.db.RecordingEntity
import app.tiviate.data.db.RecordingStatus
import app.tiviate.data.record.Recordings
import app.tiviate.ui.LocalGraph
import app.tiviate.ui.LocalNavigator
import app.tiviate.ui.Screen
import app.tiviate.ui.components.ActionButton
import app.tiviate.ui.player.clock
import app.tiviate.ui.player.focusSoon
import app.tiviate.ui.t
import app.tiviate.ui.tf
import app.tiviate.ui.theme.Tokens
import java.io.File
import kotlinx.coroutines.launch

/** Recordings: the ones to come, the one running, and the finished ones to watch or delete. */
@Composable
fun RecordingsScreen(downloadsOnly: Boolean = false) {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val all by remember { graph.db.recordings().observeAll() }.collectAsStateWithLifecycle(emptyList())
    // Downloads (films and episodes saved to the phone) and TV guide recordings are two separate lists.
    val recordings = all.filter { (it.url != null) == downloadsOnly }.map { withEpisodeInfo(it) }
    // Downloaded episodes group by show (cover, count, size); films stay as rows. A show opens to its episodes.
    val shows = if (downloadsOnly) recordings.filter { it.season != null }.groupBy { it.channelName }.toList() else emptyList()
    var openedShow by rememberSaveable { mutableStateOf<String?>(null) }
    val openShow = openedShow?.takeIf { name -> shows.any { it.first == name } }
    val showCards = downloadsOnly && openShow == null && shows.isNotEmpty()
    val listed = when {
        !downloadsOnly -> recordings
        openShow != null -> recordings.filter { it.season != null && it.channelName == openShow }
            .sortedWith(compareBy({ it.season }, { it.episode }))
        else -> recordings.filter { it.season == null }
    }
    val first = remember { FocusRequester() }
    LaunchedEffect(recordings.isNotEmpty()) { focusSoon(first) }

    fun play(r: RecordingEntity) {
        val path = r.path ?: return
        // A folder the viewer picked gives a content:// address; the phone's own files are plain paths.
        val url = if (path.startsWith("content://")) path else File(path).toURI().toString()
        nav.push(Screen.VodPlayer(VodPlay(r.playlistId, "recording:${r.id}", "${r.title} · ${r.channelName}", null, url)))
    }

    Column(Modifier.fillMaxSize().padding(Tokens.SafeMargin).testTag("recordings_screen"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(if (downloadsOnly) t("Downloads") else t("Recordings"), style = TextStyle(color = Tokens.Text, fontSize = Tokens.TitleSize, fontWeight = FontWeight.SemiBold))
        if (recordings.isEmpty()) {
            Text(
                if (downloadsOnly) t("Nothing downloaded yet. Open a film or episode and press Download.") else t("Nothing recorded yet. In the TV guide, long-press OK on a programme and pick Record; while watching, open the options and pick Record."),
                style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.BodySize),
            )
            ActionButton(t("Back"), { nav.back() }, Modifier.focusRequester(first))
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (openShow != null) item(key = "back") { ActionButton(t("Back to shows"), { openedShow = null }, tag = "downloads_back") }
            if (showCards) itemsIndexed(shows, key = { _, s -> "show:" + s.first }) { i, (name, eps) ->
                FocusSurface(
                    onClick = { openedShow = name },
                    modifier = (if (i == 0) Modifier.focusRequester(first) else Modifier).fillMaxWidth().testTag("show_$i"),
                    container = Tokens.Surface, shape = Tokens.SmallShape, scale = 1f,
                ) {
                    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(
                            model = eps.firstNotNullOfOrNull { it.poster }, contentDescription = name, contentScale = ContentScale.Crop,
                            modifier = Modifier.width(72.dp).height(104.dp).clip(Tokens.SmallShape),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.Medium))
                            Text(
                                tf("%d episodes", eps.size) + "  ·  " + android.text.format.Formatter.formatShortFileSize(context, eps.sumOf { it.bytes }),
                                style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize),
                            )
                        }
                    }
                }
            }
            itemsIndexed(listed, key = { _, r -> r.id }) { i, r ->
                Column(Modifier.fillMaxWidth().testTag("recording_$i"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(r.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.Medium))
                    val time = android.text.format.DateFormat.getMediumDateFormat(context).format(java.util.Date(r.startMs)) + " " +
                        android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(r.startMs))
                    val size = if (r.bytes > 0) "  ·  " + android.text.format.Formatter.formatShortFileSize(context, r.bytes) else ""
                    Text("${r.channelName}  ·  $time${if (r.url == null) "  ·  " + clock(r.stopMs - r.startMs) else ""}$size", style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                    Text(statusLabel(r), style = TextStyle(color = if (r.status == RecordingStatus.FAILED) Tokens.Danger else Tokens.Cyan, fontSize = Tokens.CaptionSize))
                    if (r.url != null && r.status == RecordingStatus.RECORDING) {
                        // Downloads in progress: how far along, when the server said how big the file is.
                        val fraction = if (r.total > 0) (r.bytes.toFloat() / r.total).coerceIn(0f, 1f) else null
                        if (fraction != null) {
                            Box(Modifier.fillMaxWidth().height(6.dp).background(Tokens.Raised, Tokens.SmallShape)) {
                                Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Tokens.Cyan, Tokens.SmallShape))
                            }
                        }
                        val fmt = { b: Long -> android.text.format.Formatter.formatShortFileSize(context, b) }
                        Text(
                            (if (fraction != null) "${(fraction * 100).toInt()}%  ·  " else "") + fmt(r.bytes) + (if (r.total > 0) " / " + fmt(r.total) else "") + " " + t("downloaded"),
                            style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        val firstModifier = if (i == 0 && !showCards) Modifier.focusRequester(first) else Modifier
                        when (r.status) {
                            RecordingStatus.DONE -> ActionButton(t("Play"), { play(r) }, firstModifier, primary = true, tag = "recording_play_$i")
                            RecordingStatus.RECORDING -> ActionButton(if (r.url != null) t("Stop download") else t("Stop recording"), { graph.appScope.launch { Recordings.stop(context, r.id) } }, firstModifier, tag = "recording_stop_$i")
                            RecordingStatus.SCHEDULED -> ActionButton(t("Cancel"), { graph.appScope.launch { Recordings.stop(context, r.id) } }, firstModifier, tag = "recording_cancel_$i")
                        }
                        if (r.status != RecordingStatus.RECORDING) {
                            ActionButton(t("Delete"), { graph.appScope.launch { Recordings.delete(context, r.id) } }, if (r.status == RecordingStatus.DONE || r.status == RecordingStatus.SCHEDULED) Modifier else firstModifier, tag = "recording_delete_$i", danger = true)
                        }
                    }
                }
            }
        }
    }
}

/** Downloads saved before season and episode were kept: read them back from the title ("Show · S1 E2 · Title"). */
private fun withEpisodeInfo(r: RecordingEntity): RecordingEntity {
    if (r.season != null) return r
    val m = Regex("""^(.+?) · S(\d+) E(\d+) · """).find(r.title) ?: return r
    return r.copy(channelName = m.groupValues[1], season = m.groupValues[2].toInt(), episode = m.groupValues[3].toInt())
}

@Composable
private fun statusLabel(r: RecordingEntity): String = when (r.status) {
    RecordingStatus.SCHEDULED -> t("Scheduled")
    RecordingStatus.RECORDING -> if (r.url != null) t("● Downloading") else t("● Recording")
    RecordingStatus.DONE -> if (r.url != null) t("Downloaded") else t("Recorded")
    RecordingStatus.CANCELLED -> t("Cancelled")
    else -> r.error?.let { tf("Failed: %s", it) } ?: t("Failed")
}
