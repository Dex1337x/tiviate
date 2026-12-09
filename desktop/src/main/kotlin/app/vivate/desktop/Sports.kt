package app.vivate.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tiviate.core.sports.EspnJson
import app.tiviate.core.sports.Game
import app.tiviate.core.sports.GameState
import app.tiviate.core.sports.Leagues
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.text.SimpleDateFormat
import java.util.Date

/**
 * Vivate Desktop: live sports scores and today's fixtures from ESPN's public scoreboards (as on Android), a row per
 * picked league, live games first. Clicking a game looks for its teams among the channels (Live TV search).
 */
object Sports {
    suspend fun today(leagues: List<String>): List<Pair<String, List<Game>>> = withContext(Dispatchers.IO) {
        val date = SimpleDateFormat("yyyyMMdd").format(Date())
        leagues.mapNotNull { id ->
            val league = Leagues.byId(id) ?: return@mapNotNull null
            // International cricket comes from ESPN's cricket score panel, as on Android.
            val panel = id == Leagues.CRICKET_INTL
            val url = if (panel) "https://site.web.api.espn.com/apis/site/v2/sports/cricket/scorepanel?dates=$date"
                else "https://site.api.espn.com/apis/site/v2/sports/$id/scoreboard?dates=$date&limit=300${league.query}"
            val games = runCatching {
                Loader.http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    if (r.isSuccessful) EspnJson.games(r.body.source(), id, System.currentTimeMillis(), if (panel) Leagues.CRICKET_CLASSES else null) else emptyList()
                }
            }.getOrDefault(emptyList())
            if (games.isEmpty()) null else league.name to games.sortedWith(compareBy({ it.state != GameState.LIVE }, { it.startMs }))
        }.sortedBy { (_, g) -> if (g.any { it.state == GameState.LIVE }) 0 else 1 }
    }
}

@Composable
fun SportsScreen(app: AppState) {
    var rows by remember { mutableStateOf<List<Pair<String, List<Game>>>?>(null) }
    val leagues = app.config.sportsLeagues.ifEmpty { Leagues.defaults("IE").toList() }
    LaunchedEffect(leagues) { while (true) { rows = Sports.today(leagues); delay(60_000) } }
    val r = rows
    when {
        r == null -> Text("Getting today's games…", style = TextStyle(color = C.TextSecondary, fontSize = 16.sp))
        r.isEmpty() -> Text("No games today in your leagues (Settings → Sports).", style = TextStyle(color = C.TextSecondary, fontSize = 16.sp))
        else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            items(r, key = { it.first }) { (name, games) ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(name, style = TextStyle(color = C.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(games, key = { it.id }) { g -> GameCard(app, g) }
                    }
                }
            }
        }
    }
}

@Composable
private fun GameCard(app: AppState, g: Game) {
    var f by remember(g.id) { mutableStateOf(false) }
    val live = g.state == GameState.LIVE
    Column(
        Modifier.width(240.dp).clip(C.small).background(C.Surface).onFocusChanged { f = it.isFocused }
            .border(3.dp, if (f) C.Accent else Color.Transparent, C.small)
            .clickable {
                // The channels showing it: the playlist's channels named after a side (Live TV search).
                app.search = g.home?.short ?: g.home?.name ?: g.title
                app.screen = Screen.LIVE
                app.pickGroup(ALL)
            }.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val status = when (g.state) {
            GameState.LIVE -> "● " + (g.status ?: "Live")
            GameState.POST -> g.status ?: "Full time"
            GameState.PRE -> if (g.allDay) "Today" else clock(app, g.startMs)
        }
        Text(status, style = TextStyle(color = if (live) Color(0xFFFF5A5A) else C.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold))
        if (g.home != null && g.away != null) {
            for (s in listOf(g.away, g.home)) Row {
                Text(s.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.Text, fontSize = 14.sp, fontWeight = if (s.winner) FontWeight.Bold else FontWeight.Normal))
                Text(s.score ?: "", style = TextStyle(color = C.Text, fontSize = 14.sp, fontWeight = FontWeight.Bold))
            }
        } else Text(g.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.Text, fontSize = 14.sp))
        if (g.networks.isNotEmpty()) Text(g.networks.joinToString(", "), maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = C.TextSecondary, fontSize = 12.sp))
    }
}
