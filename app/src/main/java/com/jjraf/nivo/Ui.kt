package com.jjraf.nivo

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.sin

val CardShape = RoundedCornerShape(26.dp)

@Composable
fun NCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, padding: Dp = 20.dp, content: @Composable ColumnScope.() -> Unit) {
    val m = modifier.fillMaxWidth().clip(CardShape).background(N.Card)
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(padding)
    Column(m, content = content)
}

/** Big number with a small unit after it, like "6,398 FT". */
@Composable
fun ValueText(v: Pair<String, String>, size: TextUnit = 20.sp, color: Color = N.Text) = Text(
    buildAnnotatedString {
        withStyle(SpanStyle(fontSize = size, fontWeight = FontWeight.Bold)) { append(v.first) }
        if (v.second.isNotEmpty()) withStyle(SpanStyle(fontSize = size * 0.72f, fontWeight = FontWeight.Bold)) { append(" " + v.second) }
    },
    color = color, lineHeight = size * 1.15f, maxLines = 1
)

@Composable
fun StatTile(
    icon: ImageVector, label: String, value: Pair<String, String>,
    modifier: Modifier = Modifier, bg: Color = N.Tile, tint: Color = N.Text
) {
    Row(
        modifier.clip(RoundedCornerShape(22.dp)).background(bg).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, Modifier.size(26.dp), tint = tint)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(label, fontSize = 14.sp, color = N.Sub, lineHeight = 16.sp, maxLines = 2)
            ValueText(value, color = tint.takeIf { it != N.Text } ?: N.Text)
        }
    }
}

/** Two tiles per row. */
@Composable
fun TileGrid(tiles: List<@Composable (Modifier) -> Unit>) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        tiles.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { it(Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun CircleAction(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(74.dp).clip(CircleShape).background(N.Blue), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(36.dp), tint = N.OnBlue)
        }
        Spacer(Modifier.height(6.dp))
        Text(label, color = N.Blue, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
fun SheetHeader(title: String, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontSize = 34.sp, fontWeight = FontWeight.Bold, color = N.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        actions()
    }
}

@Composable
fun HeaderIcon(icon: ImageVector, label: String, onClick: () -> Unit) =
    IconButton(onClick) { Icon(icon, label, Modifier.size(28.dp), tint = N.Text) }

@Composable
fun Avatar(name: String, size: Dp = 48.dp, onClick: (() -> Unit)? = null) {
    Box(
        Modifier.size(size).clip(CircleShape).background(Color(0xFF8A8A8A))
            .let { if (onClick != null) it.clickable(onClick = onClick).semantics { contentDescription = "Account" } else it },
        contentAlignment = Alignment.Center
    ) { Text(name.take(1).uppercase().ifBlank { "N" }, color = Color.White, fontSize = (size.value * 0.42f).sp) }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.padding(top = 10.dp), fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = N.Text)

@Composable
fun Pill(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(44.dp).clip(RoundedCornerShape(12.dp))
            .background(if (selected) N.Blue else Color.Transparent)
            .border(BorderStroke(1.5.dp, N.Blue), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick).padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center
    ) { Text(text, color = if (selected) N.OnBlue else N.Blue, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
}

@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEachIndexed { i, s ->
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(CircleShape).background(if (i == selected) N.Strong else N.Seg)
                    .clickable { onSelect(i) },
                contentAlignment = Alignment.Center
            ) { Text(s, color = if (i == selected) Color.White else N.Blue, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
}

@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, color: Color = N.Strong, icon: ImageVector? = null, onClick: () -> Unit) {
    Button(
        onClick, modifier.height(56.dp), shape = CircleShape,
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = if (color == N.Blue) N.OnBlue else Color.White)
    ) {
        icon?.let { Icon(it, null); Spacer(Modifier.width(10.dp)) }
        Text(text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Round dark buttons over the map. */
@Composable
fun MapButton(label: String, onClick: () -> Unit, icon: ImageVector? = null, text: String? = null, active: Boolean = false) {
    Box(
        Modifier.size(56.dp).clip(CircleShape).background(N.Nav.copy(alpha = 0.92f))
            .clickable(onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(28.dp), tint = if (active) N.Blue else N.Text)
        if (text != null) Text(text, color = if (active) N.Blue else N.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
    }
}

/** Layers, 3D and the compass, top right of every map. */
@Composable
fun MapControls(modifier: Modifier, onOptions: () -> Unit, threeD: Boolean?, onThreeD: () -> Unit, bearing: Double, onNorth: () -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        MapButton("Map options", onOptions, icon = Icons.Outlined.Layers)
        if (threeD != null) MapButton("3D", onThreeD, text = "3D", active = threeD)
        Compass(bearing, onNorth)
    }
}

@Composable
private fun Compass(bearing: Double, onClick: () -> Unit) {
    val letter = listOf("N", "E", "S", "W")[(((bearing + 45) % 360 + 360) % 360 / 90).toInt() % 4]
    Box(
        Modifier.size(56.dp).clip(CircleShape).background(N.Nav.copy(alpha = 0.92f)).clickable(onClick = onClick)
            .semantics { contentDescription = "Point north" },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(42.dp)) {
            val r = size.minDimension / 2
            for (i in 0 until 24) {
                val a = Math.toRadians(i * 15.0 - bearing)
                val long = i % 6 == 0
                val start = if (long) r * 0.74f else r * 0.82f
                drawLine(
                    if (i == 0) N.Red else N.Sub,
                    Offset(center.x + (start * sin(a)).toFloat(), center.y - (start * kotlin.math.cos(a)).toFloat()),
                    Offset(center.x + (r * sin(a)).toFloat(), center.y - (r * kotlin.math.cos(a)).toFloat()),
                    strokeWidth = if (long) 3f else 2f
                )
            }
        }
        Text(letter, color = N.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapOptionsSheet(look: MapLook, showSki: Boolean, onLook: (MapLook) -> Unit, onSki: (Boolean) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismiss, containerColor = N.Sheet, dragHandle = null) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Map Options", fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
            Text("Basemap", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = N.Sub, modifier = Modifier.padding(top = 8.dp))
            MapLook.entries.forEach { l ->
                OptionRow(l.label, l.subtitle, l == look, { Thumb(l) }) { onLook(l) }
            }
            Text("Layers", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = N.Sub, modifier = Modifier.padding(top = 12.dp))
            OptionRow("Lifts & Trails", "From OpenStreetMap, coloured by difficulty", showSki, { Thumb(null) }) { onSki(!showSki) }
            Spacer(Modifier.navigationBarsPadding())
        }
    }
}

@Composable
private fun OptionRow(title: String, sub: String, selected: Boolean, thumb: @Composable () -> Unit, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(104.dp).clip(RoundedCornerShape(24.dp)).background(N.Card)
            .border(if (selected) 2.5.dp else 0.dp, if (selected) N.Blue else Color.Transparent, RoundedCornerShape(24.dp))
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.width(104.dp).fillMaxHeight()) { thumb() }
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Text(sub, fontSize = 16.sp, color = N.Sub, lineHeight = 20.sp)
        }
    }
}

