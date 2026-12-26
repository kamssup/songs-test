@file:OptIn(ExperimentalMaterial3Api::class)

package com.abinaavk.songs.ui

import androidx.compose.ui.graphics.SolidColor
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.runtime.derivedStateOf

import androidx.compose.animation.animateColorAsState

import androidx.compose.ui.graphics.Brush

import androidx.compose.ui.draw.drawBehind

import androidx.compose.ui.draw.shadow

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.platform.LocalFocusManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.abinaavk.songs.BuildConfig
import com.abinaavk.songs.core.Fmt
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.abinaavk.songs.AppGraph
import com.abinaavk.songs.MainActivity
import com.abinaavk.songs.core.ApiException
import com.abinaavk.songs.core.Playlist
import com.abinaavk.songs.core.SyncMath
import com.abinaavk.songs.core.Track
import com.abinaavk.songs.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URLEncoder
import java.util.Calendar

/** Extra actions for a song's menu on some pages (for example "Remove from this playlist"). */
data class MenuExtra(val label: String, val icon: ImageVector, val run: () -> Unit)

/** App-wide UI state and actions, shared by every screen. */
class AppUi(val graph: AppGraph, val activity: MainActivity, val nav: NavHostController) {
    var playerOpen by mutableStateOf(false)
    var menuTrack by mutableStateOf<Track?>(null)
    var menuExtras by mutableStateOf<List<MenuExtra>>(emptyList())
    var addToPlaylist by mutableStateOf<List<Track>?>(null)
    /** The "New playlist" dialog (opened from Library's + button). */
    var newPlaylist by mutableStateOf(false)
    /** The profile drawer (opened from the avatar). */
    var drawerOpen by mutableStateOf(false)
    /** Home's search field was tapped: the Search tab opens with its field ready to type in. */
    var focusSearch by mutableStateOf(false)
    /** A sheet to open over the full player: lyrics, queue, devices or sleep. */
    var playerSheet by mutableStateOf<String?>(null)
    /** The device picker opened from the mini player (the full player has its own). */
    var devicesOpen by mutableStateOf(false)
    /** The Jam sheet (listen together), opened from the player, the profile menu or an invite link. */
    var jamOpen by mutableStateOf(false)
    /** The song whose details ("View credits") are showing. */
    var creditsTrack by mutableStateOf<Track?>(null)
    /** Likes changed since the lists last loaded (on this phone or another device), so hearts update at once. */
    val likes get() = graph.likes

    fun liked(t: Track): Boolean = likes[t.id] ?: t.liked

    val sync get() = graph.player.sync

    fun trackMenu(t: Track, extras: List<MenuExtra> = emptyList()) { menuTrack = t; menuExtras = extras }

    /** The tab the page on screen belongs to: every tab keeps its own pages, so Back returns where you came from. */
    val currentTab: String get() = tabOf(nav.currentBackStackEntry?.destination?.route)

    /** Opens an inner page inside the current tab (Liked Songs opened from Library stays in Library). */
    fun go(route: String) {
        playerOpen = false
        drawerOpen = false
        val tab = currentTab
        if (tab == route) { nav.popBackStack(rootRoute(tab), inclusive = false); return }   // Downloads inside Downloads
        nav.navigate("$tab/$route") { launchSingleTop = true }
    }

    /**
     * A bottom tab. Tapping another tab opens its first page (Home stays underneath, so Back from a tab's first page
     * goes Home); tapping the tab you're on goes back to its first page.
     */
    fun tab(key: String) {
        playerOpen = false
        drawerOpen = false
        val start = nav.graph.findStartDestination().id
        if (key == "home") { nav.popBackStack(start, inclusive = false); return }
        if (key == currentTab) { nav.popBackStack(rootRoute(key), inclusive = false); return }
        nav.navigate(rootRoute(key)) {
            popUpTo(start) { inclusive = false }
            launchSingleTop = true
        }
    }

    /** One step back: the drawer, then the page before this one in this tab, then Home. False at Home's first page. */
    fun back(): Boolean {
        if (drawerOpen) { drawerOpen = false; return true }
        if (nav.previousBackStackEntry != null) { nav.popBackStack(); return true }
        return false
    }

    fun like(t: Track, liked: Boolean) = graph.like(t, liked)

    /** Song radio: the song, then songs like it. */
    fun startRadio(t: Track) {
        graph.scope.launch {
            val r = runCatching { graph.api.radio(t.id) }.getOrNull()
            if (r == null || r.items.isEmpty()) { graph.toast("Couldn't start a radio for this song right now."); return@launch }
            sync?.playTracks(r.items, 0)
            graph.toast("Playing ${r.name}")
        }
    }

    fun share(t: Track) {
        val link = graph.api.url("track/${t.id}").toString()     // opens the song (the app, or the website)
        val text = listOf(t.title, artistLine(t)).filter { it.isNotBlank() }.joinToString(" by ") + "\n" + link
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        runCatching { activity.startActivity(Intent.createChooser(send, "Share song")) }
    }

