@file:OptIn(ExperimentalMaterial3Api::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.abinaavk.songs.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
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
import com.abinaavk.songs.R
import com.abinaavk.songs.core.ApiException
import com.abinaavk.songs.core.Playlist
import com.abinaavk.songs.core.SyncMath
import com.abinaavk.songs.core.Track
import com.abinaavk.songs.graph
import com.abinaavk.songs.upload.PickedFile
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.URLEncoder

/** Extra actions for a song's menu on some pages (for example "Remove from this playlist"). */
data class MenuExtra(val label: String, val icon: ImageVector, val run: () -> Unit)

/** App-wide UI state and actions, shared by every screen. */
class AppUi(val graph: AppGraph, val activity: MainActivity, val nav: NavHostController) {
    var playerOpen by mutableStateOf(false)
    var menuTrack by mutableStateOf<Track?>(null)
    var menuExtras by mutableStateOf<List<MenuExtra>>(emptyList())
    var addToPlaylist by mutableStateOf<List<Track>?>(null)
    var pendingUploads by mutableStateOf<List<PickedFile>>(emptyList())

    val sync get() = graph.player.sync

    fun trackMenu(t: Track, extras: List<MenuExtra> = emptyList()) { menuTrack = t; menuExtras = extras }

    fun go(route: String) {
        playerOpen = false
        nav.navigate(route) { launchSingleTop = true }
    }

    fun tab(route: String) {
        playerOpen = false
        nav.navigate(route) {
            popUpTo(nav.graph.startDestinationId) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun like(t: Track, liked: Boolean) {
        graph.scope.launch {
            try {
                graph.api.like(t.id, liked)
                graph.libraryChanged()
                graph.toast(if (liked) "Added to Liked Songs" else "Removed from Liked Songs")
            } catch (e: ApiException) { graph.toast(e.message) }
        }
    }

    fun openWeb(path: String) {
        val url = graph.api.url(path).toString()
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    companion object {
        fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    }
}

val LocalApp = staticCompositionLocalOf<AppUi> { error("No AppUi") }

@Composable
fun SongsRoot(activity: MainActivity) {
    val graph = activity.graph
    val user by graph.user.collectAsState()
    if (user == null) LoginScreen(activity) else MainScaffold(activity)
}

private val TABS = listOf(
    Triple("home", "Home", Icons.Rounded.Home),
    Triple("search", "Search", Icons.Rounded.Search),
    Triple("library", "Library", Icons.Rounded.LibraryMusic),
    Triple("downloads", "Downloads", Icons.Rounded.Download),
)

@Composable
private fun MainScaffold(activity: MainActivity) {
    val graph = activity.graph
    val e = LocalEcho.current
    val nav = rememberNavController()
    val app = remember(nav) { AppUi(graph, activity, nav) }
    val snack = remember { SnackbarHostState() }

    LaunchedEffect(Unit) { graph.messages.collect { snack.currentSnackbarData?.dismiss(); snack.showSnackbar(it) } }
    LaunchedEffect(Unit) {
        activity.askNotificationPermission()
        graph.refreshMe()
        graph.loadServerSettings()
    }
    LaunchedEffect(Unit) {
        activity.incoming.collect { inc ->
            when (inc) {
                is MainActivity.Incoming.Upload -> { app.pendingUploads = app.pendingUploads + inc.files; app.go("upload") }
                MainActivity.Incoming.OpenPlayer -> app.playerOpen = true
                is MainActivity.Incoming.SignInError -> graph.toast(inc.message)
            }
            activity.incoming.resetReplayCache()
        }
    }

    CompositionLocalProviderApp(app) {
        Box(Modifier.fillMaxSize().background(e.bg)) {
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = { TopBar(app) },
                bottomBar = {
                    Column(Modifier.navigationBarsPadding()) {
                        MiniPlayer(app)
                        BottomTabs(app)
                    }
                },
                snackbarHost = { SnackbarHost(snack) },
            ) { pad ->
                NavHost(nav, startDestination = "home", modifier = Modifier.padding(pad)) {
                    composable("home") { HomeScreen() }
                    composable("search") { SearchScreen() }
                    composable("library?tab={tab}", arguments = listOf(navArgument("tab") { type = NavType.StringType; nullable = true; defaultValue = null })) {
                        LibraryScreen(it.arguments?.getString("tab"))
                    }
                    composable("downloads") { DownloadsScreen() }
                    composable("album/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { AlbumScreen(it.arguments?.getLong("id") ?: 0) }
                    composable("artist/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { ArtistScreen(it.arguments?.getLong("id") ?: 0) }
                    composable("playlist/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { PlaylistScreen(it.arguments?.getLong("id") ?: 0) }
                    composable("liked") { LikedScreen() }
                    composable("songs") { AllSongsScreen() }
                    composable("genre/{name}", arguments = listOf(navArgument("name") { type = NavType.StringType })) { GenreScreen(it.arguments?.getString("name").orEmpty()) }
                    composable("mix/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { MixScreen(it.arguments?.getString("id").orEmpty()) }
                    composable("account") { AccountScreen() }
                    composable("settings") { SettingsScreen() }
                    composable("stats") { StatsScreen() }
                    composable("activity") { ActivityScreen() }
                    composable("upload") { UploadScreen() }
                }
            }
            AnimatedVisibility(app.playerOpen, enter = slideInVertically { it }, exit = slideOutVertically { it }) {
                NowPlaying(app)
            }
            TrackMenuSheet(app)
            PlaylistPicker(app)
            UpdatePermission(app)
        }
    }
}

@Composable
private fun CompositionLocalProviderApp(app: AppUi, content: @Composable () -> Unit) =
    androidx.compose.runtime.CompositionLocalProvider(LocalApp provides app, content = content)

@Composable
private fun TopBar(app: AppUi) {
    val e = LocalEcho.current
    val user by app.graph.user.collectAsState()
    val back by app.nav.currentBackStackEntryAsState()
    val route = back?.destination?.route.orEmpty()
    val isTab = TABS.any { route.startsWith(it.first) }
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!isTab && app.nav.previousBackStackEntry != null) {
            IconButton(onClick = { app.nav.popBackStack() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = e.text) }
        } else Spacer(Modifier.width(8.dp))
        Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable { app.tab("home") }.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_stat_songs), null, tint = e.text, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(8.dp))
            Text("Songs", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp, color = e.text)
        }
        Spacer(Modifier.weight(1f))
        Box {
            val initial = (user?.display_name?.ifBlank { null } ?: user?.email ?: "?").first().uppercase()
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(e.teal).clickable { menu = true },
                contentAlignment = Alignment.Center,
            ) { Text(initial, color = Color(0xFFF8EFE0), fontWeight = FontWeight.Bold, fontSize = 17.sp) }
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                user?.let { u ->
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(u.display_name.ifBlank { u.email }, style = MaterialTheme.typography.titleSmall)
                        Text(u.email, style = MaterialTheme.typography.bodySmall, color = e.muted)
                    }
                    HorizontalDivider()
                }
                MenuRow("Account", Icons.Rounded.Person) { menu = false; app.go("account") }
                MenuRow("Settings", Icons.Rounded.Settings) { menu = false; app.go("settings") }
                MenuRow("Your stats", Icons.Rounded.BarChart) { menu = false; app.go("stats") }
                MenuRow("Activity", Icons.Rounded.History) { menu = false; app.go("activity") }
                MenuRow(if (user?.isAdmin == true) "Upload songs" else "Contribute songs", Icons.Rounded.CloudUpload) { menu = false; app.go("upload") }
                if (user?.isAdmin == true) MenuRow("Admin (website)", Icons.Rounded.OpenInBrowser) { menu = false; app.openWeb("admin") }
                HorizontalDivider()
                MenuRow("Sign out", Icons.AutoMirrored.Rounded.Logout) { menu = false; app.graph.signOut() }
            }
        }
    }
}

