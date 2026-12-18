package app.tiviate.ui

import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.dp
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.Alignment
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.tiviate.data.sync.SyncScheduler
import app.tiviate.ui.guide.GuideScreen
import app.tiviate.ui.player.PlayerScreen
import app.tiviate.ui.search.SearchScreen
import app.tiviate.ui.settings.SettingsScreen
import app.tiviate.ui.theme.Tokens
import app.tiviate.ui.welcome.AddPlaylistScreen
import app.tiviate.ui.welcome.SyncingScreen
import app.tiviate.ui.welcome.WelcomeScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** The screens a kids profile reaches without the PIN. */
private val KIDS_SCREENS = setOf(Screen.Loading, Screen.Player, Screen.Guide, Screen.Search, Screen.Sports)

@Composable
fun AppRoot() {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val nav = remember { Navigator(Screen.Loading) }
    // Which layouts to use: TV, or the touch layouts on phones and upright tablets.
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val formFactor = forcedFormFactor ?: remember(config.smallestScreenWidthDp) { formFactorOf(isTvDevice(context), config.smallestScreenWidthDp) }
    val portrait = config.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
    val phoneLayout = usesPhoneLayout(formFactor, portrait)
    // Fullscreen video on a phone or tablet (the Live screen held sideways): no system bars.
    val immersive = formFactor != FormFactor.TV &&
        ((nav.current == Screen.Player && !(phoneLayout && portrait)) || nav.current is Screen.VodPlayer || nav.current == Screen.MultiView)
    LaunchedEffect(immersive, formFactor) {
        if (formFactor == FormFactor.TV) return@LaunchedEffect
        val window = (context as? android.app.Activity)?.window ?: return@LaunchedEffect
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            val bars = androidx.core.view.WindowInsetsCompat.Type.systemBars()
            if (immersive) hide(bars) else show(bars)
        }
    }

    LaunchedEffect(Unit) {
        val opening = graph.openChannel.value != null // started from a channel on the TV home screen
        val playlists = graph.db.playlists().all()
        if (playlists.isEmpty()) {
            // Vivate: set up with addons only (no IPTV): Movies & Series is home.
            if (app.tiviate.data.StartMode.addonsOnly(context) || app.tiviate.data.addons.Addons.installed.isNotEmpty()) {
                val screens = app.tiviate.data.StartMode.screensAtStart(context, hasPlaylist = false)
                nav.replaceAll(screens.first()); screens.drop(1).forEach(nav::push)
            } else nav.replaceAll(Screen.Welcome)
            return@LaunchedEffect
        }
        val settings = graph.settings.settings.first()
        val active = playlists.firstOrNull { it.id == settings.activePlaylistId } ?: playlists.first()
        if (settings.activePlaylistId != active.id) graph.settings.update { it.copy(activePlaylistId = active.id) }
        nav.replaceAll(Screen.Player)
        // TV: start on the guide (Back goes fullscreen). Phones open on their Live screen (video and list).
        if (!opening && !settings.startFullscreen && settings.guideScreen && !phoneLayout) nav.push(Screen.Guide)
        // Phones and tablets: "Show the TV guide" off starts the Live screen on the channels (not the guide
        // it remembered), and "Open last channel fullscreen on start" really turns to fullscreen.
        if (!opening && phoneLayout) {
            if (!settings.guideScreen) app.tiviate.ui.phone.PhoneHomeView.current = app.tiviate.ui.phone.PhoneView.CHANNELS
            if (settings.startFullscreen) (context as? android.app.Activity)?.let { app.tiviate.ui.phone.Rotation.fullscreen(it, on = true) }
        }
        // Vivate: "Start in" (Settings → Addons): Movies & Series, or where the viewer left off.
        if (!opening) app.tiviate.data.StartMode.screensAtStart(context, hasPlaylist = true).forEach(nav::push)
        if (graph.playlists.needsStartSync(settings.playlistUpdate, settings.updateOnStart)) {
            // A playlist that never loaded goes now; a routine refresh waits until the viewer has settled in.
            SyncScheduler.syncNow(context, atStart = true, delaySec = if (playlists.any { it.lastSyncAt == null }) 0 else 45)
        }
    }

    // Vivate: mark the automatic VPN connect as pending before anything autoplays, so the player waits for it
    // (playing first and again over the VPN looked like two devices to the provider).
    remember {
        val vpn = app.tiviate.vpn.PiaVpn.prefs(context)
        if (vpn.autoConnect && app.tiviate.vpn.VpnProfiles.ready(context) && app.tiviate.vpn.PiaVpn.permissionIntent(context) == null &&
            app.tiviate.vpn.PiaVpn.status.value.state != app.tiviate.vpn.PiaVpn.State.ON
        ) app.tiviate.vpn.PiaVpn.startPending.value = true
        0
    }
    // Vivate: a setup (restored backup, web panel) that says to connect the VPN, on a box where Android hasn't
    // allowed it yet: ask Android at once and connect, instead of waiting for a visit to Settings.
    val vpnAllow = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == android.app.Activity.RESULT_OK) graph.appScope.launch { app.tiviate.vpn.PiaVpn.connectActive(context, graph.http) }
        // Refused: not asked again at every start, only after the next new setup (restore or web panel).
        else context.getSharedPreferences("vivate_prompts", android.content.Context.MODE_PRIVATE).edit().putBoolean("vpn_permission_refused", true).apply()
    }
    LaunchedEffect(Unit) {
        val vpn = app.tiviate.vpn.PiaVpn.prefs(context)
        val refused = context.getSharedPreferences("vivate_prompts", android.content.Context.MODE_PRIVATE).getBoolean("vpn_permission_refused", false)
        if (vpn.autoConnect && app.tiviate.vpn.VpnProfiles.ready(context) && !refused) app.tiviate.vpn.PiaVpn.permissionIntent(context)?.let { runCatching { vpnAllow.launch(it) } }
    }
    // Tiviate Mod: connect the PIA VPN at start when that is switched on (and Android already allowed it).
    LaunchedEffect(Unit) {
        val vpn = app.tiviate.vpn.PiaVpn.prefs(context)
        if (vpn.autoConnect && app.tiviate.vpn.VpnProfiles.ready(context) && app.tiviate.vpn.PiaVpn.permissionIntent(context) == null &&
            app.tiviate.vpn.PiaVpn.status.value.state != app.tiviate.vpn.PiaVpn.State.ON
        ) {
            graph.appScope.launch {
                // Tiviate Mod: where the connection is, for the weather, before the VPN says another country.
                if (graph.settings.settings.first().clockWeather) app.tiviate.data.Weather.rememberConnection(context, graph.http)
                app.tiviate.vpn.PiaVpn.connectActive(context, graph.http)
            }
        }
    }

    // Tiviate Mod: "Start in simple mode": each start (and so each TV start, with "Start Vivate when the TV turns on").
    LaunchedEffect(Unit) {
        if (graph.settings.settings.first().simpleOnStart) graph.settings.update { if (it.simpleMode) it else it.copy(simpleMode = true) }
    }

    // Tiviate Mod: the weather beside the clock, kept fresh while it's turned on.
    LaunchedEffect(Unit) { graph.appScope.launch { app.tiviate.data.Weather.run(context.applicationContext, graph.http, graph.settings.settings) } }
    // Tiviate Mod: the accounts' expiry and state (side menu, and the player's backup accounts).
    LaunchedEffect(Unit) { graph.appScope.launch { app.tiviate.data.AccountExpiry.run(graph) } }
    // Vivate: notifications show the VPN's state. On first start (and later starts while they're still off) Vivate
    // asks for them, unless the viewer chose "Don't ask again".
    VpnNotificationPrompt()
    // Vivate: the web panel (remote setup), while the viewer has it turned on.
    LaunchedEffect(Unit) {
        graph.appScope.launch {
            app.tiviate.data.RemoteSetup.run(context.applicationContext, graph.http, { remoteBackup(graph) }, app.tiviate.BuildConfig.VERSION_NAME)
        }
    }
    RemoteSetupPrompt()
    PasswordPrompt()
    // Vivate: remember the section in use, for "Start in: where I left off".
    LaunchedEffect(nav.current) {
        when (nav.current) {
            Screen.Library -> { app.tiviate.data.StartMode.noteSection(context, "library"); app.tiviate.data.StartMode.noteTitle(context, null) }
            is Screen.AddonDetails -> (nav.current as Screen.AddonDetails).let { d ->
                app.tiviate.data.StartMode.noteSection(context, "library")
                app.tiviate.data.StartMode.noteTitle(context, app.tiviate.data.StartMode.Title(d.type, d.id, d.name, d.poster))
            }
            Screen.Player, Screen.Guide -> { app.tiviate.data.StartMode.noteSection(context, "live"); app.tiviate.data.StartMode.noteTitle(context, null) }
            else -> Unit
        }
    }
    // Vivate: the installed addons (Settings → Addons).
    remember { app.tiviate.data.addons.Addons.load(context); 0 }
    // Tiviate Mod: channel line-ups laid over the playlist, again after each change and each sync.
    LaunchedEffect(Unit) {
        graph.appScope.launch {
            combine(
                graph.settings.settings.map { listOf(it.lineupsOn, it.lineups, it.lineupNumbers, it.lineupRest, it.activePlaylistId) },
                graph.playlists.playlists.map { list -> list.map { it.id to it.lastSyncAt } },
                app.tiviate.data.Lineups.changes,
            ) { a, b, c -> Triple(a, b, c) }
                .distinctUntilChanged()
                .collectLatest {
                    kotlinx.coroutines.delay(800)
                    runCatching { app.tiviate.data.Lineups.apply(graph) }
                }
        }
    }

    // Tiviate Mod: every time the app starts, is there a newer build on GitHub Releases?
    LaunchedEffect(Unit) {
        val pipPrefs = context.getSharedPreferences("vivate_update_session", android.content.Context.MODE_PRIVATE)
        if (pipPrefs.getBoolean("restore_pip", false)) {
            graph.settings.update { it.copy(pipOnHome = true) }
            pipPrefs.edit().remove("restore_pip").apply()
        }
        val s = graph.settings.settings.first()
        val now = System.currentTimeMillis()
        if (app.tiviate.BuildConfig.SELF_UPDATE && s.checkUpdates) {
            graph.settings.update { it.copy(lastUpdateCheck = now) }
            val latest = app.tiviate.data.update.UpdateChecker.latest(graph.http)
            if (latest != null && app.tiviate.data.update.UpdateChecker.shouldOffer(latest.version, app.tiviate.BuildConfig.VERSION_NAME, s.skippedUpdate)) {
                app.tiviate.ui.components.UpdatePrompt.release = latest
                app.tiviate.data.update.UpdateSession.updateDetected = true
                if (s.pipOnHome) {
                    context.getSharedPreferences("vivate_update_session", android.content.Context.MODE_PRIVATE).edit().putBoolean("restore_pip", true).apply()
                    graph.settings.update { it.copy(pipOnHome = false) }
                }
            }
        }
    }

    // A film or episode picked in the home screen's Watch Next row: its page (Resume is there).
    LaunchedEffect(Unit) {
        graph.openTitle.collect { pick ->
            val (playlistId, key) = pick ?: return@collect
            graph.openTitle.value = null
            val screen = when {
                key.startsWith("movie:") -> key.removePrefix("movie:").toLongOrNull()?.let { Screen.MovieDetails(playlistId, it) }
                else -> graph.library.progress(playlistId, key)?.seriesId?.let { Screen.SeriesDetails(playlistId, it) }
            } ?: return@collect
            if (graph.settings.settings.first().activePlaylistId != playlistId) graph.settings.update { it.copy(activePlaylistId = playlistId) }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) { nav.push(screen) }
        }
    }

    // A channel picked on the TV home screen: play it fullscreen.
    LaunchedEffect(Unit) {
        graph.openChannel.collect { pick ->
            val (playlistId, key) = pick ?: return@collect
            graph.openChannel.value = null
            val channel = graph.db.channels().byKey(playlistId, key) ?: return@collect
            val playlist = graph.playlists.get(playlistId) ?: return@collect
            if (graph.settings.settings.first().activePlaylistId != playlistId) graph.settings.update { it.copy(activePlaylistId = playlistId) }
            // The player lives on the main thread; the lookups above may have resumed elsewhere.
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                graph.player.tune(channel, playlist.userAgent)
                nav.replaceAll(Screen.Player)
            }
        }
    }

    BackHandler(enabled = nav.canGoBack) { nav.back() }
    LaunchedEffect(Unit) {
        graph.longBack.collect { if (nav.current != Screen.Player && nav.current !is Screen.Welcome && nav.current !is Screen.AddPlaylist) nav.replaceAll(Screen.Player) }
    }

    val videoLayout = remember { app.tiviate.ui.player.VideoLayout() }
    // Each screen fades in quickly; the video under it never moves layers, so this stays cheap.
    val fade = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(nav.current) { fadeInScreen(fade, app.tiviate.ui.theme.ThemeState.animations) }
    CompositionLocalProvider(LocalNavigator provides nav, app.tiviate.ui.player.LocalVideoLayout provides videoLayout, LocalFormFactor provides formFactor) {
        Box(Modifier.fillMaxSize().background(Tokens.Background)) {
            app.tiviate.ui.player.VideoHost(graph.player.engine)
            val playing by graph.player.engine.state.collectAsState()
            app.tiviate.ui.player.KeepScreenOn((playing.channelKey != null && !playing.isPaused) || nav.current == Screen.MultiView)
            // "Keep the channel playing in Settings": Settings then draws its own background around a small picture.
            val playInSettings by remember { graph.settings.screenSettings.map { it.playInSettings } }.collectAsState(false)
            // Only the player, the guide, search and sports let the video show through; every other screen is opaque.
            val opaque = nav.current != Screen.Player && nav.current != Screen.Guide && nav.current != Screen.Search && nav.current != Screen.Sports &&
                nav.current !is Screen.VodPlayer && !(nav.current == Screen.Settings && playInSettings)
            // Live TV stops on screens without the video (Settings, Movies & Series…) and plays again on the way back.
            // Films and multi-view play video of their own.
            LaunchedEffect(nav.current) {
                val screen = nav.current
                when {
                    screen is Screen.VodPlayer || screen == Screen.MultiView -> Unit
                    // "Keep the channel playing in Settings" holds for its own screens too (Remote buttons, Option cards…; Reddit).
                    playInSettings && screen.isPartOfSettings() -> Unit
                    opaque -> graph.player.pauseForScreen()
                    else -> graph.player.resumeAfterScreen()
                }
            }
            // Parental control: a locked channel waits for the PIN; locked Settings open only with it.
            val appSettings by graph.settings.settings.collectAsState(initial = app.tiviate.data.AppSettings())
            // Tiviate Mod: simple mode (TVs): only the fullscreen TV screen, whatever screen the app was on.
            val simple = appSettings.simpleMode && formFactor == FormFactor.TV
            LaunchedEffect(simple, nav.current) {
                val screen = nav.current
                if (simple && screen != Screen.Player && screen != Screen.Loading && screen != Screen.Welcome &&
                    screen !is Screen.AddPlaylist && screen !is Screen.Syncing
                ) nav.replaceAll(Screen.Player)
            }
            val pinRequest by graph.player.pinRequest.collectAsState()
            val unlocked by graph.player.unlocked.collectAsState()
            // "Stay unlocked: Ask every time": back on the live screens, the PIN is needed again (Settings' own screens keep it).
            LaunchedEffect(nav.current) {
                if (appSettings.unlockMinutes == app.tiviate.data.UNLOCK_EVERY_TIME && (nav.current == Screen.Player || nav.current == Screen.Guide)) graph.player.unlocked.value = false
            }
            // "Stay unlocked" for N minutes: locked again when the time is up.
            LaunchedEffect(unlocked) {
                val until = graph.player.unlockedUntil
                if (unlocked && until > 0) { kotlinx.coroutines.delay((until - System.currentTimeMillis()).coerceAtLeast(0)); graph.player.unlocked.value = false }
            }
            // A kids profile (Settings → Profiles): only live TV, the guide, Search and Sports without the PIN.
            val kids by graph.profiles.kidsOn.collectAsState(initial = false)
            // With no PIN (forgotten and recovered) nothing could open it: the kids profile then asks nothing.
            val grownUpsOnly = kids && !unlocked && appSettings.pinHash != null && nav.current !in KIDS_SCREENS
            val settingsLocked = grownUpsOnly || (nav.current == Screen.Settings && appSettings.lockSettings && appSettings.pinHash != null && !unlocked)
            val reminderDue by graph.reminderDue.collectAsState()
            val restoreUri by graph.restoreRequest.collectAsState()
            // Profiles: "Who's watching?" once when the player first shows (with two or more), and from the side menu.
            val askProfile by graph.askProfile.collectAsState()
            var askedAtStart by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(appSettings.profiles, nav.current) {
                if (!askedAtStart && appSettings.profiles && nav.current == Screen.Player) {
                    askedAtStart = true
                    if (graph.db.profiles().all().size > 1) graph.askProfile.value = true
                }
            }
            // Tiviate closed with a crash last time: offer to send the report, once (an imd-tv idea, 0.7.4).
            val appContext = androidx.compose.ui.platform.LocalContext.current
            // Vivate: offered once per crash (a dialog that can't be answered mustn't come back at every start).
            var crashOffer by androidx.compose.runtime.saveable.rememberSaveable {
                val crash = app.tiviate.data.Logs.lastCrash(appContext.filesDir)
                val prefs = appContext.getSharedPreferences("vivate_prompts", android.content.Context.MODE_PRIVATE)
                val id = crash?.hashCode()?.toString()
                mutableStateOf(id != null && prefs.getString("crash_offered", null) != id).also { if (id != null) prefs.edit().putString("crash_offered", id).apply() }
            }
            // (Back for the crash question is registered with the dialog, after the screens: registered here, the
            // guide's own Back came later and won, so Back couldn't close it.)
            // "Send crash and problem reports automatically" (Settings → About): no question, the report goes by itself.
            LaunchedEffect(Unit) {
                if (crashOffer && app.tiviate.data.Reports.available && graph.settings.settings.first().autoCrashReports) {
                    crashOffer = false
                    graph.appScope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { app.tiviate.data.Reports.send(appContext, graph.http, "crash", "") } }
                }
            }
            // Vivate: a restore in progress also keeps the keys and the focus away from the screen behind it.
            val restoring by RestoreProgress.state.collectAsState()
            val dialogOpen = app.tiviate.ui.library.TitleMenuState.item != null || app.tiviate.ui.components.UpdatePrompt.release != null || pinRequest != null || settingsLocked || reminderDue != null || askProfile || crashOffer || restoreUri != null || restoring != null
            // The dialog kept the focus away from the screen; when it closes, hand the focus back
            // (otherwise nothing is focused and the first key press is lost).
            val screensFocus = remember { androidx.compose.ui.focus.FocusRequester() }
            var wasOpen by remember { mutableStateOf(false) }
            LaunchedEffect(dialogOpen) {
                if (wasOpen && !dialogOpen) {
                    for (i in 0 until 10) {
                        if (runCatching { screensFocus.requestFocus() }.isSuccess) break
                        kotlinx.coroutines.delay(16)
                    }
                }
                wasOpen = dialogOpen
            }
            Box(
                Modifier.fillMaxSize().then(if (opaque) Modifier.background(Tokens.Background) else Modifier).graphicsLayer { alpha = fade.value }
                    // While the update dialog is open the screen behind it gets no focus and no keys.
                    // Vivate: Back is never swallowed (it closes the dialog), and a key that finds the focus behind an
                    // open dialog sends it to the dialog: the crash offer could be left with the focus on the guide
                    // behind it, every key lost, and back at every start (a viewer had to reinstall).
                    .onPreviewKeyEvent { e ->
                        if (!dialogOpen || e.key == androidx.compose.ui.input.key.Key.Back) false
                        else { app.tiviate.ui.player.DialogFocus.pull(); true }
                    }
                    .focusProperties { onEnter = { if (dialogOpen) cancelFocusChange() } }
                    .focusRequester(screensFocus)
                    .focusGroup()
                    // Phones and tablets: keep clear of the status bar, navigation bar and camera cut-out.
                    .then(if (formFactor != FormFactor.TV && !immersive) Modifier.safeDrawingPadding() else Modifier),
            ) {
            // The restore question takes Back over the screens behind it (GitHub #45): theirs give way while it is up.
            androidx.compose.runtime.CompositionLocalProvider(LocalScreenActive provides (restoreUri == null)) {
            when (val screen = nav.current) {
                Screen.Loading -> Unit
                Screen.Welcome -> WelcomeScreen()
                is Screen.AddPlaylist -> AddPlaylistScreen(screen.type, screen.editId)
                is Screen.Syncing -> SyncingScreen(screen.playlistId, screen.isEdit)
                Screen.Player -> when {
                    simple -> app.tiviate.ui.simple.SimpleTvScreen()
                    phoneLayout && portrait -> app.tiviate.ui.phone.PhoneHome()
                    else -> PlayerScreen()
                }
                Screen.Guide -> if (phoneLayout) app.tiviate.ui.phone.PhoneGuide() else GuideScreen()
                Screen.Search -> SearchScreen()
                Screen.Sports -> SearchScreen(sports = true)
                is Screen.ManageChannels -> app.tiviate.ui.organise.ManageChannelsScreen(screen.playlistId, screen.category, screen.reorder)
                is Screen.ManageGroups -> app.tiviate.ui.organise.ManageGroupsScreen(screen.playlistId)
                is Screen.ManageLibraryGroups -> app.tiviate.ui.organise.ManageLibraryGroupsScreen(screen.playlistId, screen.series)
                Screen.OptionCards -> app.tiviate.ui.organise.OptionCardsScreen()
                Screen.RemoteButtonSettings -> app.tiviate.ui.organise.RemoteButtonsScreen()
                Screen.Settings -> SettingsScreen()
                Screen.Library -> app.tiviate.ui.library.LibraryScreen()
                is Screen.AddonDetails -> app.tiviate.ui.library.AddonDetailsScreen(screen.type, screen.id, screen.name, screen.poster)
                is Screen.Person -> app.tiviate.ui.library.PersonScreen(screen.playlistId, screen.personId)
                is Screen.LibraryAll -> app.tiviate.ui.library.LibraryAllScreen(screen.series, screen.category, screen.all, screen.newest)
                is Screen.MovieDetails -> app.tiviate.ui.library.MovieDetailsScreen(screen.playlistId, screen.streamId)
                is Screen.SeriesDetails -> app.tiviate.ui.library.SeriesDetailsScreen(screen.playlistId, screen.seriesId)
                is Screen.VodPlayer -> app.tiviate.ui.library.VodPlayerScreen(screen.item)
                Screen.Recordings -> app.tiviate.ui.library.RecordingsScreen()
                Screen.Downloads -> app.tiviate.ui.library.RecordingsScreen(downloadsOnly = true)
                Screen.MultiView -> app.tiviate.ui.player.MultiViewScreen()
            }
            }
            }
            // The channel couldn't play and another playlist's copy took over: said once, when it starts playing
            // (fullscreen, the guide preview and the phone's Live screen alike).
            val from by graph.player.playingFrom.collectAsState()
            var told by remember { mutableStateOf<Long?>(null) }
            var toast by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(from?.channel?.id, playing.isPlaying) {
                val copy = from
                if (copy == null) told = null
                else if (playing.isPlaying && told != copy.channel.id) { told = copy.channel.id; toast = tf("Playing from %s", copy.playlist.name) }
            }
            LaunchedEffect(toast) { if (toast != null) { kotlinx.coroutines.delay(3_000); toast = null } }
            toast?.let { app.tiviate.ui.player.Toast(it) }
            app.tiviate.ui.components.UpdatePrompt.release?.let { r -> app.tiviate.ui.components.UpdateDialog(r) { app.tiviate.ui.components.UpdatePrompt.release = null } }
            fun unlock(pin: String): Boolean {
                if (!app.tiviate.data.Parental.matches(appSettings, pin)) return false
                graph.player.unlock()
                return true
            }
            when {
                pinRequest != null -> app.tiviate.ui.components.PinDialog(
                    t("This channel is locked. Enter the PIN"),
                    onPin = { pin -> unlock(pin).also { ok -> if (ok) { val retry = pinRequest; graph.player.pinRequest.value = null; retry?.invoke() } } },
                    onCancel = { graph.player.pinRequest.value = null },
                )
                askProfile -> app.tiviate.ui.profiles.ProfilePicker(onDone = { graph.askProfile.value = false })
                crashOffer -> { androidx.activity.compose.BackHandler { crashOffer = false; app.tiviate.data.Logs.forgetCrash(appContext.filesDir) }; app.tiviate.ui.player.ChoiceDialog(
                    t("Vivate closed unexpectedly last time"),
                    listOfNotNull(
                        // With the relay running: straight to the developer, now or every time (owner, 4 Dec 2026).
                        if (app.tiviate.data.Reports.available) app.tiviate.ui.player.Choice(t("Send to the developer"), false) {
                            crashOffer = false
                            graph.appScope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { app.tiviate.data.Reports.send(appContext, graph.http, "crash", "") } }
                        } else null,
                        if (app.tiviate.data.Reports.available) app.tiviate.ui.player.Choice(t("Always send crash and problem reports"), false) {
                            crashOffer = false
                            graph.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                graph.settings.update { it.copy(autoCrashReports = true) }
                                runCatching { app.tiviate.data.Reports.send(appContext, graph.http, "crash", "") }
                            }
                        } else null,
                        // Owner (13 Dec 2026): sending to the developer is the option; sharing the log only without it.
                        if (!app.tiviate.data.Reports.available) app.tiviate.ui.player.Choice(t("Send a report"), false) {
                            crashOffer = false
                            graph.appScope.launch(kotlinx.coroutines.Dispatchers.Main) { app.tiviate.data.Logs.share(appContext) }
                        } else null,
                        app.tiviate.ui.player.Choice(t("Not now"), false) { crashOffer = false; app.tiviate.data.Logs.forgetCrash(appContext.filesDir) },
                    ),
                    message = t("A report helps fix it. Logins are taken out of it."),
                    tag = "crash_offer", onDismiss = { crashOffer = false; app.tiviate.data.Logs.forgetCrash(appContext.filesDir) },
                ) }
                grownUpsOnly -> app.tiviate.ui.components.PinDialog(t("This is for grown-ups. Enter the PIN"), onPin = ::unlock, onCancel = { nav.back() })
                settingsLocked -> app.tiviate.ui.components.PinDialog(t("Enter the PIN to open Settings"), onPin = ::unlock, onCancel = { nav.back() })
                // A restore replaces the settings: with Settings locked, the PIN comes first.
                restoreUri != null && appSettings.lockSettings && appSettings.pinHash != null && !unlocked ->
                    app.tiviate.ui.components.PinDialog(t("Enter the PIN to open Settings"), onPin = ::unlock, onCancel = { graph.restoreRequest.value = null })
                restoreUri != null -> restoreUri?.let { uri -> app.tiviate.ui.settings.RestoreBackupDialog(uri) { graph.restoreRequest.value = null } }
                reminderDue != null -> reminderDue?.let { r ->
                    app.tiviate.ui.components.ReminderPrompt(r, onWatch = {
                        graph.reminderDue.value = null
                        graph.openChannel.value = r.playlistId to r.stableKey // plays it fullscreen (locked channels ask for the PIN)
                    }, onDismiss = { graph.reminderDue.value = null })
                }
            }
            // Vivate: Hold OK on a film or series (My Library, watched, hide…), over whichever screen it was held on.
            app.tiviate.ui.library.TitleMenuHost()
            // Vivate: drawn last, over every screen. It used to sit under them, so a restore started on the welcome
            // screen (backup sent from the phone) showed nothing until Vivate restarted by itself minutes later.
            RestoreProgressScreen()
        }
    }
}

