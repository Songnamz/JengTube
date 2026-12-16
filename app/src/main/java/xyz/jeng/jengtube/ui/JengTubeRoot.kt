package xyz.jeng.jengtube.ui

import xyz.jeng.jengtube.i18n.tr

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.ui.unit.dp
import xyz.jeng.jengtube.account.AccountState
import xyz.jeng.jengtube.ui.components.Avatar
import xyz.jeng.jengtube.ui.notifications.NotificationsScreen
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
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import xyz.jeng.jengtube.data.SearchResult
import xyz.jeng.jengtube.data.YoutubeLink
import xyz.jeng.jengtube.data.isMixId
import xyz.jeng.jengtube.data.db.WatchHistoryEntry
import xyz.jeng.jengtube.ui.home.HomeScreen
import xyz.jeng.jengtube.ui.library.PlaylistScreen
import xyz.jeng.jengtube.ui.library.HistoryScreen
import xyz.jeng.jengtube.ui.library.PlaylistsScreen
import xyz.jeng.jengtube.ui.channel.ChannelScreen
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
    Tab("home", tr("Home"), Icons.Outlined.Home, Icons.Filled.Home),
    Tab("subscriptions", tr("Subscriptions"), Icons.Outlined.Subscriptions, Icons.Filled.Subscriptions),
    Tab("notifications", tr("Notifications"), Icons.Outlined.Notifications, Icons.Filled.Notifications),
    // "You": drawn with the profile picture when signed in (see the bar below).
    Tab("library", tr("You"), Icons.Outlined.AccountCircle, Icons.Filled.AccountCircle),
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
fun JengTubeRoot(inPictureInPicture: Boolean, link: YoutubeLink? = null, onLinkOpened: () -> Unit = {}) {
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
                MainUi(playback, state, nav, link, onLinkOpened)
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
    link: YoutubeLink?,
    onLinkOpened: () -> Unit,
) {
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val onTab = TABS.any { it.route == route }
    val container = LocalContext.current.appContainer
    val account by container.account.state.collectAsStateWithLifecycle()
    val unreadFlow = remember { container.uploadNotifications.unreadCount() }
    val unread by unreadFlow.collectAsStateWithLifecycle(initialValue = 0)

    val play: (VideoItem) -> Unit = { playback.play(it.url, it) }
    // Mixes have no page of their own: they start playing.
    val openPlaylist: (SearchResult.Playlist) -> Unit = { playlist ->
        if (playlist.isMix && playlist.seedVideoId != null) {
            playback.playMix(playlist)
        } else {
            playback.setExpanded(false)
            nav.navigate("playlist/" + Uri.encode(playlist.id) + "?title=" + Uri.encode(playlist.title) + "&public=true")
        }
    }
    // A channel or playlist link opened with JengTube. No route yet = the screens aren't set up yet.
    LaunchedEffect(link, route != null) {
        if (link == null || route == null) return@LaunchedEffect
        when (link) {
            is YoutubeLink.Channel -> nav.navigate("channel?url=" + Uri.encode(link.url))
            is YoutubeLink.Playlist -> openPlaylist(
                SearchResult.Playlist(
                    link.id, "https://www.youtube.com/playlist?list=" + link.id,
                    if (isMixId(link.id)) tr("Mix") else tr("Playlist"), null, null, -1,
                )
            )
            is YoutubeLink.Video -> playback.open(link)
        }
        if (link is YoutubeLink.Channel && state.expanded) playback.setExpanded(false)
        onLinkOpened()
    }

    val openSearch = { nav.navigate("search") }
    val openSettings = { nav.navigate("settings") }

    Box(Modifier.fillMaxSize().background(Background)) {
        Scaffold(
            contentWindowInsets = WindowInsets(0),
            bottomBar = {
                Column(if (onTab) Modifier else Modifier.navigationBarsPadding()) {
                    if (state.hasVideo && !state.expanded) MiniPlayer(playback, state)
                    if (onTab) {
                        // Compact bar (Material's NavigationBar is 80dp tall).
                        Row(
                            Modifier.fillMaxWidth().background(Background).navigationBarsPadding().height(52.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TABS.forEach { tab ->
                                val selected = route == tab.route
                                CompactNavItem(
                                    selected = selected,
                                    onClick = {
                                        nav.navigate(tab.route) {
                                            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    icon = {
                                        when (tab.route) {
                                            "notifications" -> BadgedBox(
                                                badge = {
                                                    if (unread > 0) Badge { Text(if (unread > 99) "99+" else unread.toString()) }
                                                },
                                            ) { Icon(if (selected) tab.selectedIcon else tab.icon, contentDescription = tab.label) }
                                            "library" -> {
                                                val profile = (account as? AccountState.SignedIn)?.profile
                                                if (profile != null) {
                                                    Box(
                                                        Modifier
                                                            .size(24.dp)
                                                            .border(if (selected) 2.dp else 0.dp, if (selected) Color.White else Color.Transparent, CircleShape)
                                                            .padding(if (selected) 2.dp else 0.dp),
                                                    ) { Avatar(profile.avatarUrl, size = if (selected) 20 else 24, name = profile.name) }
                                                } else {
                                                    Icon(if (selected) tab.selectedIcon else tab.icon, contentDescription = tab.label)
                                                }
                                            }
                                            else -> Icon(if (selected) tab.selectedIcon else tab.icon, contentDescription = tab.label)
                                        }
                                    },
                                    label = tab.label,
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
                // Instant screen changes (the default is a crossfade), also when going back.
                enterTransition = { androidx.compose.animation.EnterTransition.None },
                exitTransition = { androidx.compose.animation.ExitTransition.None },
                popEnterTransition = { androidx.compose.animation.EnterTransition.None },
                popExitTransition = { androidx.compose.animation.ExitTransition.None },
            ) {
                composable("home") { HomeScreen(onPlay = play, onSearch = openSearch, onSettings = openSettings) }
                composable("notifications") { NotificationsScreen(onPlay = play, onSearch = openSearch, onSettings = openSettings) }
                composable("subscriptions") { SubscriptionsScreen(onPlay = play, onSearch = openSearch, onSettings = openSettings) }
                composable("library") {
                    LibraryScreen(
                        onPlay = { entry -> playback.play(entry.url, entry.toPreview()) },
                        onOpenPlaylist = { id, title -> nav.navigate("playlist/" + Uri.encode(id) + "?title=" + Uri.encode(title)) },
                        onShowHistory = { nav.navigate("history") },
                        onShowPlaylists = { nav.navigate("playlists") },
                        onShowDownloads = { audio -> nav.navigate("downloads?audio=$audio") },
                        onOpenChannel = { url -> nav.navigate("channel?url=" + Uri.encode(url)) },
                        onSearch = openSearch,
                        onSettings = openSettings,
                        onShowWatchTime = { nav.navigate("watchtime") },
                    )
                }
                composable("watchtime") { xyz.jeng.jengtube.ui.library.WatchTimeScreen(onBack = { nav.popBackStack() }) }
                composable(
                    "playlist/{id}?title={title}&public={public}",
                    arguments = listOf(
                        navArgument("id") { type = NavType.StringType },
                        navArgument("title") { type = NavType.StringType; defaultValue = "" },
                        navArgument("public") { type = NavType.BoolType; defaultValue = false },
                    ),
                ) { entry ->
                    PlaylistScreen(
                        playlistId = entry.arguments?.getString("id").orEmpty(),
                        title = entry.arguments?.getString("title").orEmpty(),
                        onBack = { nav.popBackStack() },
                        public = entry.arguments?.getBoolean("public") ?: false,
                        onOpenChannel = { url -> nav.navigate("channel?url=" + Uri.encode(url)) },
                    )
                }
                composable(
                    "channel?url={url}",
                    arguments = listOf(navArgument("url") { type = NavType.StringType; defaultValue = "" }),
                ) { entry ->
                    ChannelScreen(
                        url = entry.arguments?.getString("url").orEmpty(),
                        onBack = { nav.popBackStack() },
                        onPlay = play,
                        onOpenPlaylist = openPlaylist,
                    )
                }
                composable("playlists") {
                    PlaylistsScreen(
                        onBack = { nav.popBackStack() },
                        onOpenPlaylist = { id, title -> nav.navigate("playlist/" + Uri.encode(id) + "?title=" + Uri.encode(title)) },
                    )
                }
                composable("history") {
                    HistoryScreen(onBack = { nav.popBackStack() }, onPlay = { entry -> playback.play(entry.url, entry.toPreview()) })
                }
                composable(
                    "downloads?audio={audio}",
                    arguments = listOf(navArgument("audio") { type = NavType.BoolType; defaultValue = false }),
                ) { navEntry ->
                    xyz.jeng.jengtube.ui.library.DownloadsScreen(
                        audio = navEntry.arguments?.getBoolean("audio") ?: false,
                        onBack = { nav.popBackStack() },
                        onPlay = { d ->
                            playback.play(
                                d.url,
                                VideoItem(
                                    url = d.url, id = d.videoId, title = d.title, thumbnailUrl = d.thumbnailUrl,
                                    channelName = d.channelName, channelUrl = null, channelAvatarUrl = null, viewCount = -1,
                                    durationSeconds = d.durationSeconds, uploadedText = null, isLive = false,
                                ),
                                preferAudio = d.audioOnly,
                            )
                        },
                    )
                }
                composable("search") {
                    SearchScreen(
                        onBack = { nav.popBackStack() },
                        onPlay = play,
                        onOpenChannel = { url -> nav.navigate("channel?url=" + Uri.encode(url)) },
                        onOpenPlaylist = openPlaylist,
                    )
                }
                composable("settings") {
                    SettingsScreen(onBack = { nav.popBackStack() }, onErrorLog = { nav.navigate("errors") }, onHidden = { nav.navigate("hidden") })
                }
                composable("hidden") { xyz.jeng.jengtube.ui.settings.HiddenScreen(onBack = { nav.popBackStack() }) }
                composable("errors") { ErrorLogScreen(onBack = { nav.popBackStack() }) }
            }
        }

        AnimatedVisibility(
            visible = state.hasVideo && state.expanded,
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
        ) {
            VideoScreen(
                playback, state,
                onOpenPlaylist = openPlaylist,
                onOpenChannel = { url ->
                    playback.setExpanded(false)
                    nav.navigate("channel?url=" + Uri.encode(url))
                },
            )
        }
    }
}


/** One item of the compact bottom bar: icon over a small label. */
@Composable
private fun androidx.compose.foundation.layout.RowScope.CompactNavItem(
    selected: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
    label: String,
) {
    Column(
        Modifier
            .weight(1f)
            .fillMaxHeight()
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = androidx.compose.material3.ripple(bounded = false, radius = 32.dp),
                onClick = onClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides if (selected) Color.White else Color.White.copy(alpha = 0.7f),
        ) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { icon() }
            Text(
                label,
                fontSize = 10.sp,
                maxLines = 1,
                fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}
