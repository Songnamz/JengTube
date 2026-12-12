package xyz.jeng.jengtube.ui.subscriptions

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import xyz.jeng.jengtube.ui.components.MainTopBar
import xyz.jeng.jengtube.ui.components.MessageBox

@Composable
fun SubscriptionsScreen(onSearch: () -> Unit, onSettings: () -> Unit) {
    Scaffold(topBar = { MainTopBar(onSearch, onSettings) }) { padding ->
        MessageBox(
            "Subscriptions are coming",
            "Google sign-in arrives in a later update. Your subscriptions, playlists and liked " +
                "videos will sync here, with the newest videos from your channels first.",
            modifier = Modifier.fillMaxSize().padding(padding),
        )
    }
}