    fun openWeb(path: String) {
        val url = graph.api.url(path).toString()
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    companion object {
        fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        val TAB_KEYS = listOf("home", "search", "library", "downloads")
        /** "library/playlist/{id}" and "library?tab={tab}" both belong to the library tab. */
        fun tabOf(route: String?): String = route?.substringBefore('?')?.substringBefore('/')?.takeIf { it in TAB_KEYS } ?: "home"
        fun isRoot(route: String?): Boolean = route != null && !route.contains('/')
        fun rootRoute(key: String): String = if (key == "library") "library?tab={tab}" else key
    }
}

val LocalApp = staticCompositionLocalOf<AppUi> { error("No AppUi") }

/** The activity's Back dispatcher, given back to the pages (NavHost itself gets a private one). */
private val LocalRealBack = staticCompositionLocalOf<OnBackPressedDispatcherOwner?> { null }

@Composable
private fun Page(content: @Composable () -> Unit) {
    val real = LocalRealBack.current
    if (real != null) CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides real, content = content) else content()
}

@Composable
fun SongsRoot(activity: MainActivity) {
    val graph = activity.graph
    val user by graph.user.collectAsState()
    if (user == null) LoginScreen(activity) else MainScaffold(activity)
}

private data class Tab(val route: String, val label: String, val on: ImageVector, val off: ImageVector)

private val TABS = listOf(
    Tab("home", "Home", Icons.Rounded.Home, Icons.Outlined.Home),
    Tab("search", "Search", Icons.Rounded.Search, Icons.Rounded.Search),
    Tab("library", "Your Library", Icons.Rounded.LibraryMusic, Icons.Outlined.LibraryMusic),
    Tab("downloads", "Downloads", Icons.Rounded.DownloadForOffline, Icons.Outlined.DownloadForOffline),
)

