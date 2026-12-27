package com.jjraf.nivo

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        Cloud.handleLink(intent?.data)
        setContent { NivoTheme { Surface(color = N.Bg, contentColor = N.Text) { Nav(); InviteDialog() } } }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        Cloud.handleLink(intent.data)
    }

    override fun onResume() {
        super.onResume()
        RecordService.continueIfInterrupted(this)
    }
}

private const val HOME = 0
private const val RECORD = 1
private const val ACCOUNT = 2

@Composable
private fun Nav() {
    val ctx = LocalContext.current
    var screen by remember { mutableIntStateOf(if (Prefs.activeId(ctx) != 0L) RECORD else HOME) }
    LaunchedEffect(Unit) {
        if (Cloud.signedIn(ctx)) Cloud.start(ctx)
        Updater.check(ctx)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { MapLibrary.cleanup(ctx) }
    }
    when (screen) {
        RECORD -> RecordScreen(onBack = { screen = HOME }, onFinished = { screen = HOME }, onSettings = { screen = ACCOUNT })
        ACCOUNT -> AccountScreen(onClose = { screen = HOME })
        else -> Home(onRecord = { screen = RECORD }, onAccount = { screen = ACCOUNT })
    }
}
