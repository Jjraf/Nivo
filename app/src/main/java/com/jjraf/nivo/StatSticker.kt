package com.jjraf.nivo

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.*

/** A picture of the day's stats and route, on clear, black or white, like a story sticker. */
object StatSticker {
    enum class Background(val label: String) { Mountain("Mountain"), Clear("Clear"), Black("Black"), White("White") }

    private const val W = 1080
    private const val H = 1600

    fun draw(c: Context, id: Long, chunks: List<List<Pt>>, s: Stats, bg: Background): Bitmap {
        val u = units(c)
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        when (bg) {
            Background.Black -> cv.drawColor(Color.rgb(2, 8, 16))
            Background.White -> cv.drawColor(Color.WHITE)
            Background.Clear, Background.Mountain -> cv.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        }
        val light = bg == Background.White
        val ink = if (light) Color.rgb(11, 20, 22) else Color.WHITE
        val muted = if (light) Color.rgb(96, 104, 112) else Color.argb(215, 255, 255, 255)
        val blue = if (light) Color.rgb(38, 113, 203) else Color.rgb(160, 200, 254)
        val shadow = bg == Background.Clear || bg == Background.Mountain
        val mountain = bg == Background.Mountain

        val bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        fun text(t: String, y: Float, size: Float, color: Int, face: Typeface, spacing: Float = 0f) {
            p.textSize = size; p.color = color; p.typeface = face; p.letterSpacing = spacing
            if (shadow) p.setShadowLayer(14f, 0f, 3f, Color.argb(150, 0, 0, 0)) else p.clearShadowLayer()
            cv.drawText(t, W / 2f, y, p)
        }
        val stats = listOf("Distance" to u.distance(s.distance), "Vertical" to u.height(s.vertical), "Time" to duration(s.recordedMs))
        var y = if (mountain) 110f else 150f
        for ((label, value) in stats) {
            text(label, y, if (mountain) 42f else 46f, muted, Typeface.DEFAULT)
            text(value, y + (if (mountain) 104f else 112f), if (mountain) 104f else 112f, ink, bold)
            y += if (mountain) 205f else 250f
        }
        if (mountain) {
            val island = MountainArt.island(c, id, chunks, s)
            val maxW = W * 0.92f; val maxH = H - 240f - y
            val k = min(maxW / island.width, maxH / island.height)
            val w = island.width * k; val h = island.height * k
            val left = (W - w) / 2; val top = y + (maxH - h) / 2
            cv.drawBitmap(island, null, RectF(left, top, left + w, top + h), Paint(Paint.FILTER_BITMAP_FLAG))
            drawWordmark(cv, W / 2f, H - 80f, 128f, blue, shadow)
            return bmp
        }

        // The route, fitted into the space between the stats and the name.
        val pts = chunks.flatten()
        val top = y + 10f; val bottom = H - 230f
        if (pts.size > 1) {
            fun mx(lon: Double) = (lon + 180) / 360
            fun my(lat: Double): Double { val sn = sin(Math.toRadians(lat)); return 0.5 - ln((1 + sn) / (1 - sn)) / (4 * PI) }
            val x0 = pts.minOf { mx(it.lon) }; val x1 = pts.maxOf { mx(it.lon) }
            val y0 = pts.minOf { my(it.lat) }; val y1 = pts.maxOf { my(it.lat) }
            val boxW = W * 0.72; val boxH = (bottom - top).toDouble()
            val scale = min(boxW / max(x1 - x0, 1e-9), boxH / max(y1 - y0, 1e-9))
            val ox = W / 2.0 - (x0 + x1) / 2 * scale; val oy = (top + bottom) / 2.0 - (y0 + y1) / 2 * scale
            fun screen(list: List<Pt>): List<FloatArray> {
                val step = max(1, list.size / 800)
                return list.filterIndexed { i, _ -> i % step == 0 || i == list.lastIndex }.map { q -> floatArrayOf((mx(q.lon) * scale + ox).toFloat(), (my(q.lat) * scale + oy).toFloat()) }
            }
            fun path(p: List<FloatArray>) = Path().apply { p.forEachIndexed { i, q -> if (i == 0) moveTo(q[0], q[1]) else lineTo(q[0], q[1]) } }
            val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
                pathEffect = CornerPathEffect(12f)
                if (shadow) setShadowLayer(8f, 0f, 2f, Color.argb(90, 0, 0, 0))
            }
            val legs = s.legs.mapNotNull { l -> chunks.getOrNull(l.chunk)?.let { ch -> l to ch.subList(l.from, min(l.to, ch.lastIndex) + 1) } }.filter { it.second.size > 1 }
            if (legs.isEmpty()) {
                line.color = blue; line.strokeWidth = 9f
                chunks.forEach { if (it.size > 1) cv.drawPath(path(screen(it)), line) }
            } else {
                // Lifts faint; each run its own strand, laps of the same trail side by side.
                line.color = Color.argb(110, Color.red(blue), Color.green(blue), Color.blue(blue)); line.strokeWidth = 4f
                legs.filter { !it.first.isRun }.forEach { cv.drawPath(path(screen(it.second)), line) }
                val runs = legs.filter { it.first.isRun }
                val lanes = Laps.lanes(runs.map { r -> r.second.map { doubleArrayOf(it.lat, it.lon) } })
                line.color = Color.argb(215, Color.red(blue), Color.green(blue), Color.blue(blue)); line.strokeWidth = 7f
                runs.forEachIndexed { i, r -> cv.drawPath(path(Laps.shift(screen(r.second), lanes[i] * 10f)), line) }
            }
        }

