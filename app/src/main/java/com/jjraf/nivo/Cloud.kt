package com.jjraf.nivo

import android.app.Activity
import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.database.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/** Where a friend is right now, while they record. */
data class Spot(val lat: Double, val lon: Double, val speed: Double, val state: String, val time: Long, val resort: String)

/** A friend's finished day, for the leaderboards. Full tracks never leave the phone. */
data class CloudDay(val id: Long, val runs: Int, val vertical: Double, val distance: Double, val maxSpeed: Double, val recordedMs: Long)

data class Friend(val uid: String, val name: String, val spot: Spot?, val days: List<CloudDay>) {
    /** Shown on the map only while fresh. */
    val live get() = spot != null && System.currentTimeMillis() - spot.time < 10 * 60_000L
}

data class Request(val uid: String, val name: String)

data class Social(
    val signedIn: Boolean = false,
    val name: String = "",
    val code: String = "",
    val friends: List<Friend> = emptyList(),
    val requests: List<Request> = emptyList(),
    val sent: List<Request> = emptyList(),
    /** Why something didn't work, shown on the Friends tab. */
    val problem: String? = null
)

/**
 * Friends, through Firebase Realtime Database:
 *   users/{uid}        name, code          codes/{code}       uid
 *   requests/{to}/{from}  name             friends/{uid}/{friend}  true
 *   live/{uid}         where you are while recording (friends only)
 *   days/{uid}/{id}    day totals for the leaderboards (friends only)
 * The database rules (in the repo as firebase-rules.json) decide who may read what.
 */
object Cloud {
    private var app: FirebaseApp? = null
    private val _state = MutableStateFlow(Social())
    val state: StateFlow<Social> = _state

    fun configured(c: Context) = c.getString(R.string.fb_app).isNotBlank()
    fun googleReady(c: Context) = c.getString(R.string.fb_web_client).isNotBlank()

    private fun app(c: Context): FirebaseApp? {
        if (app != null || !configured(c)) return app
        app = runCatching {
            FirebaseApp.getApps(c).firstOrNull { it.name == "nivo" } ?: FirebaseApp.initializeApp(
                c.applicationContext,
                FirebaseOptions.Builder()
                    .setProjectId(c.getString(R.string.fb_project))
                    .setApplicationId(c.getString(R.string.fb_app))
                    .setApiKey(c.getString(R.string.fb_key))
                    .setDatabaseUrl(c.getString(R.string.fb_db))
                    .build(),
                "nivo"
            )
        }.getOrNull()
        return app
    }

    private fun auth(c: Context) = app(c)?.let { FirebaseAuth.getInstance(it) }
    private fun db(c: Context) = app(c)?.let { FirebaseDatabase.getInstance(it).reference }
    private fun uid(c: Context) = auth(c)?.currentUser?.uid

    fun signedIn(c: Context) = uid(c) != null

    /** Google's account picker, then a Firebase account tied to it. */
    suspend fun signIn(activity: Activity) {
        val c = activity.applicationContext
        val auth = auth(c) ?: error("friends aren't set up in this version")
        if (!googleReady(c)) error("Google sign-in isn't switched on for Nivo yet")
        val option = GetGoogleIdOption.Builder()
            .setServerClientId(c.getString(R.string.fb_web_client))
            .setFilterByAuthorizedAccounts(false)
            .build()
        val result = CredentialManager.create(activity).getCredential(activity, GetCredentialRequest.Builder().addCredentialOption(option).build())
        val cred = result.credential
        if (cred !is CustomCredential || cred.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) error("that account can't be used")
        val google = GoogleIdTokenCredential.createFrom(cred.data)
        auth.signInWithCredential(GoogleAuthProvider.getCredential(google.idToken, null)).await()
        if (Prefs.name(c).isBlank()) Prefs.setName(c, google.givenName ?: google.displayName ?: "")
        start(c)
    }

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    /** Plain words for what went wrong. */
    fun explain(e: Throwable): String {
        val m = e.message.orEmpty()
        return when {
            e is androidx.credentials.exceptions.GetCredentialCancellationException -> ""
            e is androidx.credentials.exceptions.NoCredentialException -> "No Google account was found on this phone. Add one in the phone's settings, then try again."
            "ermission" in m || "denied" in m -> "The friends database refused access. Publish the database rules in Firebase, then try again."
            "network" in m.lowercase() -> "No internet connection. Try again when you're online."
            m.isNotBlank() -> m.replaceFirstChar(Char::uppercase).trimEnd('.') + "."
            else -> "Sign-in didn't work (${e.javaClass.simpleName})."
        }
    }

