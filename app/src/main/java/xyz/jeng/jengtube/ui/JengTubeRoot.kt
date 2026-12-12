package xyz.jeng.jengtube.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.data.db.WatchHistoryEntry
import xyz.jeng.jengtube.ui.home.HomeScreen
import xyz.jeng.jengtube.ui.shorts.ShortsScreen
import xyz.jeng.jengtube.ui.library.PlaylistScreen
import xyz.jeng.jengtube.ui.library.HistoryScreen
import android.net.Uri
import androidx.navigation.NavType
import androidx.navigation.navArgument
import xyz.jeng.jengtube.ui.library.LibraryScreen
import xyz.jeng.jengtube.ui.search.SearchScreen
import xyz.jeng.jengtube.ui.settings.ErrorLogScreen
import xyz.jeng.jengtube.ui.settings.SettingsScreen
import xyz.jeng.jengtube.ui.subscriptions.SubscriptionsScreen
import xyz.jeng.jengtube.ui.theme.Background
import xyz.jeng.jengtube.ui.video.MiniPlayer
import xyz.jeng.jengtube.ui.video.PlayerSurface
import xyz.jeng.jengtube.ui.video.VideoScreen
import xyz.jeng.jengtube.ui.video.LocalWebSlots
import xyz.jeng.jengtube.ui.video.WebPlayerHost
import xyz.jeng.jengtube.ui.video.WebPlayerSlot
import xyz.jeng.jengtube.ui.video.WebSlots

private data class Tab(val route: String, val label: String, val icon: ImageVector, val selectedIcon: ImageVector)

private val TABS = listOf(
    Tab("home", "Home", Icons.Outlined.Home, Icons.Filled.Home),
    Tab("shorts", "Shorts", Icons.Outlined.Bolt, Icons.Filled.Bolt),
    Tab("subscriptions", "Subscriptions", Icons.Outlined.Subscriptions, Icons.Filled.Subscriptions),
    Tab("library", "Library", Icons.Outlined.VideoLibrary, Icons.Filled.VideoLibrary),
)

private fun WatchHistoryEntry.toPreview() = VideoItem(
    url = url,
    id = videoId,
    title = title,
    thumbnailUrl = thumbnailUrl,
    channelName = channelName,
    channelUrl = null,
    channelAvatarUrl = null,
    viewCount = -1,
    durationSeconds = durationSeconds,
    uploadedText = null,
    isLive = false,
)

@Composable
fun JengTubeRoot(inPictureInPicture: Boolean) {
    val playback = LocalContext.current.appContainer.playback
    val state by playback.state.collectAsStateWithLifecycle()

    // Hoisted above the PiP switch so the screen you were on survives picture-in-picture.
    val nav = rememberNavController()
    val webSlots = remember { WebSlots() }

    CompositionLocalProvider(LocalWebSlots provides webSlots) {
        Box(Modifier.fillMaxSize()) {
            if (inPictureInPicture) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    if (state.isWeb) {
                        WebPlayerSlot(WebSlots.PIP, Modifier.fillMaxSize())
                    } else {
                        PlayerSurface(playback.player, Modifier.fillMaxSize())
                    }
                }
            } else {
                MainUi(playback, state, nav)
            }
            // Always the same composable while a web video plays: the WebView never leaves the window.
            if (state.isWeb) WebPlayerHost(playback.web.view(), webSlots)
        }
    }
}

@Composable
private fun MainUi(
    playback: xyz.jeng.jengtube.player.PlaybackController,
    state: xyz.jeng.jengtube.player.PlaybackUiState,
    nav: androidx.navigation.NavHostController,
) {
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val onTab = TABS.any { it.route == route }

    val play: (VideoItem) -> Unit = { playback.play(it.url, it) }
    val openSearch = { nav.navigate("search") }
    val openSettings = { nav.navigate("settings") }

    Box(Modifier.fillMaxSize().background(Background)) {
        Scaffold(
            contentWindowInsets = WindowInsets(0),
            bottomBar = {
                Column(if (onTab) Modifier else Modifier.navigationBarsPadding()) {
                    if (state.hasVideo && !state.expanded && route != "shorts") MiniPlayer(playback, state)
                    if (onTab) {
                        NavigationBar(containerColor = Background) {
                            TABS.forEach { tab ->
                                val selected = route == tab.route
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = {
                                        nav.navigate(tab.route) {
                                            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    icon = { Icon(if (selected) tab.selectedIcon else tab.icon, contentDescription = tab.label) },
                                    label = { Text(tab.label) },
                                    colors = NavigationBarItemDefaults.colors(indicatorColor = Color.Transparent),
                                )
                            }
                        }
                    }
                }
            },
        ) { padding ->
            NavHost(
                navController = nav,
                startDestination = "home",
                modifier = Modifier.padding(padding).consumeWindowInsets(padding),
            ) {
                composable("home") { HomeScreen(onPlay = play, onSearch = openSearch, onSettings = openSettings) }
                composable("shorts") { ShortsScreen() }
                composable("subscriptions") { SubscriptionsScreen(onPlay = play, onSearch = openSearch, onSettings = openSettings) }
                composable("library") {
                    LibraryScreen(
                        onPlay = { entry -> playback.play(entry.url, entry.toPreview()) },
                        onOpenPlaylist = { id, title -> nav.navigate("playlist/" + Uri.encode(id) + "?title=" + Uri.encode(title)) },
                        onShowHistory = { nav.navigate("history") },
                        onSearch = openSearch,
                        onSettings = openSettings,
                    )
                }
                composable(
                    "playlist/{id}?title={title}",
                    arguments = listOf(
                        navArgument("id") { type = NavType.StringType },
                        navArgument("title") { type = NavType.StringType; defaultValue = "" },
                    ),
                ) { entry ->
                    PlaylistScreen(
                        playlistId = entry.arguments?.getString("id").orEmpty(),
                        title = entry.arguments?.getString("title").orEmpty(),
                        onBack = { nav.popBackStack() },
                        onPlay = play,
                    )
                }
                composable("history") {
                    HistoryScreen(onBack = { nav.popBackStack() }, onPlay = { entry -> playback.play(entry.url, entry.toPreview()) })
                }
                composable("search") { SearchScreen(onBack = { nav.popBackStack() }, onPlay = play) }
                composable("settings") { SettingsScreen(onBack = { nav.popBackStack() }, onErrorLog = { nav.navigate("errors") }) }
                composable("errors") { ErrorLogScreen(onBack = { nav.popBackStack() }) }
            }
        }

        AnimatedVisibility(
            visible = state.hasVideo && state.expanded,
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
        ) {
            VideoScreen(playback, state)
        }
    }
}
