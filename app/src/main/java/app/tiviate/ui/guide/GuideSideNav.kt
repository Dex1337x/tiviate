package app.tiviate.ui.guide

import kotlinx.coroutines.launch
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SportsSoccer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.tv.material3.Icon
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import app.tiviate.data.Category
import app.tiviate.data.db.CategoryRow
import app.tiviate.data.db.CustomGroupEntity
import app.tiviate.data.db.PlaylistEntity
import app.tiviate.ui.components.FocusSurface
import app.tiviate.ui.player.focusSoon
import app.tiviate.ui.theme.Tokens
import app.tiviate.ui.t
import app.tiviate.ui.tf

/**
 * Keeps the shown group in step with the viewer's own groups: a renamed group shows its new name, a
 * deleted one falls back to All channels (instead of an empty list pointing at a group that is gone).
 */
@Composable
fun FollowCustomGroup(category: Category, customGroups: List<CustomGroupEntity>, select: (Category) -> Unit) {
    var seen by androidx.compose.runtime.saveable.rememberSaveable(category) { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(category, customGroups) {
        val c = category as? Category.Custom ?: return@LaunchedEffect
        val g = customGroups.firstOrNull { it.id == c.id }
        when {
            g != null -> { seen = true; if (g.name != c.name) select(Category.Custom(g.id, g.name)) }
            seen -> select(Category.All) // it was there, now it's deleted (an empty list at start isn't "deleted")
        }
    }
}

/** Where focus is on the guide screen: the grid, the groups column (Left), or the side menu (Left again). */
enum class SideNav { GRID, GROUPS, RAIL }

sealed interface GroupEntry {
    data class Pick(val category: Category, val label: String, val count: Int?) : GroupEntry
    /** Another playlist: OK switches to it. */
    data class SwitchPlaylist(val playlist: PlaylistEntity) : GroupEntry
}

/** Favorites, All channels, Recent, your own groups, the provider's groups, then the other playlists (if any). */
fun groupEntries(
    groups: List<CategoryRow>,
    playlists: List<PlaylistEntity>,
    activeId: Long?,
    custom: List<CustomGroupEntity> = emptyList(),
    showAll: Boolean = true,
    showFavorites: Boolean = true,
    showRecent: Boolean = true,
    favoritesOnly: Boolean = false,
    showCatchup: Boolean = false,
): List<GroupEntry> = buildList {
    if (showFavorites || favoritesOnly) add(GroupEntry.Pick(Category.Favorites, t("Favorites"), null))
    if ((showFavorites || favoritesOnly) && playlists.count { it.enabled } > 1) add(GroupEntry.Pick(Category.AllFavorites, t("Global favorites"), null))
    if (!favoritesOnly) {
        if (showAll) add(GroupEntry.Pick(Category.All, t("All channels"), groups.sumOf { it.count }.takeIf { it > 0 }))
        if (showRecent) add(GroupEntry.Pick(Category.Recent, t("Recent"), null))
        if (showCatchup) add(GroupEntry.Pick(Category.CatchUp, t("Catch-up"), null))
        custom.forEach { add(GroupEntry.Pick(Category.Custom(it.id, it.name), it.name, null)) }
        groups.forEach { g -> g.name?.let { add(GroupEntry.Pick(Category.Group(it), g.shownName ?: it, g.count)) } }
    }
    playlists.filter { it.id != activeId && it.enabled }.forEach { add(GroupEntry.SwitchPlaylist(it)) }
}

private fun Modifier.leftRight(onLeft: () -> Unit, onRight: () -> Unit) = onPreviewKeyEvent { e ->
    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
    when (e.key) {
        Key.DirectionLeft -> { onLeft(); true }
        Key.DirectionRight -> { onRight(); true }
        else -> false
    }
}

@Composable
fun GroupsColumn(
    playlistName: String?,
    entries: List<GroupEntry>,
    selected: Category,
    onPick: (Category) -> Unit,
    onSwitch: (PlaylistEntity) -> Unit,
    onLeft: () -> Unit,
    onRight: () -> Unit,
    onBrowse: (Category) -> Unit = {},
    /** False while the side menu (Left again) has the focus; coming back puts it on the current group. */
    active: Boolean = true,
    /** Hold OK on a group (GitHub #14: its rename / hide / lock menu). */
    onHold: (Category) -> Unit = {},
) {
    val first = remember { FocusRequester() }
    // Focus starts on the group the column opened on; moving through the groups then shows each one's
    // channels (onBrowse) without pulling the focus back here.
    val openedOn = remember { selected }
    val openedIndex = entries.indexOfFirst { it is GroupEntry.Pick && it.category == openedOn }.coerceAtLeast(0)
    val selectedIndex = entries.indexOfFirst { it is GroupEntry.Pick && it.category == selected }.coerceAtLeast(0)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (openedIndex - 4).coerceAtLeast(0))
    // Keyed on the index: the groups often arrive after the column opens, which moves the current group.
    // Not keyed on the selection (it trails the focus while browsing, and would pull the focus back).
    // Coming back from the side menu, the focus returns to the group being shown, not the first one.
    LaunchedEffect(openedIndex, active) { if (active) focusSoon(first) }
    // Reddit (pawdog): a long Left jumps to the other playlists at the end of a long list; a short Left still opens the side menu.
    val playlistsAt = entries.indexOfFirst { it is GroupEntry.SwitchPlaylist }
    val playlistFocus = remember { FocusRequester() }
    val leftPress = remember { app.tiviate.ui.components.LongPressDetector() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val browse = app.tiviate.ui.player.rememberSettledBrowse(onBrowse)
    Column(
        Modifier
            .width(280.dp)
            .fillMaxHeight()
            // Full height, with the right-hand corners rounded at the top and bottom.
            .background(Tokens.Surface, RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp))
            .padding(top = 22.dp, start = 12.dp, end = 12.dp)
            .onPreviewKeyEvent { e ->
                if (e.key != Key.DirectionLeft || playlistsAt < 0) return@onPreviewKeyEvent false
                when (leftPress.onKey(e.nativeKeyEvent)) {
                    app.tiviate.ui.components.KeyAction.Short -> onLeft()
                    app.tiviate.ui.components.KeyAction.Long -> scope.launch { listState.scrollToItem(playlistsAt); focusSoon(playlistFocus) }
                    app.tiviate.ui.components.KeyAction.None -> Unit
                }
                true
            }
            .leftRight(onLeft) { browse.flush(); onRight() }
            .testTag("guide_groups"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Heading: the playlist these groups belong to.
        playlistName?.let {
            Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(30.dp).background(Tokens.BrandGradient, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.PlaylistPlay, contentDescription = null, tint = Tokens.Text, modifier = Modifier.size(18.dp))
                }
                Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = Tokens.HeadingSize, fontWeight = FontWeight.Bold))
            }
        }
        LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(entries.size) { i ->
                val e = entries[i]
                val (label, isSelected) = when (e) {
                    is GroupEntry.Pick -> e.label to (e.category == selected)
                    is GroupEntry.SwitchPlaylist -> tf("Playlist: %s", e.playlist.name) to false
                }
                val icon = when (e) {
                    is GroupEntry.SwitchPlaylist -> Icons.Rounded.PlaylistPlay
                    is GroupEntry.Pick -> when (e.category) {
                        Category.Favorites, Category.AllFavorites -> Icons.Rounded.Star
                        Category.All -> Icons.Rounded.LiveTv
                        Category.Recent, Category.CatchUp -> Icons.Rounded.History
                        is Category.Custom -> Icons.Rounded.Bookmark
                        is Category.Group -> Icons.Rounded.Folder
                    }
                }
                val count = (e as? GroupEntry.Pick)?.count
                var focused by remember { androidx.compose.runtime.mutableStateOf(false) }
                val active = isSelected || focused
                FocusSurface(
                    onClick = { browse.flush(); when (e) { is GroupEntry.Pick -> onPick(e.category); is GroupEntry.SwitchPlaylist -> onSwitch(e.playlist) } },
                    onLongClick = (e as? GroupEntry.Pick)?.let { p -> { onHold(p.category) } },
                    modifier = (if (i == selectedIndex) Modifier.focusRequester(first) else Modifier)
                        .then(if (i == playlistsAt) Modifier.focusRequester(playlistFocus) else Modifier)
                        .fillMaxWidth()
                        .onFocusChanged { focused = it.isFocused; if (it.isFocused && e is GroupEntry.Pick) browse.focus(e.category) }
                        .testTag("group_" + (if (e is GroupEntry.Pick) e.label else "playlist_${(e as GroupEntry.SwitchPlaylist).playlist.id}")),
                    container = if (isSelected) Tokens.Selected else Color.Transparent,
                    focusedContainer = Tokens.Cyan.copy(alpha = 0.58f),
                    shape = Tokens.SmallShape,
                    scale = 1.02f,
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(icon, contentDescription = null, tint = if (active) Tokens.Cyan else Tokens.TextSecondary, modifier = Modifier.size(20.dp))
                        Text(
                            label,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = TextStyle(
                                color = if (active) Tokens.Cyan else Tokens.Text,
                                fontSize = Tokens.BodySize,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                        )
                        // Channel count as a quiet badge on the right.
                        count?.let {
                            Text(
                                "$it",
                                style = TextStyle(color = if (active) Tokens.Cyan else Tokens.TextSecondary, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.SemiBold),
                                modifier = Modifier.background(Tokens.Raised, Tokens.PillShape).padding(horizontal = 9.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The side menu's entries a screen can be on. */
enum class RailItem { TV, LIBRARY }

/** The side menu: Search, TV (this screen), Sports (with a guide or scores) and Settings at the bottom. */
@Composable
fun NavRail(
    onSearch: () -> Unit, onTv: () -> Unit, onSettings: () -> Unit, onLibrary: (() -> Unit)? = null, onRecordings: () -> Unit = {}, onDownloads: () -> Unit = {},
    onSports: (() -> Unit)? = null,
    onPlaylists: (() -> Unit)? = null,
    /** Profiles on: who is watching, to switch. */
    profileName: String? = null, onProfile: () -> Unit = {},
    /** The screen the menu is on (marked), and the entry that takes the focus when it opens (none: it doesn't take it). */
    here: RailItem = RailItem.TV, focusFirst: RailItem? = RailItem.TV,
    /** Right: by default the groups beside it ([onTv]). */
    onRight: () -> Unit = onTv,
) {
    // Tiviate Mod: entries the viewer turned off in Settings → Appearance → Side menu stay out.
    val prefs by app.tiviate.ui.LocalGraph.current.settings.settings.collectAsState(initial = app.tiviate.data.AppSettings())
    val onSports = onSports.takeIf { !prefs.hideSports }
    val onLibrary = onLibrary.takeIf { !prefs.hideLibrary }
    val showRecordings = !prefs.hideRecordings
    val playlistAction = onPlaylists.takeIf { prefs.showPlaylistsInMenu }
    val search = remember { FocusRequester() }
    val tv = remember { FocusRequester() }
    val settings = remember { FocusRequester() }
    val library = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (focusFirst != null) focusSoon(if (focusFirst == RailItem.LIBRARY && onLibrary != null) library else tv) }
    // Movies & Series shows once its titles are counted: the focus moves there when it does.
    LaunchedEffect(onLibrary != null) { if (focusFirst == RailItem.LIBRARY && onLibrary != null) focusSoon(library) }
    Column(
        Modifier
            .width(200.dp)
            .fillMaxHeight()
            .background(Tokens.Background, RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp))
            .padding(vertical = 20.dp, horizontal = 10.dp)
            .leftRight(onLeft = {}, onRight = onRight)
            .testTag("guide_rail"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Tiviate Mod: the logo as on the dark app icon and its banner.
        app.tiviate.ui.components.TiviateLogo(28.dp, Tokens.TitleSize, Modifier.padding(start = 12.dp, bottom = if (prefs.menuExpiry) 4.dp else 20.dp))
        // Tiviate Mod: the account that runs out soonest (orange in its last two weeks, red in its last three days).
        if (prefs.menuExpiry) {
            val soonest by app.tiviate.data.AccountExpiry.soonest.collectAsState()
            soonest?.let { s ->
                val days = Math.floorDiv(s.atMs - System.currentTimeMillis(), 86_400_000L).toInt()
                val colour = when {
                    days < 3 -> Color(0xFFFF5A5A)
                    days < 14 -> Color(0xFFFF9A3C)
                    else -> Tokens.TextSecondary
                }
                val date = java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(java.util.Date(s.atMs))
                val left = when {
                    days < 0 -> t("expired")
                    days == 0 -> t("last day")
                    days == 1 -> t("1 day left")
                    else -> app.tiviate.ui.tf("%d days left", days)
                }
                Column(Modifier.padding(start = 14.dp, bottom = 16.dp)) {
                    Text(s.playlistName, maxLines = 1, style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                    Text(app.tiviate.ui.tf("Expires %s", date) + " · " + left, maxLines = 1, style = TextStyle(color = colour, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.SemiBold))
                }
            } ?: Spacer(Modifier.height(16.dp))
        }
        // Up/Down stay inside the menu (the groups column beside it would otherwise be "closer").
        RailRow(Icons.Rounded.Search, t("Search"), "rail_search", onSearch, Modifier.focusRequester(search).focusProperties { up = FocusRequester.Cancel; down = tv })
        val sports = remember { FocusRequester() }
        val playlists = remember { FocusRequester() }
        val recordings = remember { FocusRequester() }
        val profile = remember { FocusRequester() }
        // Up/Down go to the entry above/below among those shown.
        val order = listOfNotNull(
            tv, playlists.takeIf { playlistAction != null }, sports.takeIf { onSports != null }, library.takeIf { onLibrary != null }, recordings.takeIf { showRecordings },
            profile.takeIf { profileName != null }, settings,
        )
        fun above(r: FocusRequester) = order.getOrNull(order.indexOf(r) - 1) ?: search
        fun below(r: FocusRequester) = order.getOrNull(order.indexOf(r) + 1) ?: FocusRequester.Cancel
        RailRow(Icons.Rounded.LiveTv, "TV", "rail_tv", onTv, Modifier.focusRequester(tv).focusProperties { up = search; down = below(tv) }, selected = here == RailItem.TV)
        playlistAction?.let { action ->
            RailRow(Icons.Rounded.PlaylistPlay, t("Playlists"), "rail_playlists", action, Modifier.focusRequester(playlists).focusProperties { up = above(playlists); down = below(playlists) })
        }
        onSports?.let {
            RailRow(Icons.Rounded.SportsSoccer, t("Sports"), "rail_sports", it, Modifier.focusRequester(sports).focusProperties { up = above(sports); down = below(sports) })
        }
        onLibrary?.let {
            RailRow(Icons.Rounded.Movie, t("Movies & Series"), "rail_library", it, Modifier.focusRequester(library).focusProperties { up = above(library); down = below(library) }, selected = here == RailItem.LIBRARY)
        }
        if (showRecordings) {
            RailRow(
                Icons.Rounded.FiberManualRecord, t("Recordings"), "rail_recordings", onRecordings,
                Modifier.focusRequester(recordings).focusProperties { up = above(recordings); down = below(recordings) },
            )
            RailRow(Icons.Rounded.Download, t("Downloads"), "rail_downloads", onDownloads, Modifier.focusProperties { up = above(recordings); down = below(recordings) })
        }
        Spacer(Modifier.weight(1f))
        profileName?.let { name ->
            RailRow(Icons.Rounded.Person, name, "rail_profile", onProfile, Modifier.focusRequester(profile).focusProperties { up = above(profile); down = below(profile) })
        }
        RailRow(
            Icons.Rounded.Settings, t("Settings"), "rail_settings", onSettings,
            Modifier.focusRequester(settings).focusProperties { up = above(settings); down = FocusRequester.Cancel },
        )
    }
}

@Composable
private fun RailRow(icon: ImageVector, label: String, tag: String, onClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean = false) {
    var focused by remember { androidx.compose.runtime.mutableStateOf(false) }
    val active = selected || focused
    FocusSurface(
        onClick = onClick, modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.testTag(tag),
        container = if (selected) Tokens.Selected else Color.Transparent, focusedContainer = Tokens.Cyan.copy(alpha = 0.58f),
        shape = Tokens.SmallShape, scale = 1.02f,
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(icon, contentDescription = null, tint = if (active) Tokens.Cyan else Tokens.Text, modifier = Modifier.size(22.dp))
            Text(label, style = TextStyle(color = if (active) Tokens.Cyan else Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.Medium))
        }
    }
}