    /** Sets up your name and friend code if they're missing. */
    fun setUp(c: Context) = scope.launch {
        runCatching { ensureProfile(c) }
            .onSuccess { _state.value = _state.value.copy(problem = null) }
            .onFailure { _state.value = _state.value.copy(problem = explain(it)) }
    }

    fun signOut(c: Context) {
        stop()
        auth(c)?.signOut()
        _state.value = Social()
    }

    /** Your name and a friend code that's yours for good. */
    private suspend fun ensureProfile(c: Context) {
        val db = db(c) ?: return
        val me = uid(c) ?: return
        val existing = db.child("users/$me/code").get().await().getValue(String::class.java)
        val code = existing ?: run {
            var claimed: String? = null
            repeat(8) {
                if (claimed != null) return@repeat
                val tryCode = newCode()
                val ok = runCatching { db.child("codes/$tryCode").setValue(me).await() }.isSuccess
                if (ok) claimed = tryCode
            }
            claimed ?: error("couldn't make a friend code, try again")
        }
        db.child("users/$me").updateChildren(mapOf("name" to displayName(c), "code" to code)).await()
    }

    private fun newCode(): String {
        val letters = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return (1..6).map { letters.random() }.joinToString("")
    }

    private fun displayName(c: Context) = Prefs.name(c).ifBlank { "Skier" }

    /** Call after changing your name in Settings. */
    fun nameChanged(c: Context) {
        val me = uid(c) ?: return
        db(c)?.child("users/$me/name")?.setValue(displayName(c))
    }

    suspend fun addFriend(c: Context, codeIn: String) {
        val db = db(c) ?: error("not signed in")
        val me = uid(c) ?: error("not signed in")
        val code = codeIn.uppercase().filter { it.isLetterOrDigit() }
        if (code.length != 6) error("friend codes have 6 letters and numbers")
        val them = db.child("codes/$code").get().await().getValue(String::class.java) ?: error("no one has that code")
        if (them == me) error("that's your own code")
        if (_state.value.friends.any { it.uid == them }) error("you're already friends")
        // If they already asked you, this accepts.
        if (_state.value.requests.any { it.uid == them }) { accept(c, them); return }
        db.child("requests/$them/$me").setValue(mapOf("name" to displayName(c), "at" to ServerValue.TIMESTAMP)).await()
    }

    suspend fun accept(c: Context, from: String) {
        val db = db(c) ?: return
        val me = uid(c) ?: return
        db.updateChildren(mapOf("friends/$me/$from" to true, "friends/$from/$me" to true, "requests/$me/$from" to null)).await()
    }

    suspend fun decline(c: Context, from: String) {
        val me = uid(c) ?: return
        db(c)?.child("requests/$me/$from")?.removeValue()?.await()
    }

    suspend fun cancel(c: Context, to: String) {
        val me = uid(c) ?: return
        db(c)?.child("requests/$to/$me")?.removeValue()?.await()
    }

    suspend fun remove(c: Context, friend: String) {
        val db = db(c) ?: return
        val me = uid(c) ?: return
        db.updateChildren(mapOf("friends/$me/$friend" to null, "friends/$friend/$me" to null)).await()
    }

    // --- Invite links ---

    /** A code from an invite link that was opened, waiting to be confirmed on the Friends tab. */
    val invite = MutableStateFlow<String?>(null)

    fun inviteLink(c: Context, code: String) = "https://${c.getString(R.string.invite_host)}/add/$code"

    /** Picks the code out of https://<host>/add/CODE. */
    fun handleLink(uri: android.net.Uri?) {
        if (uri == null || uri.pathSegments.firstOrNull() != "add") return
        val code = uri.pathSegments.getOrNull(1)?.uppercase()?.filter { it.isLetterOrDigit() }?.take(6) ?: return
        if (code.length == 6) invite.value = code
    }

    /** The name behind a friend code, to show before sending the request. */
    suspend fun nameForCode(c: Context, code: String): String? {
        val db = db(c) ?: return null
        val uid = db.child("codes/$code").get().await().getValue(String::class.java) ?: return null
        return db.child("users/$uid/name").get().await().getValue(String::class.java)
    }

    // --- Sharing while recording ---

    private var lastShare = 0L

