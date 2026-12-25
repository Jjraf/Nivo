package com.jjraf.nivo

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

val RunColor = Color(0xFF5FE3C0)
val LiftColor = Color(0xFFF2A65A)

private val Colors = darkColorScheme(
    primary = RunColor,
    onPrimary = Color(0xFF00382B),
    background = Color(0xFF0B1416),
    surface = Color(0xFF0B1416),
    surfaceContainerHighest = Color(0xFF17262A),
    surfaceContainerHigh = Color(0xFF17262A),
    onSurface = Color(0xFFEAF3F2),
    onSurfaceVariant = Color(0xFF9DB3B3)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        setContent { MaterialTheme(colorScheme = Colors) { Surface(Modifier.fillMaxSize()) { Nav() } } }
    }

    override fun onResume() {
        super.onResume()
        RecordService.continueIfInterrupted(this)
    }
}

private const val HOME = 0L
private const val RECORD = -1L
private const val SETTINGS = -2L

/** Home, the recording screen, settings, or (any positive number) that day. */
@Composable
private fun Nav() {
    val ctx = LocalContext.current
    var screen by remember { mutableLongStateOf(if (Prefs.activeId(ctx) != 0L) RECORD else HOME) }
    LaunchedEffect(Unit) { Updater.check(ctx) }
    BackHandler(enabled = screen != HOME) { screen = HOME }
    when (screen) {
        HOME -> LogbookScreen(onOpen = { screen = it }, onRecord = { screen = RECORD }, onSettings = { screen = SETTINGS })
        RECORD -> RecordScreen(onBack = { screen = HOME }, onFinished = { screen = HOME })
        SETTINGS -> SettingsScreen(onBack = { screen = HOME })
        else -> DayScreen(screen, onBack = { screen = HOME })
    }
}
