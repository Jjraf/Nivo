package com.jjraf.nivo

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** The resort's trail map, painted by Nivo: from the GitHub library, or drawn here the first time. */
@Composable
fun PaperMapScreen(r: Resort, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var loaded by remember { mutableStateOf(MapLibrary.onPhone(ctx, r)) }
    var step by remember { mutableStateOf("Getting the trail map…") }
    var error by remember { mutableStateOf<String?>(null) }
    var view by remember { mutableIntStateOf(0) }
    var attempt by remember { mutableIntStateOf(0) }
    BackHandler(onBack = onClose)

    LaunchedEffect(attempt) {
        if (loaded != null && attempt == 0) { MapLibrary.load(ctx, r) {}; return@LaunchedEffect }
        error = null
        val fresh = attempt > 0 && loaded != null
        loaded = null
        runCatching { withContext(Dispatchers.Default) { MapLibrary.load(ctx, r, fresh) { s -> step = s } } }
            .onSuccess { loaded = it; view = 0 }
            .onFailure { error = it.message ?: "something went wrong" }
    }

    Column(Modifier.fillMaxSize().background(N.Bg).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(Icons.Outlined.Close, "Close") }
            Text(r.name, Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (loaded != null) IconButton({ attempt++ }) { Icon(Icons.Outlined.Refresh, "Get the newest map") }
        }
        val l = loaded
        when {
            l != null -> {
                if (l.views.size > 1) Row(Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp)) {
                    Segmented(l.views.map { it.replaceFirstChar(Char::uppercase) + " side" }, view) { view = it }
                }
                key(view) { ZoomableMap(MapLibrary.file(ctx, r, l.views[view.coerceIn(0, l.views.lastIndex)])) }
            }
            error != null -> Column(
                Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Couldn't get this trail map", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Text(error!!.replaceFirstChar(Char::uppercase) + ".", Modifier.padding(top = 8.dp), color = N.Sub, textAlign = TextAlign.Center)
                Button({ attempt++ }, Modifier.padding(top = 20.dp), colors = ButtonDefaults.buttonColors(containerColor = N.Blue, contentColor = N.OnBlue)) { Text("Try again") }
            }
            else -> Column(
                Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator(color = N.Blue)
                Text(step, Modifier.padding(top = 20.dp), color = N.Sub, textAlign = TextAlign.Center, fontSize = 17.sp)
            }
        }
    }
}

/** Pinch to zoom, drag to look around, double-tap to zoom in or back out. */
@Composable
private fun ZoomableMap(f: File) {
    val bitmap = remember(f) {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var sample = 1
        while (o.outWidth / sample > 4000) sample *= 2
        BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val state = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 8f)
        offset = if (scale == 1f) Offset.Zero else offset + pan
    }
    Box(
        Modifier.fillMaxSize().transformable(state).pointerInput(Unit) {
            detectTapGestures(onDoubleTap = { if (scale > 1.5f) { scale = 1f; offset = Offset.Zero } else scale = 3f })
        },
        contentAlignment = Alignment.Center
    ) {
        if (bitmap == null) Text("This map can't be opened. Tap the refresh button to get it again.", color = N.Sub)
        else Image(
            bitmap, "Trail map", Modifier.fillMaxSize().graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
            contentScale = ContentScale.Fit
        )
    }
}
