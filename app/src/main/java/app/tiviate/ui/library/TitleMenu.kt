package app.tiviate.ui.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.tiviate.data.LibraryRepository
import app.tiviate.data.db.MovieEntity
import app.tiviate.data.db.SeriesEntity
import app.tiviate.data.db.WatchProgressEntity
import app.tiviate.ui.LocalGraph
import app.tiviate.ui.LocalNavigator
import app.tiviate.ui.Screen
import app.tiviate.ui.player.Choice
import app.tiviate.ui.player.ChoiceDialog
import app.tiviate.ui.t
import kotlinx.coroutines.launch

/** Vivate: the film or series whose Hold OK menu is open (drawn over every screen by [TitleMenuHost]). */
object TitleMenuState {
    var item by mutableStateOf<Any?>(null)
}

/** Over every screen (AppRoot): the menu of [TitleMenuState.item], when one is open. */
@Composable
fun TitleMenuHost() {
    val item = TitleMenuState.item ?: return
    androidx.activity.compose.BackHandler { TitleMenuState.item = null }
    TitleMenu(item) { TitleMenuState.item = null }
}

/**
 * Vivate: Hold OK (or a long press) on a film or series: My Library, Favourites, play / resume / from the start,
 * watched or not, more info, the trailer, search for it, and hide it. [item] is a [MovieEntity] or a [SeriesEntity].
 */
@Composable
fun TitleMenu(item: Any, onDismiss: () -> Unit) {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val movie = item as? MovieEntity
    val series = item as? SeriesEntity
    val pid = movie?.playlistId ?: series?.playlistId ?: return
    val key = movie?.let { LibraryRepository.movieKey(it.streamId) } ?: LibraryRepository.seriesKey(series!!.seriesId)
    val name = movie?.name ?: series!!.name
    val inLibrary by remember(pid, key) { graph.library.isMarked(pid, key, LibraryRepository.MY_LIST) }.collectAsStateWithLifecycle(false)
    val favourite by remember(pid, key) { graph.library.isMarked(pid, key, LibraryRepository.FAVORITE) }.collectAsStateWithLifecycle(false)
    var progress by remember(pid, key) { mutableStateOf<WatchProgressEntity?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pid, key) {
        progress = if (movie != null) graph.library.progress(pid, key) else graph.library.lastProgressOfSeries(pid, series!!.seriesId)
    }
    // A step that asks the provider (episodes, the trailer) says so, and says when it didn't work.
    fun run(label: String, block: suspend () -> Unit) {
        busy = label
        scope.launch {
            val ok = runCatching { block() }.isSuccess
            busy = if (ok) null else t("Couldn't reach the provider. Try again.")
            if (ok) onDismiss()
        }
    }
    val watched = when {
        movie != null -> progress?.finished == true
        else -> progress != null
    }
    val resumeAt = progress?.takeIf { movie != null && !it.finished && it.positionMs > 0 }?.positionMs
    val choices = buildList {
        add(Choice(if (inLibrary) t("Remove from My Library") else t("Add to My Library"), false) {
            scope.launch { graph.library.toggleMark(pid, key, LibraryRepository.MY_LIST) }; onDismiss()
        })
        add(Choice(if (favourite) t("Remove from Favourites") else t("Add to Favourites"), false) {
            scope.launch { graph.library.toggleMark(pid, key, LibraryRepository.FAVORITE) }; onDismiss()
        })
        if (movie != null) {
            if (resumeAt != null) add(Choice(t("Resume from") + " " + clockText(resumeAt), false) {
                run(t("Opening…")) { graph.playlists.get(pid)?.let { nav.push(Screen.VodPlayer(graph.library.moviePlay(it, movie, resumeAt))) } }
            })
            add(Choice(if (resumeAt != null) t("Play from the start") else t("Play"), false) {
                run(t("Opening…")) { graph.playlists.get(pid)?.let { nav.push(Screen.VodPlayer(graph.library.moviePlay(it, movie, 0))) } }
            })
        } else if (series != null) {
            add(Choice(if (progress != null) t("Continue watching") else t("Play"), false) {
                run(t("Getting the episodes…")) { graph.playlists.get(pid)?.let { p -> graph.library.seriesPlay(p, series)?.let { nav.push(Screen.VodPlayer(it)) } } }
            })
            if (progress != null) add(Choice(t("Play from the first episode"), false) {
                run(t("Getting the episodes…")) { graph.playlists.get(pid)?.let { p -> graph.library.seriesFromStart(p, series)?.let { nav.push(Screen.VodPlayer(it)) } } }
            })
        }
        add(Choice(if (watched) t("Mark as unwatched") else t("Mark as watched"), false) {
            if (movie != null) { scope.launch { graph.library.setMovieWatched(movie, !watched) }; onDismiss() }
            else run(t("Getting the episodes…")) { graph.playlists.get(pid)?.let { graph.library.setSeriesWatched(it, series!!, !watched) } }
        })
        add(Choice(t("More info"), false) {
            onDismiss()
            nav.push(if (movie != null) Screen.MovieDetails(pid, movie.streamId) else Screen.SeriesDetails(pid, series!!.seriesId))
        })
        val seriesTrailer = series?.trailer
        if (movie != null || seriesTrailer != null) add(Choice(t("Watch the trailer"), false) {
            run(t("Looking for the trailer…")) {
                val url = seriesTrailer ?: graph.playlists.get(pid)?.let { graph.library.movieDetails(it, movie!!.streamId).trailer }
                if (url.isNullOrBlank()) error("no trailer") else Trailer.open(context, url, name)
            }
        })
        add(Choice(t("Hide this title"), false) {
            scope.launch { graph.library.setTitleHidden(pid, key, true) }; onDismiss()
        })
    }
    ChoiceDialog(
        name, choices, tag = "title_menu", onDismiss = onDismiss,
        message = busy ?: if (movie != null && watched) t("Watched") else null,
    )
}

/** 1:23:45 or 23:45. */
private fun clockText(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