    /** From the recorder, at most every 15 seconds. */
    fun share(c: Context, p: Pt, state: String, resort: String) {
        if (!Prefs.shareLive(c)) return
        val now = System.currentTimeMillis()
        if (now - lastShare < 15_000) return
        val me = uid(c) ?: return
        lastShare = now
        db(c)?.child("live/$me")?.setValue(
            mapOf("lat" to p.lat, "lon" to p.lon, "speed" to p.speed, "state" to state, "t" to ServerValue.TIMESTAMP, "resort" to resort)
        )
    }

    fun stopSharing(c: Context) {
        lastShare = 0
        val me = uid(c) ?: return
        db(c)?.child("live/$me")?.removeValue()
    }

    fun uploadDay(c: Context, d: DaySummary) {
        val me = uid(c) ?: return
        if (d.runs == 0) return
        db(c)?.child("days/$me/${d.id}")?.setValue(
            mapOf("runs" to d.runs, "vertical" to d.vertical, "distance" to d.distance, "maxSpeed" to d.maxSpeed, "recordedMs" to d.recordedMs)
        )
    }

    fun removeDay(c: Context, id: Long) {
        val me = uid(c) ?: return
        db(c)?.child("days/$me/$id")?.removeValue()
    }

    // --- Listening ---

    private val listeners = ArrayList<Pair<Query, ValueEventListener>>()
    private val perFriend = HashMap<String, List<Pair<Query, ValueEventListener>>>()
    private val names = HashMap<String, String>()
    private val spots = HashMap<String, Spot?>()
    private val days = HashMap<String, List<CloudDay>>()
    private var friendIds = listOf<String>()

    private fun on(q: Query, f: (DataSnapshot) -> Unit): Pair<Query, ValueEventListener> {
        val l = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) = f(s)
            override fun onCancelled(e: DatabaseError) {}
        }
        q.addValueEventListener(l)
        return q to l
    }

    /** Keeps friends, requests and positions up to date while Nivo is open. */
    fun start(c: Context) {
        val db = db(c) ?: return
        val me = uid(c) ?: return
        if (listeners.isNotEmpty()) return
        _state.value = _state.value.copy(signedIn = true)
        setUp(c)
        listeners += on(db.child("users/$me")) { s ->
            _state.value = _state.value.copy(name = s.child("name").getValue(String::class.java) ?: "", code = s.child("code").getValue(String::class.java) ?: "")
        }
        listeners += on(db.child("requests/$me")) { s ->
            _state.value = _state.value.copy(requests = s.children.map { Request(it.key!!, it.child("name").getValue(String::class.java) ?: "Skier") })
        }
        listeners += on(db.child("friends/$me")) { s ->
            val ids = s.children.mapNotNull { it.key }
            (perFriend.keys - ids.toSet()).forEach { gone ->
                perFriend.remove(gone)?.forEach { (q, l) -> q.removeEventListener(l) }
                names.remove(gone); spots.remove(gone); days.remove(gone)
            }
            for (f in ids) if (f !in perFriend) perFriend[f] = listOf(
                on(db.child("users/$f/name")) { n -> names[f] = n.getValue(String::class.java) ?: "Skier"; emit() },
                on(db.child("live/$f")) { l ->
                    spots[f] = if (!l.exists()) null else Spot(
                        l.child("lat").num(), l.child("lon").num(), l.child("speed").num(),
                        l.child("state").getValue(String::class.java) ?: "", l.child("t").num().toLong(),
                        l.child("resort").getValue(String::class.java) ?: ""
                    )
                    emit()
                },
                on(db.child("days/$f").orderByKey().limitToLast(200)) { d ->
                    days[f] = d.children.map {
                        CloudDay(it.key!!.toLong(), it.child("runs").num().toInt(), it.child("vertical").num(), it.child("distance").num(), it.child("maxSpeed").num(), it.child("recordedMs").num().toLong())
                    }
                    emit()
                }
            )
            friendIds = ids
            emit()
        }
        // Requests you sent that haven't been answered: found by checking each one you know of isn't needed;
        // they show on the other person's phone until accepted.
    }

    private fun DataSnapshot.num(): Double = (value as? Number)?.toDouble() ?: 0.0

    private fun emit() {
        _state.value = _state.value.copy(friends = friendIds.map { Friend(it, names[it] ?: "Skier", spots[it], days[it].orEmpty()) }.sortedBy { it.name.lowercase() })
    }

    private fun stop() {
        listeners.forEach { (q, l) -> q.removeEventListener(l) }
        listeners.clear()
        perFriend.values.flatten().forEach { (q, l) -> q.removeEventListener(l) }
        perFriend.clear(); names.clear(); spots.clear(); days.clear(); friendIds = emptyList()
    }
}