@Composable
private fun MainScaffold(activity: MainActivity) {
    val graph = activity.graph
    val e = LocalEcho.current
    val nav = rememberNavController()
    val app = remember(nav) { AppUi(graph, activity, nav) }
    val snack = remember { SnackbarHostState() }

    // Short, themed messages: the default snackbar stayed 4 s in light colours over the dark app.
    LaunchedEffect(Unit) {
        graph.messages.collect { msg ->
            snack.currentSnackbarData?.dismiss()
            launch { snack.showSnackbar(msg, duration = SnackbarDuration.Indefinite) }
            launch { delay(2200); if (snack.currentSnackbarData?.visuals?.message == msg) snack.currentSnackbarData?.dismiss() }
        }
    }
    // The sign-in screen's keyboard could stay open over Home after signing in.
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    LaunchedEffect(Unit) {
        focus.clearFocus(force = true)
        keyboard?.hide()
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).hide(WindowInsetsCompat.Type.ime())
    }
    LaunchedEffect(Unit) {
        activity.askNotificationPermission()
        graph.refreshMe()
        graph.loadServerSettings()
    }
    // After the first song plays here, ask Android once to let Songs run without battery limits, so music and syncing
    // carry on in the background on a weak connection. (Not in the test build: its scripted runs can't answer it.)
    LaunchedEffect(Unit) {
        if (BuildConfig.DEBUG) return@LaunchedEffect
        graph.nowPlaying.first { it.playing }
        delay(5_000)
        activity.askBackgroundPermission()
    }
    LaunchedEffect(Unit) {
        activity.incoming.collect { inc ->
            when (inc) {
                MainActivity.Incoming.OpenPlayer -> app.playerOpen = true
                is MainActivity.Incoming.SignInError -> graph.toast(inc.message)
            }
            activity.incoming.resetReplayCache()
        }
    }

    val settings by graph.settings.values.collectAsState()
    val reduce = settings.reduceMotion
    val drawer = rememberDrawerState(DrawerValue.Closed)
    LaunchedEffect(app.drawerOpen) { if (app.drawerOpen) drawer.open() else drawer.close() }
    LaunchedEffect(drawer.currentValue) { if (drawer.currentValue == DrawerValue.Closed) app.drawerOpen = false }
    // Inner pages slide in a little from the right; tabs cross-fade. Short, so taps never feel slow.
    fun isTab(route: String?) = AppUi.isRoot(route)

    val realBackOwner = LocalOnBackPressedDispatcherOwner.current
    val navBackOwner = remember(activity) {
        object : OnBackPressedDispatcherOwner {
            override val onBackPressedDispatcher = OnBackPressedDispatcher()
            override val lifecycle: Lifecycle get() = activity.lifecycle
        }
    }
    CompositionLocalProvider(LocalApp provides app, LocalReduceMotion provides reduce, LocalRealBack provides realBackOwner) {
        ModalNavigationDrawer(
            drawerState = drawer,
            gesturesEnabled = drawer.isOpen,
            drawerContent = { ProfileDrawer(app) },
        ) {
        Box(Modifier.fillMaxSize().background(e.bg).background(themeDots())) {
            Afterglow(app)
            AskFirstHost()
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = { TopBar(app) },
                bottomBar = {
                    Column(Modifier.background(Brush.verticalGradient(0f to e.bg.copy(alpha = 0f), 0.18f to e.bg.copy(alpha = 0.94f), 1f to e.bg)).navigationBarsPadding()) {
                        MiniPlayer(app)
                        if (app.devicesOpen && !app.playerOpen) DevicesSheet(app, onClose = { app.devicesOpen = false })
                        BottomTabs(app)
                    }
                },
                snackbarHost = {
                    SnackbarHost(snack) { data ->
                        Snackbar(
                            data, shape = RoundedCornerShape(10.dp),
                            containerColor = e.elev2, contentColor = e.text,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                },
            ) { pad ->
                // The pages get the real Back dispatcher (for the editors and sheets inside them), but NavHost gets a
                // private one, so its own Back handling never competes with the one below: one rule decides Back.
                CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides navBackOwner) {
                NavHost(
                    nav, startDestination = "home", modifier = Modifier.padding(pad),
                    enterTransition = {
                        when {
                            reduce -> EnterTransition.None
                            isTab(targetState.destination.route) -> fadeIn(tween(150))
                            else -> fadeIn(tween(180)) + slideInHorizontally(tween(220)) { it / 8 }
                        }
                    },
                    exitTransition = { if (reduce) ExitTransition.None else fadeOut(tween(120)) },
                    popEnterTransition = { if (reduce) EnterTransition.None else fadeIn(tween(160)) },
                    popExitTransition = {
                        when {
                            reduce -> ExitTransition.None
                            isTab(initialState.destination.route) -> fadeOut(tween(120))
                            else -> fadeOut(tween(160)) + slideOutHorizontally(tween(200)) { it / 8 }
                        }
                    },
                ) {
                    composable("home") { Page { HomeScreen() } }
                    composable("search") { Page { SearchScreen() } }
                    composable("library?tab={tab}", arguments = listOf(navArgument("tab") { type = NavType.StringType; nullable = true; defaultValue = null })) {
                        Page { LibraryScreen(it.arguments?.getString("tab")) }
                    }
                    composable("downloads") { Page { DownloadsScreen() } }
                    // Every tab has its own copy of the inner pages, so each tab keeps its own history.
                    for (p in AppUi.TAB_KEYS) {
                        composable("$p/album/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { Page { AlbumScreen(it.arguments?.getLong("id") ?: 0) } }
                        composable("$p/artist/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { Page { ArtistScreen(it.arguments?.getLong("id") ?: 0) } }
                        composable("$p/playlist/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { Page { PlaylistScreen(it.arguments?.getLong("id") ?: 0) } }
                        composable("$p/liked") { Page { LikedScreen() } }
                        composable("$p/songs") { Page { AllSongsScreen() } }
                        if (p != "downloads") composable("$p/downloads") { Page { DownloadsScreen() } }
                        composable("$p/genre/{name}", arguments = listOf(navArgument("name") { type = NavType.StringType })) { Page { GenreScreen(it.arguments?.getString("name").orEmpty()) } }
                        composable("$p/mix/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { Page { MixScreen(it.arguments?.getString("id").orEmpty()) } }
                        composable("$p/account") { Page { AccountScreen() } }
                        composable("$p/settings") { Page { SettingsScreen() } }
                        composable("$p/settings/{section}", arguments = listOf(navArgument("section") { type = NavType.StringType })) {
                            Page { SettingsSection(it.arguments?.getString("section").orEmpty()) }
                        }
                        composable("$p/stats") { Page { StatsScreen() } }
                        composable("$p/wrapped") { Page { WrappedScreen() } }
                        composable("$p/recent") { Page { RecentsScreen() } }
                    }
                }
                }
            }
            // Back (button or swipe) always goes one page back in this tab, then Home. The player, sheets and editors
            // register their own Back later, so they still close first.
            val backEntry by nav.currentBackStackEntryAsState()
            BackHandler(enabled = app.drawerOpen || (backEntry != null && nav.previousBackStackEntry != null)) { app.back() }
            AnimatedVisibility(
                app.playerOpen,
                enter = if (reduce) fadeIn(tween(1)) else slideInVertically(tween(280)) { it } + fadeIn(tween(200)),
                exit = if (reduce) fadeOut(tween(1)) else slideOutVertically(tween(240)) { it } + fadeOut(tween(240)),
            ) {
                NowPlaying(app)
            }
            JamSheet(app)
            JamJoinPrompt(app)
            SharedLinkHandler(app)
            TrackMenuSheet(app)
            PlaylistPicker(app)
            CreditsDialog(app)
            UpdatePermission(app)
            RemoteVolumePill(app)
        }
        }
    }
}

/** The menu that slides in from the avatar: who you are, your stats, recents, downloads and settings. */
@Composable
private fun ProfileDrawer(app: AppUi) {
    val e = LocalEcho.current
    val user by app.graph.user.collectAsState()
    val ui by app.graph.player.ui.collectAsState()
    val cfg by app.graph.config.collectAsState()
    fun go(route: String) { app.drawerOpen = false; app.go(route) }
    ModalDrawerSheet(drawerContainerColor = e.panel, drawerContentColor = e.text, modifier = Modifier.width(310.dp)) {
        Spacer(Modifier.statusBarsPadding().height(12.dp))
        user?.let { u ->
            Row(
                Modifier.fillMaxWidth().clickable { go("account") }.padding(horizontal = 20.dp, vertical = 14.dp).testTag("drawer-profile"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(u.display_name.ifBlank { u.email }, 52, avatarId = u.avatar_id)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(u.display_name.ifBlank { u.email }, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = e.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("View profile", style = MaterialTheme.typography.bodySmall, color = e.muted)
                }
            }
        }
        HorizontalDivider(color = e.line, modifier = Modifier.padding(vertical = 6.dp))
        DrawerItem(Icons.Rounded.BarChart, "Listening stats") { go("stats") }
        if (!cfg?.wrapped_years.isNullOrEmpty()) DrawerItem(Icons.Rounded.AutoAwesome, "Your ${cfg?.wrapped_years?.first()} Wrapped", Modifier.testTag("drawer-wrapped")) { go("wrapped") }
        DrawerItem(Icons.Rounded.History, "Recents") { go("recent") }
        DrawerItem(Icons.Rounded.DownloadForOffline, "Downloads") { go("downloads") }
        DrawerItem(Icons.Rounded.Groups, ui.jam?.let { "Jam · ${it.code}" } ?: "Jam: listen together", Modifier.testTag("drawer-jam")) {
            app.drawerOpen = false
            app.jamOpen = true
        }
        DrawerItem(Icons.Rounded.Settings, "Settings and privacy", Modifier.testTag("drawer-settings")) { go("settings") }
        Spacer(Modifier.weight(1f))
        Text("Songs ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = e.muted,
            modifier = Modifier.padding(20.dp).navigationBarsPadding())
    }
}

@Composable
private fun DrawerItem(icon: ImageVector, text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val e = LocalEcho.current
    Row(
        modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = e.text, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(18.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), color = e.text)
    }
}

private fun greeting(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
    in 5..11 -> "Good morning"
    in 12..16 -> "Good afternoon"
    else -> "Good evening"
}

/** Big screen titles beside the avatar on the tabs, and a back arrow with a title on the inner pages. */
private val COLLECTION_ROUTES = listOf("album/", "artist/", "playlist/", "liked", "songs", "genre/", "mix/")

@Composable
private fun TopBar(app: AppUi) {
    val e = LocalEcho.current
    val back by app.nav.currentBackStackEntryAsState()
    val full = back?.destination?.route.orEmpty()
    val root = AppUi.isRoot(full)
    val tab = if (root) TABS.firstOrNull { it.route == AppUi.tabOf(full) } else null
    val route = if (root) full else full.substringAfter('/')
    val canGoBack = !root && app.nav.previousBackStackEntry != null
    // Song-list pages (playlists, albums, Liked Songs...) draw their own bar over the cover, so the page starts at the top.
    if (!root && COLLECTION_ROUTES.any { route.startsWith(it) }) return
    // Home has the website's header: the Songs logo and name, the profile picture, and the search field.
    if (root && full.startsWith("home")) { HomeTopBar(app); return }
    val title = when {
        root && full.startsWith("home") -> greeting()
        root && full.startsWith("search") -> "Search"
        root && full.startsWith("library") -> "Your Library"
        root && full.startsWith("downloads") -> "Downloads"
        route == "downloads" -> "Downloads"
        route == "settings" -> "Settings"
        route == "account" -> "Account"
        route == "stats" -> "Your stats"
        route == "wrapped" -> "Wrapped"
        route == "recent" -> "Recents"
        route.startsWith("settings/") -> SETTINGS_SECTIONS[back?.arguments?.getString("section")] ?: "Settings"
        else -> null
    }
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().height(60.dp).padding(start = if (canGoBack) 4.dp else 16.dp, end = if (canGoBack) 8.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (canGoBack) {
            IconButton(onClick = { app.back() }, modifier = Modifier.testTag("back")) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = e.text) }
            Spacer(Modifier.width(4.dp))
        }
        // the tab's name on the left and the profile picture on the right, like Home
        if (title != null) Text(title, style = MaterialTheme.typography.headlineSmall.copy(fontSize = if (tab != null) 24.sp else 20.sp),
            color = e.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).semantics { heading() })
        else Spacer(Modifier.weight(1f))
        if (root && full.startsWith("library")) IconButton(onClick = { app.newPlaylist = true }) { Icon(Icons.Rounded.Add, "New playlist", tint = e.text, modifier = Modifier.size(28.dp)) }
        if (!canGoBack) { Spacer(Modifier.width(4.dp)); AvatarMenu(app, 38) }
    }
}