@Composable
private fun MenuRow(text: String, icon: ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(text) }, leadingIcon = { Icon(icon, null) }, onClick = onClick)
}

@Composable
private fun BottomTabs(app: AppUi) {
    val e = LocalEcho.current
    val back by app.nav.currentBackStackEntryAsState()
    val route = back?.destination?.route.orEmpty()
    Surface(color = e.panel, shadowElevation = 6.dp, shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            for ((r, label, icon) in TABS) {
                val on = route.startsWith(r) && !app.playerOpen
                Column(
                    Modifier.weight(1f).testTag("tab-$r").clip(RoundedCornerShape(16.dp)).background(if (on) e.text else Color.Transparent)
                        .clickable { app.tab(r) }.padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(icon, null, tint = if (on) e.bg else e.muted, modifier = Modifier.size(24.dp))
                    Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (on) e.bg else e.muted)
                }
            }
        }
    }
}

/** The dark player pill above the tabs, or the "Playing on another device" bar. */
@Composable
private fun MiniPlayer(app: AppUi) {
    val e = LocalEcho.current
    val ui by app.graph.player.ui.collectAsState()
    val s = ui.state ?: return
    val t = s.track ?: return
    val sync = app.sync ?: return
    val other = s.active_device_id != null && s.active_device_id != ui.deviceId
    var pos by remember { mutableStateOf(0L) }
    LaunchedEffect(s, ui.isActive) {
        while (true) { pos = sync.currentPosition(); delay(500) }
    }
    Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
        if (other) {
            val name = ui.activeDevice?.name ?: "another device"
            Row(
                Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(20.dp)).background(e.mustard)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Devices, null, tint = e.mustardInk, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Playing on $name", color = e.mustardInk, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Resume here", color = e.mustardInk, style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { app.graph.scope.launch { sync.resumeHere() } }.padding(6.dp))
            }
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(e.player).clickable { app.playerOpen = true }) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(t.cover_id, (t.album?.id ?: t.id).toString(), Modifier.size(48.dp), size = 96, corner = 12.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.title, color = e.playerInk, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(t.artistNames, color = e.mustard, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { app.like(t, !t.liked) }) {
                    Icon(if (t.liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (t.liked) "Unlike" else "Like", tint = if (t.liked) e.accent else e.playerInk)
                }
                if (ui.buffering && ui.isActive && s.is_playing) {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(26.dp), color = e.mustard, strokeWidth = 3.dp) }
                } else {
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).background(e.mustard).clickable { sync.togglePlay() },
                        contentAlignment = Alignment.Center,
                    ) { Icon(if (s.is_playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (s.is_playing) "Pause" else "Play", tint = e.mustardInk, modifier = Modifier.size(28.dp)) }
                }
                IconButton(onClick = { sync.next() }) { Icon(Icons.Rounded.SkipNext, "Next", tint = e.playerInk) }
            }
            val dur = t.duration_ms.coerceAtLeast(1)
            LinearProgressIndicator(
                progress = { (pos.toFloat() / dur).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 6.dp).height(3.dp).clip(CircleShape),
                color = e.accent, trackColor = e.playerTrack,
            )
        }
    }
}