/** Each new screen fades in from 60 % (or appears at once with Animations off). */
internal suspend fun fadeInScreen(fade: androidx.compose.animation.core.Animatable<Float, androidx.compose.animation.core.AnimationVector1D>, animate: Boolean) {
    if (animate) {
        fade.snapTo(0.6f)
        fade.animateTo(1f, androidx.compose.animation.core.tween(160, easing = androidx.compose.animation.core.FastOutSlowInEasing))
    } else {
        // A fade cut short by the previous screen change must not leave everything dimmed.
        fade.snapTo(1f)
    }
}

@Composable
private fun VpnNotificationPrompt() {
    val context = androidx.compose.ui.platform.LocalContext.current
    if (android.os.Build.VERSION.SDK_INT < 33) return
    val prefs = remember { context.getSharedPreferences("vivate_prompts", android.content.Context.MODE_PRIVATE) }
    fun granted() = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
    var show by remember { mutableStateOf(!granted() && !prefs.getBoolean("vpn_notifications_never", false)) }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) {
            // Android stops showing its own question after two refusals: open Vivate's notification settings instead.
            runCatching {
                context.startActivity(
                    android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }
    if (!show) return
    app.tiviate.ui.player.ChoiceDialog(
        app.tiviate.ui.t("Turn on notifications?"),
        listOf(
            app.tiviate.ui.player.Choice(app.tiviate.ui.t("Allow notifications"), true) { show = false; ask.launch(android.Manifest.permission.POST_NOTIFICATIONS) },
            app.tiviate.ui.player.Choice(app.tiviate.ui.t("Not now"), false) { show = false },
            app.tiviate.ui.player.Choice(app.tiviate.ui.t("Don't ask again"), false) { show = false; prefs.edit().putBoolean("vpn_notifications_never", true).apply() },
        ),
        message = app.tiviate.ui.t("Vivate uses a notification to show whether the VPN is connected, and to keep it running."),
        tag = "vpn_notifications_prompt",
        onDismiss = { show = false },
    )
}

internal suspend fun remoteBackup(graph: app.tiviate.AppGraph): String =
    app.tiviate.data.backup.Backup(graph.db, graph.settings, app.tiviate.BuildConfig.VERSION_NAME, graph.appContext).toJson()

/** Vivate: a setup sent from the web panel: apply it after the viewer says yes (or straight away if they chose so). */
@Composable
private fun RemoteSetupPrompt() {
    val graph = LocalGraph.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val inc by app.tiviate.data.RemoteSetup.incoming.collectAsState()
    val current = inc ?: return
    fun apply() {
        scope.launch {
            val error = runCatching { app.tiviate.ui.settings.restoreJson(graph, current.backup) }.exceptionOrNull()?.message
            app.tiviate.data.RemoteSetup.answer(context, graph.http, current, true, error)
            if (error == null) (context as? android.app.Activity)?.recreate()
        }
    }
    if (current.auto) { LaunchedEffect(current.at) { apply() }; return }
    app.tiviate.ui.player.ChoiceDialog(
        app.tiviate.ui.t("Apply setup from the web panel?"),
        listOf(
            app.tiviate.ui.player.Choice(app.tiviate.ui.t("Apply"), true) { apply() },
            app.tiviate.ui.player.Choice(app.tiviate.ui.t("Decline"), false) { scope.launch { app.tiviate.data.RemoteSetup.answer(context, graph.http, current, false) } },
        ),
        message = app.tiviate.ui.t("It replaces this box's setup:") + " " + current.summary,
        tag = "remote_setup_prompt",
        onDismiss = { scope.launch { app.tiviate.data.RemoteSetup.answer(context, graph.http, current, false) } },
    )
}

/** Vivate: how far a backup restore has got (text, 0..1); null when none runs. */
object RestoreProgress {
    val state = kotlinx.coroutines.flow.MutableStateFlow<Pair<String, Float>?>(null)
    /** "Continue" was pressed: the restore goes on in the background. */
    @Volatile var skipped = false
}

/** Vivate: a locked backup's password, asked from wherever the restore started. */
object PasswordRequest {
    val pending = kotlinx.coroutines.flow.MutableStateFlow<kotlinx.coroutines.CompletableDeferred<String?>?>(null)
    @Volatile var wrong = false
    suspend fun ask(): String? {
        val d = kotlinx.coroutines.CompletableDeferred<String?>()
        pending.value = d
        return try { d.await() } finally { pending.value = null }
    }
}

@Composable
private fun PasswordPrompt() {
    val d by PasswordRequest.pending.collectAsState()
    val deferred = d ?: return
    var text by remember(deferred) { mutableStateOf("") }
    androidx.compose.ui.window.Dialog(onDismissRequest = { deferred.complete(null) }) {
        androidx.compose.foundation.layout.Column(
            androidx.compose.ui.Modifier.width(440.dp).background(Tokens.Surface, Tokens.Shape).padding(24.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
        ) {
            androidx.tv.material3.Text(t("This backup has a password"), style = androidx.compose.ui.text.TextStyle(color = Tokens.Cyan, fontSize = Tokens.HeadingSize, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
            if (PasswordRequest.wrong) androidx.tv.material3.Text(t("Wrong password. Try again."), style = androidx.compose.ui.text.TextStyle(color = Tokens.Danger, fontSize = Tokens.CaptionSize))
            app.tiviate.ui.components.TvTextField(t("Password"), text, { text = it }, tag = "backup_password", password = true)
            app.tiviate.ui.components.ActionButton(t("Restore"), { PasswordRequest.wrong = false; deferred.complete(text) }, primary = true, tag = "backup_password_ok")
            app.tiviate.ui.components.ActionButton(t("Cancel"), { PasswordRequest.wrong = false; deferred.complete(null) }, tag = "backup_password_cancel")
        }
    }
}

@Composable
private fun RestoreProgressScreen() {
    val p by RestoreProgress.state.collectAsState()
    val (text, fraction) = p ?: return
    val shown by androidx.compose.animation.core.animateFloatAsState(fraction, label = "restore")
    // Vivate: Back doesn't close Vivate halfway through a restore ("Continue" is the way out).
    androidx.activity.compose.BackHandler {}
    androidx.compose.foundation.layout.Box(
        androidx.compose.ui.Modifier.fillMaxSize().background(Tokens.Background.copy(alpha = 0.94f))
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .focusable(),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        androidx.compose.foundation.layout.Column(
            androidx.compose.ui.Modifier.width(420.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp),
        ) {
            androidx.tv.material3.Text(t("Restoring backup"), style = androidx.compose.ui.text.TextStyle(color = Tokens.Cyan, fontSize = Tokens.HeadingSize, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
            androidx.tv.material3.Text(text, style = androidx.compose.ui.text.TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize))
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxWidth().height(8.dp).background(Tokens.Raised, Tokens.PillShape)) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxWidth(shown.coerceIn(0f, 1f)).fillMaxHeight().background(Tokens.Cyan, Tokens.PillShape))
            }
            // Once the setup itself is back (playlists still loading), Vivate can be used straight away.
            if (fraction > 0.05f) {
                val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
                val focus = remember { androidx.compose.ui.focus.FocusRequester() }
                app.tiviate.ui.components.ActionButton(t("Continue (keep loading in the background)"), {
                    RestoreProgress.skipped = true
                    RestoreProgress.state.value = null
                    activity?.recreate()
                }, modifier = androidx.compose.ui.Modifier.focusRequester(focus), primary = true, tag = "restore_continue")
                LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
            }
            androidx.tv.material3.Text(t("Keep Vivate open. It restarts when it's done."), style = androidx.compose.ui.text.TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
        }
    }
}