/** Home's header, the same as the website's on a phone. */
@Composable
private fun HomeTopBar(app: AppUi) {
    val e = LocalEcho.current
    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
            SongsLogo(34.dp)
            Spacer(Modifier.width(10.dp))
            Text("Songs", color = e.text, fontSize = 23.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.4).sp,
                modifier = Modifier.weight(1f).semantics { heading() })
            AvatarMenu(app, 42)
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp).height(50.dp).clip(CircleShape)
                .border(2.dp, e.text.copy(alpha = 0.9f), CircleShape)
                .clickable(onClickLabel = "Search your library") { app.focusSearch = true; app.tab("search") }
                .testTag("home-search").padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Search, null, tint = e.muted, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(12.dp))
            Text("Search your library", color = e.muted, fontSize = 16.sp, maxLines = 1)
        }
    }
}

/** The Songs radio, drawn like the website's logo: outline in the text colour, the dial in the accent colour. */
@Composable
fun SongsLogo(size: androidx.compose.ui.unit.Dp) {
    val e = LocalEcho.current
    val parts = remember {
        listOf(
            "M11,12h26a8,8 0,0 1,8 8v14a8,8 0,0 1,-8 8h-26a8,8 0,0 1,-8 -8v-14a8,8 0,0 1,8 -8z",
            "M28,22h11M28,27h11M28,32h7M14,12l14,-9",
        ).map { androidx.compose.ui.graphics.vector.PathParser().parsePathString(it).toPath() }
    }
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val k = this.size.minDimension / 48f
        scale(k, k, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            val line = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.6f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            for (p in parts) drawPath(p, e.text, style = line)
            drawCircle(e.mustard, radius = 7f, center = androidx.compose.ui.geometry.Offset(16f, 27f))
            drawCircle(e.text, radius = 7f, center = androidx.compose.ui.geometry.Offset(16f, 27f), style = line)
        }
    }
}

