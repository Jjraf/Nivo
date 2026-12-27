package com.jjraf.nivo

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Friends: sign in, friend codes and requests, who's on the mountain, and leaderboards. */
@Composable
fun FriendsContent(reload: Int, onLocate: (Spot) -> Unit) {
    val ctx = LocalContext.current
    val u = remember { units(ctx) }
    val scope = rememberCoroutineScope()
    val social by Cloud.state.collectAsState()
    var mine by remember { mutableStateOf<List<DaySummary>>(emptyList()) }
    var board by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf<Friend?>(null) }
    LaunchedEffect(reload) { mine = withContext(Dispatchers.IO) { Days.list(ctx, Prefs.activeId(ctx)) } }

    fun run(block: suspend () -> Unit) = scope.launch {
        busy = true; message = null
        runCatching { block() }.onFailure { message = Cloud.explain(it).ifBlank { null } }
        busy = false
    }

    val boards = listOf("Days", "Vertical", "Daily Vertical", "Runs", "Time", "Distance", "Daily Distance", "Speed")
    val titles = listOf("Days on Mountain", "Total Vertical", "Most Vertical in a Day", "Runs", "Time on Mountain", "Total Distance", "Longest Day", "Top Speed")
    data class Row(val name: String, val days: List<CloudDay>, val me: Boolean)
    val rows = buildList {
        add(Row(Prefs.name(ctx).ifBlank { "You" }, mine.map { CloudDay(it.id, it.runs, it.vertical, it.distance, it.maxSpeed, it.recordedMs) }, true))
        social.friends.forEach { add(Row(it.name, it.days, false)) }
    }
    fun score(d: List<CloudDay>): Double = if (d.isEmpty()) 0.0 else when (board) {
        0 -> d.size.toDouble(); 1 -> d.sumOf { it.vertical }; 2 -> d.maxOf { it.vertical }; 3 -> d.sumOf { it.runs }.toDouble()
        4 -> d.sumOf { it.recordedMs }.toDouble(); 5 -> d.sumOf { it.distance }; 6 -> d.maxOf { it.distance }; else -> d.maxOf { it.maxSpeed }
    }
    fun show(v: Double): String = when (board) {
        0, 3 -> "${v.toLong()}"; 1, 2 -> u.height(v); 4 -> duration(v.toLong()); 5, 6 -> u.distance(v); else -> u.speed(v)
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 140.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { SheetHeader("Friends") }

        if (!Cloud.configured(ctx)) item {
            Text("Friends aren't available in this version.", color = N.Sub, fontSize = 17.sp)
        } else if (!social.signedIn) item {
            NCard {
                Text("Ski with friends", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "See friends on the map while you're both recording, and compare days on the leaderboards. Only friends you accept can see you.",
                    Modifier.padding(top = 6.dp, bottom = 16.dp), color = N.Sub, fontSize = 16.sp
                )
                BigButton(if (busy) "Signing in…" else "Sign in with Google", Modifier.fillMaxWidth()) {
                    val activity = generateSequence(ctx) { (it as? android.content.ContextWrapper)?.baseContext }.firstOrNull { it is android.app.Activity } as? android.app.Activity
                    if (activity == null) message = "Sign-in couldn't open. Restart Nivo and try again."
                    else if (!busy) run { Cloud.signIn(activity) }
                }
                message?.let { Text(it, Modifier.padding(top = 12.dp), color = N.AmberText, fontSize = 15.sp) }
            }
        } else {
            social.problem?.let { p -> item {
                NCard {
                    Text(p, color = N.AmberText, fontSize = 16.sp)
                    TextButton({ Cloud.setUp(ctx) }) { Text("Try again") }
                }
            } }
            item {
                NCard {
                    Text("Your friend code", color = N.Sub, fontSize = 15.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(social.code.ifBlank { "……" }, Modifier.weight(1f), fontSize = 34.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, letterSpacing = 3.sp)
                    }
                    BigButton("Invite friends", Modifier.fillMaxWidth().padding(top = 8.dp), icon = Icons.Outlined.Share) {
                        if (social.code.isBlank()) return@BigButton
                        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, "Ski with me on Nivo: ${Cloud.inviteLink(ctx, social.code)}"), "Invite friends"))
                    }
                    Text("Friends who open your link get asked to add you. They can also type your code.", Modifier.padding(top = 8.dp), color = N.Sub, fontSize = 14.sp)
                }
            }
            item {
                NCard {
                    Text("Add a friend", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            code, { code = it.uppercase().filter(Char::isLetterOrDigit).take(6) }, Modifier.weight(1f),
                            placeholder = { Text("Friend code") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters)
                        )
                        Spacer(Modifier.width(10.dp))
                        Button({ run { Cloud.addFriend(ctx, code); code = ""; message = "Request sent." } }, enabled = code.length == 6 && !busy,
                            colors = ButtonDefaults.buttonColors(containerColor = N.Blue, contentColor = N.OnBlue)) { Text("Add") }
                    }
                }
            }
            message?.let { m -> item { Text(m, color = N.Sub, fontSize = 15.sp) } }
            if (social.requests.isNotEmpty()) {
                item { SectionTitle("Requests") }
                items(social.requests, key = { "r" + it.uid }) { r ->
                    NCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Avatar(r.name, 40.dp); Spacer(Modifier.width(12.dp))
                            Text(r.name, Modifier.weight(1f), fontSize = 18.sp)
                            TextButton({ run { Cloud.decline(ctx, r.uid) } }) { Text("Decline", color = N.Sub) }
                            Button({ run { Cloud.accept(ctx, r.uid) } }, colors = ButtonDefaults.buttonColors(containerColor = N.Blue, contentColor = N.OnBlue)) { Text("Accept") }
                        }
                    }
                }
            }
            item { SectionTitle("Friends") }
            if (social.friends.isEmpty()) item {
                Text("Share your code with a friend, or add theirs above.", color = N.Sub, fontSize = 16.sp)
            }
            items(social.friends, key = { "f" + it.uid }) { f ->
                NCard(onClick = if (f.live) ({ onLocate(f.spot!!) }) else null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box {
                            Avatar(f.name, 44.dp)
                            if (f.live) Box(Modifier.align(Alignment.BottomEnd).size(12.dp).clip(RoundedCornerShape(6.dp)).background(N.GreenText))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(f.name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            Text(status(f, u), color = if (f.live) N.GreenText else N.Sub, fontSize = 14.sp)
                        }
                        IconButton({ removing = f }) { Icon(Icons.Outlined.Close, "Remove ${f.name}", tint = N.Faint) }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(4.dp)); SectionTitle("Leaderboards") }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                boards.forEachIndexed { i, b -> Pill(b, board == i) { board = i } }
            }
        }
        item { Text(titles[board], fontSize = 26.sp, fontWeight = FontWeight.SemiBold) }
        val ranked = rows.map { it to score(it.days) }.sortedByDescending { it.second }
        if (ranked.all { it.second == 0.0 }) item {
            Text("No days yet. Record a day to get on the board.", fontSize = 17.sp, color = N.Sub)
        } else items(ranked.size) { i ->
            val (r, v) = ranked[i]
            NCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}", Modifier.width(28.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = if (i == 0) N.AmberText else N.Blue)
                    Avatar(r.name, 40.dp); Spacer(Modifier.width(12.dp))
                    Text(if (r.me) "${r.name} (you)" else r.name, Modifier.weight(1f), fontSize = 18.sp)
                    Text(if (v == 0.0) "—" else show(v), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    removing?.let { f ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${f.name}?") },
            text = { Text("You'll stop seeing each other on the map and the leaderboards.") },
            confirmButton = { TextButton({ removing = null; run { Cloud.remove(ctx, f.uid) } }) { Text("Remove", color = N.Red) } },
            dismissButton = { TextButton({ removing = null }) { Text("Cancel") } }
        )
    }
}