/** Small drawn previews of each map look. */
@Composable
private fun Thumb(look: MapLook?) {
    Canvas(Modifier.fillMaxSize()) {
        val (ground, line) = when (look) {
            MapLook.Topo -> Color(0xFFDDE8C8) to Color(0xFF9FB58A)
            MapLook.Satellite -> Color(0xFF2E4A2C) to Color(0xFF6C7F5E)
            MapLook.Dark -> Color(0xFF26353F) to Color(0xFF4C626E)
            null -> Color(0xFF1E2B33) to Color(0xFF3A4A53)
        }
        drawRect(ground)
        for (k in 1..5) {
            val p = Path()
            p.moveTo(0f, size.height * k / 6f)
            p.cubicTo(size.width * .3f, size.height * (k / 6f - .12f), size.width * .6f, size.height * (k / 6f + .1f), size.width, size.height * (k / 6f - .05f))
            drawPath(p, line, style = Stroke(if (look == MapLook.Topo) 2f else 3f))
        }
        val lift = if (look == null) N.Red else Color(0xFFE5484D)
        drawLine(lift, Offset(size.width * .15f, size.height * .1f), Offset(size.width * .85f, size.height * .75f), 5f)
        drawLine(lift, Offset(size.width * .45f, size.height * .05f), Offset(size.width * .9f, size.height * .35f), 5f)
        if (look == null) {
            drawLine(Color(0xFF3B8EEA), Offset(size.width * .1f, size.height * .9f), Offset(size.width * .6f, size.height * .2f), 4f)
            drawLine(Color(0xFF3FB950), Offset(size.width * .3f, size.height * .95f), Offset(size.width * .8f, size.height * .5f), 4f)
        }
    }
}

@Composable
fun Banner(icon: ImageVector, text: String, bg: Color, fg: Color) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(bg).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(26.dp))
        Spacer(Modifier.width(12.dp))
        Text(text, color = fg, fontSize = 19.sp)
    }
}

@Composable
fun ListRow(icon: ImageVector, iconBg: Color, title: String, sub: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(N.Card).clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(42.dp).clip(CircleShape).background(iconBg), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 20.sp)
            sub?.let { Text(it, fontSize = 15.sp, color = N.Sub) }
        }
    }
}

/** Opens a time picker for the last-chair reminder; "Off" turns it off. */
fun pickLastChair(c: android.content.Context, done: (Int) -> Unit) {
    val now = Prefs.lastChair(c).takeIf { it >= 0 } ?: (16 * 60)
    val d = android.app.TimePickerDialog(c, { _, h, m -> Prefs.setLastChair(c, h * 60 + m); RecordService.remindersChanged(c); done(h * 60 + m) },
        now / 60, now % 60, android.text.format.DateFormat.is24HourFormat(c))
    d.setTitle("Last chair")
    d.setButton(android.content.DialogInterface.BUTTON_NEUTRAL, "Off") { _, _ -> Prefs.setLastChair(c, -1); RecordService.remindersChanged(c); done(-1) }
    d.show()
}

fun lastChairText(minutes: Int): String = if (minutes < 0) "Off" else
    java.time.LocalTime.of(minutes / 60, minutes % 60).format(java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT))

/** "Last chair · 4:00 PM", tap to change. */
@Composable
fun LastChairRow(modifier: Modifier = Modifier) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var minutes by remember { mutableIntStateOf(Prefs.lastChair(ctx)) }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(N.Card).clickable { pickLastChair(ctx) { minutes = it } }
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(androidx.compose.material.icons.Icons.Outlined.NotificationsActive, null, tint = if (minutes >= 0) N.AmberText else N.Sub)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("Last chair reminder", fontSize = 17.sp)
            Text(if (minutes < 0) "Off · get a warning before lifts close" else "Warns 30 and 10 minutes before ${lastChairText(minutes)}", fontSize = 14.sp, color = N.Sub)
        }
        Text(lastChairText(minutes), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (minutes >= 0) N.AmberText else N.Sub)
    }
}