// ---------------------------------------------------------------------- song menu
@Composable
private fun TrackMenuSheet(app: AppUi) {
    val t = app.menuTrack ?: return
    val e = LocalEcho.current
    val saved by app.graph.downloads.songs.collectAsState()
    val s = saved[t.id]
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun close(then: () -> Unit) {
        scope.launch { sheet.hide() }.invokeOnCompletion { app.menuTrack = null; then() }
    }
    ModalBottomSheet(onDismissRequest = { app.menuTrack = null }, sheetState = sheet, containerColor = e.panel) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(t.cover_id, (t.album?.id ?: t.id).toString(), Modifier.size(52.dp), size = 96)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(t.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(t.artistNames, style = MaterialTheme.typography.bodySmall, color = e.muted)
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        val sync = app.sync
        SheetItem("Play next", Icons.AutoMirrored.Rounded.QueueMusic) { close { sync?.addToQueue(listOf(t), playNext = true) } }
        SheetItem("Add to queue", Icons.AutoMirrored.Rounded.QueueMusic) { close { sync?.addToQueue(listOf(t)) } }
        SheetItem(if (t.liked) "Remove from Liked Songs" else "Add to Liked Songs", if (t.liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder) { close { app.like(t, !t.liked) } }
        SheetItem("Add to playlist", Icons.AutoMirrored.Rounded.PlaylistAdd) { close { app.addToPlaylist = listOf(t) } }
        when {
            s?.done == true -> SheetItem("Remove download", Icons.Rounded.Delete) { close { app.graph.downloads.remove(listOf(t.id)) } }
            s?.pending == true -> SheetItem("Cancel download", Icons.Rounded.Delete) { close { app.graph.downloads.remove(listOf(t.id)) } }
            else -> SheetItem("Download", Icons.Rounded.Download) { close { app.graph.downloads.download(listOf(t)) } }
        }
        t.album?.takeIf { it.id > 0 }?.let { a -> SheetItem("Go to album", Icons.Rounded.Album) { close { app.go("album/${a.id}") } } }
        val artists = t.artists.ifEmpty { listOfNotNull(t.artist) }.filter { it.id > 0 }
        for (a in artists.take(3)) SheetItem("Go to ${a.name}", Icons.Rounded.Person) { close { app.go("artist/${a.id}") } }
        for (x in app.menuExtras) SheetItem(x.label, x.icon) { close { x.run() } }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun SheetItem(text: String, icon: ImageVector, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(text) },
        leadingContent = { Icon(icon, null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun PlaylistPicker(app: AppUi) {
    val tracks = app.addToPlaylist ?: return
    val graph = app.graph
    val lists = rememberLoad("pick") { graph.api.playlists().filter { it.mine && !it.is_smart } }
    var naming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    fun add(p: Playlist) {
        app.addToPlaylist = null
        graph.scope.launch {
            try {
                graph.api.addToPlaylist(p.id, tracks.map { it.id })
                graph.libraryChanged()
                graph.toast("Added to ${p.name}")
            } catch (e: ApiException) { graph.toast(e.message) }
        }
    }
    AlertDialog(
        onDismissRequest = { app.addToPlaylist = null },
        title = { Text(if (naming) "New playlist" else "Add to playlist") },
        text = {
            if (naming) OutlinedTextField(name, { name = it.take(100) }, label = { Text("Name") }, singleLine = true)
            else LoadBox(lists) { list ->
                LazyColumn(Modifier.height(320.dp)) {
                    item { SheetItem("New playlist", Icons.Rounded.Add) { naming = true } }
                    items(list, key = { it.id }) { p ->
                        ListItem(
                            headlineContent = { Text(p.name) },
                            supportingContent = { Text("${p.track_count} songs") },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clickable { add(p) },
                        )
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
                        val p = graph.api.createPlaylist(n)
                        graph.api.addToPlaylist(p.id, tracks.map { it.id })
                        graph.libraryChanged()
                        graph.toast("Added to $n")
                    } catch (e: ApiException) { graph.toast(e.message) }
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

/** Live position of the playing song, refreshed twice a second. */
@Composable
fun rememberPosition(app: AppUi): Long {
    val ui by app.graph.player.ui.collectAsState()
    var pos by remember { mutableStateOf(0L) }
    LaunchedEffect(ui.state, ui.isActive) {
        while (true) {
            pos = app.sync?.currentPosition() ?: SyncMath.livePosition(ui.state, System.currentTimeMillis(), ui.skewMs)
            delay(500)
        }
    }
    return pos
}