private fun status(f: Friend, u: Units): String {
    val s = f.spot ?: return "Not recording"
    if (!f.live) return "Not recording"
    val ago = ((System.currentTimeMillis() - s.time) / 60_000).toInt()
    val parts = listOfNotNull(
        s.state.ifBlank { "Recording" }.replaceFirstChar(Char::uppercase),
        s.resort.ifBlank { null },
        if (s.speed > 2) u.speed(s.speed) else null,
        if (ago <= 0) "now" else "$ago min ago"
    )
    return parts.joinToString(" · ") + "  ›"
}

/** Shown when Nivo was opened from a friend's invite link. */
@Composable
fun InviteDialog() {
    val ctx = LocalContext.current
    val code by Cloud.invite.collectAsState()
    val social by Cloud.state.collectAsState()
    val c = code ?: return
    val scope = rememberCoroutineScope()
    var name by remember(c) { mutableStateOf<String?>(null) }
    var message by remember(c) { mutableStateOf<String?>(null) }
    var busy by remember(c) { mutableStateOf(false) }
    LaunchedEffect(c, social.signedIn) {
        if (social.signedIn) name = runCatching { Cloud.nameForCode(ctx, c) }.getOrNull()
        if (social.signedIn && name == null) message = "This invite link doesn't work anymore. Ask your friend for a new one."
    }
    fun close() { Cloud.invite.value = null }
    AlertDialog(
        onDismissRequest = ::close,
        title = { Text(if (name != null) "Add ${name} as a friend?" else "Friend invite") },
        text = {
            Column {
                Text(
                    when {
                        !Cloud.configured(ctx) -> "Friends aren't available in this version."
                        !social.signedIn -> "Sign in with Google to accept this invite. You'll see each other on the map while recording."
                        else -> "You'll see each other on the map while recording, and on the leaderboards."
                    }
                )
                message?.let { Text(it, Modifier.padding(top = 10.dp), color = N.AmberText) }
            }
        },
        confirmButton = {
            TextButton({
                if (busy) return@TextButton
                busy = true
                scope.launch {
                    runCatching {
                        if (!social.signedIn) {
                            val activity = generateSequence(ctx) { (it as? android.content.ContextWrapper)?.baseContext }.firstOrNull { it is android.app.Activity } as? android.app.Activity
                                ?: error("sign-in couldn't open")
                            Cloud.signIn(activity)
                        } else {
                            Cloud.addFriend(ctx, c)
                            close()
                        }
                    }.onFailure { message = Cloud.explain(it).ifBlank { null } }
                    busy = false
                }
            }, enabled = Cloud.configured(ctx) && !(social.signedIn && name == null)) {
                Text(if (busy) "Please wait…" else if (social.signedIn) "Add" else "Sign in with Google")
            }
        },
        dismissButton = { TextButton(::close) { Text("Not now") } }
    )
}