@Composable
private fun AvatarMenu(app: AppUi, sizeDp: Int = 36) {
    val user by app.graph.user.collectAsState()
    Avatar((user?.display_name?.ifBlank { null } ?: user?.email ?: "?"), sizeDp,
        Modifier.clip(CircleShape).clickable { app.drawerOpen = true }.testTag("avatar"), avatarId = user?.avatar_id)
}

@Composable
private fun BottomTabs(app: AppUi) {
    val e = LocalEcho.current
    val back by app.nav.currentBackStackEntryAsState()
    val current = AppUi.tabOf(back?.destination?.route)
    Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp)) {
        for (t in TABS) {
            val on = current == t.route && !app.playerOpen
            Column(
                Modifier.weight(1f).testTag("tab-${t.route}").clickable { app.tab(t.route) }.padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // The selected tab sits on a soft ultraviolet pill.
                val pill by animateColorAsState(if (on) e.text.copy(alpha = 0.16f) else Color.Transparent, tween(180), label = "tab")
                Box(Modifier.size(width = 58.dp, height = 30.dp).clip(CircleShape).background(pill), contentAlignment = Alignment.Center) {
                    Icon(if (on) t.on else t.off, null, tint = if (on) e.text else e.muted, modifier = Modifier.size(24.dp))
                }
                Spacer(Modifier.height(2.dp))
                Text(t.label, fontSize = 11.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) e.text else e.muted, maxLines = 1)
            }
        }
    }
}

