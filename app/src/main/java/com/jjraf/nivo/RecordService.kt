package com.jjraf.nivo

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.FileWriter

data class Live(
    val id: Long = 0,
    val paused: Boolean = false,
    val stats: Stats = Stats(),
    /** The route so far, refreshed with the stats. */
    val track: List<List<Pt>> = emptyList(),
    val recordedMs: Long = 0,
    val speed: Double = 0.0,
    val accuracy: Double = 0.0,
    /** Wall-clock time of the last usable fix, 0 if none yet. */
    val lastFix: Long = 0,
    val error: String? = null
) {
    val recording get() = id != 0L
}

/** Records GPS in the foreground so it keeps going with the screen off. */
class RecordService : Service() {
    companion object {
        private const val START = "start"
        private const val PAUSE = "pause"
        private const val RESUME = "resume"
        private const val FINISH = "finish"
        private const val REMIND = "remind"
        private const val REMINDERS = "reminders"
        private const val REMIND_ID = 2
        private const val CHANNEL = "recording"
        private const val NOTE_ID = 1
        private const val WORST_ACCURACY_M = 40f

        private val _live = MutableStateFlow(Live())
        val live: StateFlow<Live> = _live

        private fun send(c: Context, action: String) {
            runCatching { c.startForegroundService(Intent(c, RecordService::class.java).setAction(action)) }
                .onFailure { _live.value = _live.value.copy(error = "Android blocked recording: ${it.message}") }
        }

        fun start(c: Context) = send(c, START)
        fun pause(c: Context) = send(c, PAUSE)
        fun resume(c: Context) = send(c, RESUME)
        fun finish(c: Context) = send(c, FINISH)

        /** After the last-chair time changes: sets the reminders again if a day is being recorded. */
        fun remindersChanged(c: Context) { if (_live.value.recording) send(c, REMIND) }

        /** Called when the app opens: continues a recording that Android killed. */
        fun continueIfInterrupted(c: Context) {
            if (Prefs.activeId(c) != 0L && !_live.value.recording && hasLocation(c)) send(c, START)
        }

        fun hasLocation(c: Context) =
            c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    // Everything below runs on this one thread, except the startForeground call.
    private val thread = HandlerThread("recorder")
    private lateinit var handler: Handler
    private lateinit var locations: LocationManager
    private lateinit var wake: PowerManager.WakeLock

    private var id = 0L
    private var writer: FileWriter? = null
    private val chunks = ArrayList<MutableList<Pt>>()
    private var lastAnalysis = 0L
    private var listening = false

    // The older callbacks are abstract before Android 11, so they are spelled out.
    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) = onFix(location)
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("Needed on Android 9 and older")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        thread.start()
        handler = Handler(thread.looper)
        locations = getSystemService(LocationManager::class.java)
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nivo:recording")
        wake.setReferenceCounted(false)
        getSystemService(NotificationManager::class.java).apply {
            createNotificationChannel(NotificationChannel(CHANNEL, "Recording", NotificationManager.IMPORTANCE_LOW).apply {
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            })
            createNotificationChannel(NotificationChannel(REMINDERS, "Last chair and records", NotificationManager.IMPORTANCE_HIGH).apply {
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            })
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTE_ID, if (_live.value.recording) notification() else notification("Starting"), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(NOTE_ID, if (_live.value.recording) notification() else notification("Starting"))
            }
        } catch (e: Exception) {
            // Android can refuse this after killing the app. Opening Nivo continues the recording.
            _live.value = Live(error = "Android blocked recording: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }
        // A null intent means Android restarted us after killing the app.
        val action = intent?.action ?: START
        handler.post {
            try {
                when (action) {
                    START -> begin()
                    PAUSE -> setPaused(true)
                    RESUME -> setPaused(false)
                    FINISH -> end()
                    REMIND -> scheduleReminders()
                }
            } catch (e: Exception) {
                _live.value = _live.value.copy(error = "Recording problem: ${e.message}")
            }
        }
        return START_STICKY
    }

    private fun begin() {
        if (id != 0L) return
        val saved = Prefs.activeId(this)
        id = if (saved != 0L) saved else System.currentTimeMillis()
        val paused = saved != 0L && Prefs.paused(this)
        if (saved != 0L) Days.load(this, id).forEach { chunks.add(it.toMutableList()) }
        else Days.setActivity(this, id, Prefs.activity(this))
        chunks.add(ArrayList())
        writer = FileWriter(Days.file(this, id), true)
        // The newline closes a line that was cut off when the app died.
        if (saved != 0L) write("\n" + Days.BREAK_LINE)
        Prefs.setActive(this, id, paused)
        _live.value = Live(id = id, paused = paused)
        publish(force = true)
        if (!paused) listen()
        notifyNow()
        scheduleReminders()
    }

    private val reminderToken = Any()

    /** Warns 30 and 10 minutes before the last chair, while recording. */
    private fun scheduleReminders() {
        handler.removeCallbacksAndMessages(reminderToken)
        val minutes = Prefs.lastChair(this)
        if (minutes < 0 || id == 0L) return
        val close = java.time.LocalDate.now().atTime(minutes / 60, minutes % 60)
            .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        for (before in listOf(30, 10)) {
            val at = close - before * 60_000L
            val wait = at - System.currentTimeMillis()
            if (wait > 0) handler.postAtTime({ remind(before, close) }, reminderToken, android.os.SystemClock.uptimeMillis() + wait)
        }
    }

    private fun remind(before: Int, close: Long) {
        if (id == 0L) return
        alert("Last chair in $before minutes", "Lifts close at ${clock(close)}.")
    }

    private fun alert(title: String, text: String) {
        getSystemService(NotificationManager::class.java).notify(
            REMIND_ID, Notification.Builder(this, REMINDERS)
                .setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text)
                .setAutoCancel(true).setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
                .build()
        )
    }

    private fun setPaused(paused: Boolean) {
        if (id == 0L) begin()
        if (_live.value.paused == paused) return
        Prefs.setActive(this, id, paused)
        if (paused) {
            stopListening()
        } else {
            if (chunks.last().isNotEmpty()) {
                chunks.add(ArrayList())
                write(Days.BREAK_LINE)
            }
            listen()
        }
        _live.value = _live.value.copy(paused = paused, speed = 0.0, lastFix = 0)
        publish(force = true)
        notifyNow()
    }

    private fun end() {
        stopListening()
        runCatching { writer?.close() }
        writer = null
        val finished = if (id != 0L) id else Prefs.activeId(this)
        if (finished != 0L && Days.load(this, finished).sumOf { it.size } < 2) Days.delete(this, finished)
        Cloud.stopSharing(this)
        handler.removeCallbacksAndMessages(reminderToken)
        if (finished != 0L) runCatching {
            val all = Days.list(this, 0)
            all.firstOrNull { it.id == finished }?.let { Cloud.uploadDay(this, it) }
            val prs = Records.forDay(all, finished, units(this))
            if (prs.isNotEmpty()) alert(
                if (prs.size == 1) "New personal record" else "${prs.size} new personal records",
                prs.joinToString(" · ") { "${it.label} ${it.value}" }
            )
        }
        Prefs.setActive(this, 0, false)
        id = 0
        chunks.clear()
        _live.value = Live()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    @SuppressLint("MissingPermission", "WakelockTimeout")
    private fun listen() {
        if (listening) return
        if (!hasLocation(this)) {
            _live.value = _live.value.copy(error = "Nivo needs precise location to record")
            return
        }
        wake.acquire()
        locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener, thread.looper)
        listening = true
    }

    private fun stopListening() {
        if (listening) locations.removeUpdates(listener)
        listening = false
        if (wake.isHeld) wake.release()
    }

    private fun onFix(l: Location) {
        if (id == 0L || _live.value.paused) return
        if (!l.hasAccuracy() || l.accuracy > WORST_ACCURACY_M) return
        val chunk = chunks.last()
        val previous = chunk.lastOrNull()
        if (previous != null && l.time <= previous.t) return
        val altitude = if (l.hasAltitude()) l.altitude else previous?.alt ?: return
        val p = Pt(l.time, l.latitude, l.longitude, altitude, if (l.hasSpeed()) l.speed.toDouble() else 0.0, l.accuracy.toDouble())
        chunk.add(p)
        write(Days.line(p))
        _live.value = _live.value.copy(
            speed = p.speed, accuracy = p.acc, lastFix = System.currentTimeMillis(), recordedMs = recordedMs()
        )
        publish()
        shareWithFriends(p, chunk)
    }

    private var resortName = ""
    private var resortCheckedAt = 0L

    /** Friends see a dot on their map: on a lift, on a run, or stopped. */
    private fun shareWithFriends(p: Pt, chunk: List<Pt>) {
        if (!Cloud.signedIn(this)) return
        val before = chunk.getOrNull(chunk.size - 20)
        val state = when {
            before == null -> ""
            p.alt - before.alt > 4 -> "on a lift"
            before.alt - p.alt > 4 -> "on a run"
            p.speed < 1 -> "stopped"
            else -> ""
        }
        if (System.currentTimeMillis() - resortCheckedAt > 10 * 60_000L) {
            resortCheckedAt = System.currentTimeMillis()
            resortName = Resorts.saved(this).minByOrNull { Tracks.meters(p, Pt(0, it.lat, it.lon, 0.0, 0.0, 0.0)) }
                ?.takeIf { Tracks.meters(p, Pt(0, it.lat, it.lon, 0.0, 0.0, 0.0)) < 8000 }?.name.orEmpty()
        }
        Cloud.share(this, p, state, resortName)
    }

    private fun recordedMs() = chunks.sumOf { if (it.size < 2) 0L else it.last().t - it.first().t }

    private fun write(s: String) {
        try {
            writer?.apply { write(s); flush() }
        } catch (e: Exception) {
            _live.value = _live.value.copy(error = "Couldn't save GPS (${e.message}). Is storage full?")
        }
    }

    /** Works out runs and lifts every few seconds, not on every fix, to spare the battery. */
    private fun publish(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastAnalysis < 5000) return
        lastAnalysis = now
        _live.value = _live.value.copy(
            stats = Tracks.analyze(chunks), track = chunks.map { it.toList() }, recordedMs = recordedMs()
        )
        notifyNow()
    }

    private fun notifyNow() {
        val s = _live.value
        if (!s.recording) return
        getSystemService(NotificationManager::class.java).notify(NOTE_ID, notification())
    }

    /** Stats and a Pause or Resume button, readable on the lock screen. */
    private fun notification(fallback: String? = null): Notification {
        val s = _live.value
        val u = units(this)
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_STATUS)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        if (fallback != null || !s.recording) return b.setContentTitle("Nivo").setContentText(fallback ?: "Starting").build()
        val stats = "${runs(s.stats.runs.size)} · ${u.height(s.stats.vertical)} · ${u.speed(s.stats.maxSpeed)} top"
        val fresh = s.lastFix != 0L && System.currentTimeMillis() - s.lastFix < 10_000
        val title = when {
            s.paused -> "Paused · ${duration(s.recordedMs)} recorded"
            fresh -> "Recording · ${u.speed(s.speed)}"
            else -> "Recording · looking for GPS"
        }
        b.setContentTitle(title).setContentText(stats)
        if (!s.paused) b.setUsesChronometer(true).setWhen(System.currentTimeMillis() - s.recordedMs).setShowWhen(true)
        val action = if (s.paused) RESUME else PAUSE
        val pi = PendingIntent.getService(this, if (s.paused) 11 else 10, Intent(this, RecordService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)
        b.addAction(
            Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this, if (s.paused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause),
                if (s.paused) "Resume" else "Pause", pi
            ).build()
        )
        return b.build()
    }

    override fun onDestroy() {
        stopListening()
        runCatching { writer?.close() }
        thread.quitSafely()
        if (id != 0L) _live.value = Live() // killed mid-recording: opening the app continues it
        super.onDestroy()
    }
}