        drawWordmark(cv, W / 2f, H - 80f, 128f, blue, shadow)
        return bmp
    }

    fun file(c: Context, bmp: Bitmap, id: Long): File =
        File(c.cacheDir, "export/nivo-$id.png").apply { parentFile?.mkdirs(); outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }

    /** Saves to Pictures/Nivo in the gallery. */
    fun save(c: Context, bmp: Bitmap, id: Long) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "Nivo ${dayName(id)}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Nivo")
        }
        val uri = c.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("couldn't save to the gallery")
        c.contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

/** Pick a background, then share, save or copy. */
@Composable
fun ShareStatsScreen(id: Long, chunks: List<List<Pt>>, stats: Stats, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onClose)
    var bg by remember { mutableStateOf(StatSticker.Background.Mountain) }
    var note by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    val bmp by produceState<Bitmap?>(null, bg) {
        value = null; failed = null
        value = runCatching { withContext(Dispatchers.IO) { StatSticker.draw(ctx, id, chunks, stats, bg) } }
            .onFailure { failed = if (bg == StatSticker.Background.Mountain) "The mountain needs an internet connection the first time. Try again online, or pick another background." else (it.message ?: "Something went wrong") }
            .getOrNull()
    }

    fun uri() = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", StatSticker.file(ctx, bmp!!, id))

    Column(Modifier.fillMaxSize().background(N.Bg).statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(Icons.Outlined.KeyboardArrowDown, "Close") }
            Text("Share your day", Modifier.weight(1f), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        }
        // A checkerboard behind the clear version shows which parts are see-through.
        Box(
            Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(20.dp))
                .background(if (bg == StatSticker.Background.Clear || bg == StatSticker.Background.Mountain) N.Card else androidx.compose.ui.graphics.Color.Transparent)
                .drawBehind {
                if (bg == StatSticker.Background.Clear || bg == StatSticker.Background.Mountain) {
                    val sq = 14.dp.toPx()
                    var yy = 0f; var row = 0
                    while (yy < size.height) {
                        var xx = if (row % 2 == 0) 0f else sq
                        while (xx < size.width) { drawRect(androidx.compose.ui.graphics.Color(0xFF2B3139), Offset(xx, yy), Size(sq, sq)); xx += sq * 2 }
                        yy += sq; row++
                    }
                }
            },
            contentAlignment = Alignment.Center
        ) {
            when {
                bmp != null -> Image(bmp!!.asImageBitmap(), "Preview", Modifier.fillMaxSize().padding(12.dp), contentScale = ContentScale.Fit)
                failed != null -> Text(failed!!, Modifier.padding(24.dp), color = N.Sub, fontSize = 16.sp)
                else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = N.Blue)
                    if (bg == StatSticker.Background.Mountain) Text("Painting your mountain…", Modifier.padding(top = 14.dp), color = N.Sub, fontSize = 15.sp)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("Background", color = N.Sub, fontSize = 15.sp)
        Spacer(Modifier.height(8.dp))
        Segmented(StatSticker.Background.entries.map { it.label }, bg.ordinal) { bg = StatSticker.Background.entries[it] }
        note?.let { Text(it, Modifier.padding(top = 10.dp), color = N.GreenText, fontSize = 15.sp) }
        Spacer(Modifier.height(16.dp))
        BigButton("Share", Modifier.fillMaxWidth(), icon = Icons.Outlined.Share) {
                if (bmp == null) return@BigButton
                ctx.startActivity(Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri()).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                    "Share your day"
                ))
            }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 16.dp)) {
            BigButton("Save", Modifier.weight(1f), color = N.Card, icon = Icons.Outlined.Download) {
                val b = bmp ?: return@BigButton
                scope.launch {
                    note = runCatching { withContext(Dispatchers.IO) { StatSticker.save(ctx, b, id) }; "Saved to your gallery in Pictures/Nivo." }
                        .getOrElse { "Couldn't save: ${it.message}" }
                }
            }
            BigButton("Copy", Modifier.weight(1f), color = N.Card, icon = Icons.Outlined.ContentCopy) {
                if (bmp == null) return@BigButton
                val clip = ClipData.newUri(ctx.contentResolver, "Nivo day", uri())
                ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                note = "Copied. Paste it into a story as a sticker."
            }
        }
    }
}
