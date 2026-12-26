package com.jjraf.nivo

import android.annotation.SuppressLint
import android.graphics.BitmapFactory
import android.util.Base64
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** A resort's own trail map: found once by you in an image search, then kept on the phone. */
object PaperMaps {
    fun file(c: android.content.Context, r: Resort) = File(File(c.filesDir, "papermaps").apply { mkdirs() }, "${r.key}.img")

    fun save(c: android.content.Context, r: Resort, url: String) {
        val bytes = if (url.startsWith("data:")) Base64.decode(url.substringAfter("base64,"), Base64.DEFAULT)
        else (URL(url).openConnection() as HttpURLConnection).run {
            connectTimeout = 15_000; readTimeout = 30_000
            setRequestProperty("User-Agent", "Mozilla/5.0 (Android) Nivo")
            inputStream.use { it.readBytes() }
        }
        val probe = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, probe)
        if (probe.outWidth <= 0) error("that isn't a picture")
        if (probe.outWidth < 500) error("that picture is too small to read. Open it first, then hold it.")
        file(c, r).writeBytes(bytes)
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PaperMapScreen(r: Resort, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf(PaperMaps.file(ctx, r).exists()) }
    var choosing by remember { mutableStateOf(!saved) }
    var status by remember { mutableStateOf<String?>(null) }
    BackHandler { if (choosing && saved) choosing = false else onClose() }

    Column(Modifier.fillMaxSize().background(N.Bg).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(Icons.Outlined.Close, "Close") }
            Text(r.name, Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (saved) TextButton({ choosing = !choosing }) { Text(if (choosing) "Show map" else "Change map") }
        }
        if (choosing) {
            Text(
                status ?: "Open the resort's trail map below, then press and hold it to keep it in Nivo.",
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 16.sp,
                color = if (status?.startsWith("Couldn't") == true) N.Red else N.Sub
            )
            AndroidView(
                factory = { c ->
                    WebView(c).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        webViewClient = WebViewClient()
                        setOnLongClickListener {
                            val hit = hitTestResult
                            val url = hit.extra
                            if ((hit.type == WebView.HitTestResult.IMAGE_TYPE || hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) && url != null) {
                                status = "Saving…"
                                scope.launch {
                                    runCatching { withContext(Dispatchers.IO) { PaperMaps.save(ctx, r, url) } }
                                        .onSuccess { saved = true; choosing = false; status = null }
                                        .onFailure { status = "Couldn't keep it: ${it.message}" }
                                }
                                true
                            } else false
                        }
                        loadUrl("https://www.google.com/search?tbm=isch&q=" + Net.enc("${r.name} trail map"))
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        } else ZoomableMap(PaperMaps.file(ctx, r))
    }
}

@Composable
private fun ZoomableMap(f: File) {
    val bitmap = remember(f) {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        // Big resort maps can be huge; keep it under about 4000 px across.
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
    Box(Modifier.fillMaxSize().transformable(state), contentAlignment = Alignment.Center) {
        if (bitmap == null) Text("This map can't be opened. Choose another.", color = N.Sub)
        else Image(
            bitmap, "Trail map",
            Modifier.fillMaxSize().graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y)
        )
    }
}
