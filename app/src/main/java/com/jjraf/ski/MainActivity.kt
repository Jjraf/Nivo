package com.jjraf.ski

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private val Colors = darkColorScheme(
    primary = Color(0xFF5FE3C0),
    onPrimary = Color(0xFF00382B),
    background = Color(0xFF0B1416),
    surface = Color(0xFF0B1416),
    surfaceContainerHighest = Color(0xFF17262A)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        setContent { MaterialTheme(colorScheme = Colors) { Surface(Modifier.fillMaxSize()) { Home() } } }
    }
}

/** Starter screen: only the update system for now. The ski features get built on top. */
@Composable
private fun Home() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val update by Updater.state.collectAsState()
    var hasToken by remember { mutableStateOf(Prefs.githubToken(ctx).isNotBlank()) }
    var editing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { Updater.check(ctx) }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge)
        Text("Version ${Updater.currentVersion}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Updates", style = MaterialTheme.typography.titleMedium)
                Text(update.text)
                if (hasToken) {
                    val release = update.release
                    Button(enabled = !update.busy, onClick = {
                        scope.launch {
                            if (release != null) Updater.downloadAndInstall(ctx, release) else Updater.check(ctx)
                        }
                    }) { Text(if (release != null) "Install ${release.versionName}" else "Check for updates") }
                }
                TextButton(onClick = { editing = true }) {
                    Text(if (hasToken) "Change GitHub token" else "Add GitHub token")
                }
            }
        }
    }

    if (editing) {
        var draft by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("GitHub token") },
            text = {
                OutlinedTextField(
                    draft, { draft = it }, singleLine = true,
                    label = { Text("Read-only token") },
                    supportingText = { Text("Must cover the ski-tracker repo. Only used to download updates.") },
                    visualTransformation = PasswordVisualTransformation()
                )
            },
            confirmButton = {
                TextButton(enabled = draft.isNotBlank(), onClick = {
                    Prefs.setGithubToken(ctx, draft)
                    hasToken = true
                    editing = false
                    scope.launch { Updater.check(ctx) }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } }
        )
    }
}