/** The small player above the tabs, tinted with the cover's colour. */
@Composable
private fun MiniPlayer(app: AppUi) {
    val e = LocalEcho.current
    val ui by app.graph.player.ui.collectAsState()
    val s = ui.state ?: return
    val t = s.track ?: return
    val sync = app.sync ?: return
    val other = s.active_device_id != null && s.active_device_id != ui.deviceId
    val base = rememberCoverColor(t.cover_id, parseColor(t.color) ?: hashColor((t.album?.id ?: t.id).toString()))
    // the player's large cover loads while the mini player shows, so opening the player shows it at once
    val mctx = LocalContext.current
    LaunchedEffect(t.cover_id) { prefetchCovers(mctx, listOf(t.cover_id), 800) }
    // Dark theme: a deep shade of the cover's colour, so the song is recognisable at a glance and white text stays
    // readable. Light theme: a soft wash of it fading into a pale panel, under dark text.
    val panel = if (e.dark) Color(0xFF1C1C1E) else Color(0xFFF2F2F4)
    val bg = if (e.dark) SolidColor(lerp(Color.Black, base, 0.42f))
        else Brush.horizontalGradient(listOf(lerp(panel, base, 0.18f), panel))
    Column(
        Modifier.padding(horizontal = 8.dp, vertical = 4.dp).fillMaxWidth().shadow(8.dp, RoundedCornerShape(14.dp))
            .clip(RoundedCornerShape(14.dp)).background(bg)
            .clickable { app.playerOpen = true }.testTag("mini-player"),
    ) {
        Row(Modifier.padding(start = 8.dp, top = 8.dp, bottom = 6.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(t.cover_id, (t.album?.id ?: t.id).toString(), Modifier.size(42.dp), size = 120, corner = 8.dp, color = t.color)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(t.title, color = e.text, style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val jam = ui.jam
                if (jam != null) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("mini-jam")) {
                    Icon(Icons.Rounded.Groups, null, tint = e.teal, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Jam · ${jam.code}", color = e.teal, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold), maxLines = 1)
                    val rest = if (other) ui.activeDevice?.name ?: "Another device" else artistLine(t)
                    if (rest.isNotEmpty()) Text(" • $rest", color = e.muted, style = MaterialTheme.typography.bodySmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else if (other) Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Devices, null, tint = e.teal, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(ui.activeDevice?.name ?: "Another device", color = e.teal, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else if (ui.weak) {
                    Text("Weak connection · waiting for the song", color = e.text, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("mini-weak"))
                } else {
                    val line = artistLine(t)
                    if (line.isNotEmpty()) Text(line, color = e.muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            // where it plays: the same picker as the full player's, without opening the player
            IconButton(onClick = { app.devicesOpen = true }, modifier = Modifier.testTag("mini-devices")) {
                Icon(Icons.Rounded.Devices, "Devices", tint = if (other) e.teal else e.text, modifier = Modifier.size(22.dp))
            }
            val liked = app.liked(t)
            IconButton(onClick = { app.like(t, !liked) }) {
                Icon(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (liked) "Unlike" else "Like",
                    tint = if (liked) LikeRed else e.text)
            }
            if (ui.buffering && ui.isActive && s.is_playing) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp), color = e.text, strokeWidth = 2.5.dp) }
            } else IconButton(onClick = { sync.togglePlay() }) {
                Icon(if (s.is_playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (s.is_playing) "Pause" else "Play", tint = e.text, modifier = Modifier.size(32.dp))
            }
        }
        MiniProgress(app, t.duration_ms)
    }
}

/** The thin progress line; only this redraws as the song plays. */
@Composable
private fun MiniProgress(app: AppUi, durationMs: Long) {
    val e = LocalEcho.current
    val pos = rememberPosition(app)
    val f = (pos.toFloat() / durationMs.coerceAtLeast(1)).coerceIn(0f, 1f)
    Box(Modifier.padding(horizontal = 8.dp).padding(bottom = 2.dp).fillMaxWidth().height(2.dp).clip(CircleShape).background(e.line)) {
        Box(Modifier.fillMaxWidth(f).fillMaxHeight().background(e.text))
    }
}

// ---------------------------------------------------------------------- song menu
@Composable
private fun TrackMenuSheet(app: AppUi) {
    val t = app.menuTrack ?: return
    val e = LocalEcho.current
    val saved by app.graph.downloads.songs.collectAsState()
    val now by app.graph.nowPlaying.collectAsState()
    val s = saved[t.id]
    val isCurrent = now.trackId == t.id
    val jamNow = app.graph.player.ui.collectAsState().value.jam
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun close(then: () -> Unit) {
        scope.launch { sheet.hide() }.invokeOnCompletion { app.menuTrack = null; then() }
    }
    fun inPlayer(name: String) { app.playerOpen = true; app.playerSheet = name }
    ModalBottomSheet(onDismissRequest = { app.menuTrack = null }, sheetState = sheet, containerColor = e.panel) {
        Row(Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(t.cover_id, (t.album?.id ?: t.id).toString(), Modifier.size(52.dp), size = 120, corner = 8.dp, color = t.color)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(t.title, style = MaterialTheme.typography.titleMedium, color = e.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val sub = listOf(artistLine(t), t.album?.title.orEmpty()).filter { it.isNotBlank() }.distinct().joinToString(" • ")
                if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = e.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        HorizontalDivider(color = e.line)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 6.dp)) {
            val sync = app.sync
            val liked = app.liked(t)
            // The same order as the website: what you do with the song, where it leads, then saving it.
            SheetItem("Share", Icons.Rounded.Share) { close { app.share(t) } }
            SheetItem(if (liked) "Remove from Liked Songs" else "Add to Liked Songs", if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                tint = if (liked) LikeRed else null) { close { app.like(t, !liked) } }
            SheetItem("Add to playlist", Icons.AutoMirrored.Rounded.PlaylistAdd) { close { app.addToPlaylist = listOf(t) } }
            for (x in app.menuExtras) SheetItem(x.label, x.icon) { close { x.run() } }
            SheetItem("Play next", Icons.AutoMirrored.Rounded.PlaylistPlay) { close { sync?.addToQueue(listOf(t), playNext = true) } }
            SheetItem("Add to queue", Icons.AutoMirrored.Rounded.QueueMusic) { close { sync?.addToQueue(listOf(t)) } }
            SheetItem("Go to queue", Icons.AutoMirrored.Rounded.List) { close { inPlayer("queue") } }
            HorizontalDivider(color = e.line, modifier = Modifier.padding(vertical = 4.dp))
            t.album?.takeIf { it.id > 0 }?.let { a -> SheetItem("Go to album", Icons.Rounded.Album) { close { app.go("album/${a.id}") } } }
            val artists = t.artists.ifEmpty { listOfNotNull(t.artist) }.filter { it.id > 0 }
            for (a in artists.take(3)) SheetItem(if (artists.size > 1) "Go to ${a.name}" else "Go to artist", Icons.Rounded.Person) { close { app.go("artist/${a.id}") } }
            SheetItem("Start song radio", Icons.Rounded.Radio) { close { app.startRadio(t) } }
            if (jamNow == null) SheetItem("Start a Jam", Icons.Rounded.Groups) { close { app.jamOpen = true } }
            if (isCurrent && t.has_lyrics) SheetItem("Lyrics", Icons.Rounded.Lyrics) { close { inPlayer("lyrics") } }
            if (isCurrent) SheetItem("Sleep timer", Icons.Rounded.Bedtime) { close { inPlayer("sleep") } }
            SheetItem("View song credits", Icons.Rounded.Info) { close { app.creditsTrack = t } }
            HorizontalDivider(color = e.line, modifier = Modifier.padding(vertical = 4.dp))
            when {
                s?.done == true -> SheetItem("Remove download", Icons.Rounded.DownloadDone, tint = e.text) { close { askFirst("Remove this download?", "\"${t.title}\" will be removed from this phone and won't play offline.", "Remove download") { app.graph.downloads.remove(listOf(t.id)) } } }
                s?.pending == true -> SheetItem("Cancel download", Icons.Rounded.Downloading) { close { app.graph.downloads.remove(listOf(t.id)) } }
                else -> SheetItem("Download", Icons.Rounded.Download) { close { app.graph.downloads.download(listOf(t)) } }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

/** "View song credits": who made the song and what the file is. */
@Composable
private fun CreditsDialog(app: AppUi) {
    val t = app.creditsTrack ?: return
    val e = LocalEcho.current
    val info = rememberLoad("credits", t.id) { app.graph.api.trackInfo(t.id) }
    AlertDialog(
        onDismissRequest = { app.creditsTrack = null },
        containerColor = e.panel,
        title = { Text("Song credits") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val i = info.value
                val rows = listOfNotNull(
                    "Title" to t.title,
                    artistLine(t).takeIf { it.isNotBlank() }?.let { "Artists" to it },
                    t.album?.title?.takeIf { it.isNotBlank() }?.let { "Album" to it },
                    t.year?.let { "Year" to it.toString() },
                    t.genres.takeIf { it.isNotEmpty() }?.let { "Genre" to it.joinToString(", ") },
                    i?.composer?.takeIf { it.isNotBlank() }?.let { "Written by" to it },
                    i?.label?.takeIf { it.isNotBlank() }?.let { "Label" to it },
                    "Length" to Fmt.duration(t.duration_ms),
                    i?.codec?.let { c -> "File" to listOfNotNull(c.uppercase(), i.bitrate?.let { "${it / 1000} kbps" }, i.sample_rate?.let { "${it / 1000.0} kHz" }).joinToString(" • ") },
                    i?.credit_text?.takeIf { it.isNotBlank() }?.let { "Credits" to it },
                    i?.licence?.takeIf { it.isNotBlank() }?.let { "Licence" to it },
                )
                for ((k, v) in rows) {
                    Text(k, style = MaterialTheme.typography.labelMedium, color = e.muted, modifier = Modifier.padding(top = 10.dp))
                    Text(v, style = MaterialTheme.typography.bodyLarge, color = e.text)
                }
            }
        },
        confirmButton = { TextButton(onClick = { app.creditsTrack = null }) { Text("Done") } },
    )
}

/** One row of a bottom sheet menu. */
@Composable
fun SheetItem(text: String, icon: ImageVector, tint: Color? = null, onClick: () -> Unit) {
    val e = LocalEcho.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint ?: e.muted, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(18.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = e.text)
    }
}

@Composable
private fun PlaylistPicker(app: AppUi) {
    val tracks = app.addToPlaylist ?: return
    val graph = app.graph
    val e = LocalEcho.current
    val lists = rememberLoad("pick") { graph.api.playlists().filter { it.can_edit_songs ?: (it.mine && !it.is_smart) } }
    var naming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    fun add(p: Playlist) {
        app.addToPlaylist = null
        graph.edits.addTracks(p.id, tracks)
        graph.toast("Added to ${p.name}")
    }
    AlertDialog(
        onDismissRequest = { app.addToPlaylist = null },
        containerColor = e.panel,
        title = { Text(if (naming) "New playlist" else "Add to playlist") },
        text = {
            if (naming) OutlinedTextField(name, { name = it.take(100) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.autoFocus())
            else LoadBox(lists) { list ->
                LazyColumn(Modifier.height(340.dp)) {
                    item { SheetItem("New playlist", Icons.Rounded.Add) { name = defaultPlaylistName(list); naming = true } }
                    items(list, key = { it.id }) { p ->
                        ListRow(p.name, Fmt.count(p.track_count, "song"), onClick = { add(p) }) { m -> Cover(p.cover_id, "pl${p.id}", m, label = p.name) }
                    }
                }
            }
        },
        confirmButton = {
            if (naming) TextButton(enabled = name.isNotBlank(), onClick = {
                val n = name.trim()
                app.addToPlaylist = null
                graph.scope.launch {
                    try {
                        graph.edits.createPlaylist(n, tracks)
                        graph.toast("Added to $n")
                    } catch (ex: ApiException) { graph.toast(ex.message) }
                }
            }) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = { app.addToPlaylist = null }) { Text("Cancel") } },
    )
}

/** Android asks once to let Songs install its own updates; then the update carries on. */
@Composable
private fun UpdatePermission(app: AppUi) {
    val st by app.graph.updater.state.collectAsState()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        app.graph.updater.permissionHandled()
        if (app.activity.packageManager.canRequestPackageInstalls()) app.graph.updater.install()
        else app.graph.toast("Songs needs permission to install its updates.")
    }
    if (st.needsPermission) AlertDialog(
        onDismissRequest = { app.graph.updater.permissionHandled() },
        title = { Text("Allow Songs to install updates") },
        text = { Text("Android asks once. On the next screen, turn on \"Allow from this source\", then come back.") },
        confirmButton = { TextButton(onClick = { launcher.launch(app.graph.updater.permissionIntent()) }) { Text("Open settings") } },
        dismissButton = { TextButton(onClick = { app.graph.updater.permissionHandled() }) { Text("Not now") } },
    )
}

/** Live position of the playing song, refreshed every [everyMs] (twice a second by default; lyrics ask more often,
 *  so the line changes on the beat). Call it from the small part that shows it. */
@Composable
fun rememberPosition(app: AppUi, everyMs: Long = 500): Long {
    val ui by app.graph.player.ui.collectAsState()
    var pos by remember { mutableLongStateOf(0L) }
    LaunchedEffect(ui.state, ui.isActive, everyMs) {
        while (true) {
            // ExoPlayer may only be read on the main thread; the app always runs this on main, but Compose tests
            // can resume it on a worker, so make it explicit
            pos = withContext(Dispatchers.Main.immediate) {
                app.sync?.currentPosition() ?: SyncMath.livePosition(ui.state, System.currentTimeMillis(), ui.skewMs)
            }
            delay(if (ui.state?.is_playing == true) everyMs else 500)
        }
    }
    return pos
}


/**
 * The glow at the top of every page: a soft wash of the playing song's cover colour (ultraviolet and coral when
 * nothing plays), so the app takes on the colour of the music.
 */
@Composable
private fun Afterglow(app: AppUi) {
    val e = LocalEcho.current
    // Watches only the song, not every player update, so the glow redraws only when the song changes.
    val uiState = app.graph.player.ui.collectAsState()
    val t by remember { derivedStateOf { uiState.value.state?.track } }
    val song = t
    // only the song's own colour glows; with nothing playing the page stays plain graphite
    if (song == null) return
    val tint = rememberCoverColor(song.cover_id, parseColor(song.color) ?: hashColor((song.album?.id ?: song.id).toString()))
    val strength = 0.26f
    Box(
        Modifier.fillMaxWidth().fillMaxHeight(0.5f).drawBehind {
            drawRect(Brush.radialGradient(listOf(tint.copy(alpha = strength), Color.Transparent),
                center = androidx.compose.ui.geometry.Offset(size.width * 0.15f, 0f), radius = size.width * 1.0f))
            drawRect(Brush.radialGradient(listOf(tint.copy(alpha = strength * 0.5f), Color.Transparent),
                center = androidx.compose.ui.geometry.Offset(size.width * 0.95f, size.height * 0.08f), radius = size.width * 0.8f))
        },
    )
}


/** Shows the other device's volume for a moment while the phone's volume keys turn it up or down. */
@Composable
private fun RemoteVolumePill(app: AppUi) {
    val e = LocalEcho.current
    val rv by app.graph.remoteVolume.collectAsState()
    var shown by remember { mutableStateOf<AppGraph.RemoteVolume?>(null) }
    LaunchedEffect(rv) {
        val v = rv ?: return@LaunchedEffect
        shown = v
        delay(1500)
        if (shown == v) shown = null
    }
    Box(Modifier.fillMaxSize().statusBarsPadding().padding(top = 12.dp), contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(shown != null, enter = fadeIn(tween(120)), exit = fadeOut(tween(200))) {
            val v = shown ?: rv ?: return@AnimatedVisibility
            Row(
                Modifier.clip(RoundedCornerShape(24.dp)).background(e.elev2).padding(horizontal = 16.dp, vertical = 10.dp).widthIn(min = 220.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(if (v.volume == 0) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp, null, tint = e.teal, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f, fill = false)) {
                    Text(v.device, color = e.text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.width(160.dp).height(4.dp).clip(CircleShape).background(e.line)) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(v.volume / 100f).background(e.teal))
                    }
                }
                Spacer(Modifier.width(10.dp))
                Text("${v.volume}", color = e.muted, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
