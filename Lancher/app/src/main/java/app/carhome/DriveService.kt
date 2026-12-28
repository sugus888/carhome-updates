package app.carhome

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
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.util.Log
import kotlinx.coroutines.flow.update
import kotlin.concurrent.thread

/** Speaks Thai when the box has a Thai voice, and says nothing otherwise; the beep always comes first. */
private class Voice(private val c: Context) {
    private var ready = false
    private val speech: TextToSpeech = TextToSpeech(c) { status ->
        ready = status == TextToSpeech.SUCCESS && runCatching { talk() }.getOrDefault(false)
    }

    private fun talk() = speech.setLanguage(java.util.Locale("th", "TH")) >= TextToSpeech.LANG_AVAILABLE

    fun say(text: String) {
        if (!ready) return
        speech.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        speech.speak(text, TextToSpeech.QUEUE_FLUSH, null, "camera")
    }

    fun close() = speech.shutdown()
}

/** Reads GPS once a second and keeps the trip running while other apps are on screen. */
class DriveService : Service(), LocationListener {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var tracker: TripTracker
    private var lastFixAt = 0L
    private var stillSince = 0L
    private var ticks = 0
    @Volatile private var limits: LimitFinder? = null
    private var warned: String? = null
    private var wasWatched = false
    private val watch = CameraWatch()
    private var warnedStage: CameraStage? = null
    private var wasNear = false
    private var demoUntil = 0L
    private val voice by lazy { Voice(this) }

    private val tick = object : Runnable {
        override fun run() {
            if (SystemClock.elapsedRealtime() - lastFixAt > 5000) Car.drive.update { it.copy(gps = false, accel = 0.0) }
            if (demoUntil in 1..SystemClock.elapsedRealtime()) {
                demoUntil = 0
                Car.drive.update { it.copy(camera = null) }
            }
            if (++ticks % 15 == 0) Car.save(tracker.trip)
            handler.postDelayed(this, 1000)
        }
    }

    @SuppressLint("MissingPermission")
    override fun onCreate() {
        super.onCreate()
        running = this
        tracker = TripTracker(Car.loadTrip())
        Car.drive.update { it.copy(trip = tracker.trip) }
        startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        val manager = getSystemService(LocationManager::class.java)
        val provider = listOf(LocationManager.GPS_PROVIDER, "fused", LocationManager.NETWORK_PROVIDER)
            .firstOrNull { it in manager.allProviders }
        if (provider != null) manager.requestLocationUpdates(provider, 1000L, 0f, this)
        handler.post(tick)
        voice // loading a voice takes seconds, so not at the first camera
        thread {
            // Without the data the launcher still works, with a sign the user sets by hand
            runCatching {
                val shipped = assets.open("cameras.csv").bufferedReader().readLines()
                handler.post { Car.loadCameras(shipped) }
                val began = SystemClock.elapsedRealtime()
                limits = LimitFinder(Roads(assets.open("roads.bin").use { it.readBytes() }))
                Log.i("CarHome", "road data ready in ${SystemClock.elapsedRealtime() - began} ms")
            }.onFailure { Log.e("CarHome", "road data", it) }
        }
    }

    /** On seeing a camera, when it is one kilometre away and right before it, and once on joining a road full of cameras. */
    private fun warn(ahead: CameraAhead?, onWatchedRoad: Boolean) {
        val joined = onWatchedRoad && !wasWatched
        wasWatched = onWatchedRoad
        val fresh = ahead != null && ahead.camera.id != warned
        if (fresh) {
            warned = ahead.camera.id
            warnedStage = null
            wasNear = false
        }
        val stage = ahead?.let { cameraStage(it.metres) }
        val close = stage == CameraStage.CLOSE && warnedStage != CameraStage.CLOSE
        if (stage != null) warnedStage = stage
        val near = ahead != null && !wasNear && ahead.metres < 250
        if (near) wasNear = true
        if (fresh || close || near) say(ahead, false) else if (joined) say(null, true)
    }

    private fun say(ahead: CameraAhead?, road: Boolean) {
        val config = Car.config.value
        if (!config.cameraSound) return
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_MUSIC, ToneGenerator.MAX_VOLUME)
            tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 700)
            handler.postDelayed({ tone.release() }, 900)
        }
        if (!config.cameraVoice) return
        val limit = ahead?.camera?.limit
        val text = if (road) "ถนนนี้มีกล้องหลายจุด" else if (ahead == null) return
        else "${ahead.kind} อีก ${spokenDistance(ahead.metres)}" + if (limit != null) " จำกัด $limit" else ""
        handler.postDelayed({ voice.say(text) }, 750)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onLocationChanged(l: Location) {
        val now = l.elapsedRealtimeNanos / 1_000_000
        lastFixAt = SystemClock.elapsedRealtime()
        tracker.onFix(
            Fix(
                now, if (l.hasSpeed()) l.speed.toDouble() else 0.0, l.latitude, l.longitude,
                l.altitude.takeIf { l.hasAltitude() }, l.bearing.takeIf { l.hasBearing() }, l.accuracy,
            ),
        )
        Car.addDistance(tracker.lastStepM)
        if (tracker.speedKmh > 0) stillSince = 0 else if (stillSince == 0L) stillSince = now
        val heading = tracker.bearing
        val camera = watch.onFix(Car.cameras.value, l.latitude, l.longitude, heading?.toDouble(), tracker.speedKmh)
        val map = limits?.onFix(l.latitude, l.longitude, heading, tracker.speedKmh)
        val own = heading?.let { signHere(Car.signs, l.latitude, l.longitude, it.toDouble(), map?.kmh) }
        val roadLimit = if (own != null) Limit(own.kmh, watched = map?.watched == true, mine = true) else map
        if (SystemClock.elapsedRealtime() > demoUntil) warn(camera, roadLimit?.watched == true)
        val shownCamera = if (SystemClock.elapsedRealtime() > demoUntil) camera else Car.drive.value.camera
        Car.drive.value = Drive(
            gps = true, speedKmh = tracker.speedKmh, accel = tracker.accel, altitude = tracker.altitude,
            bearing = tracker.bearing, accuracyM = l.accuracy.takeIf { l.hasAccuracy() },
            lat = l.latitude, lon = l.longitude,
            stillMs = if (stillSince == 0L) 0 else now - stillSince, trip = tracker.trip,
            roadLimit = roadLimit, camera = shownCamera, mapLimit = map?.kmh, lanes = limits?.lanes,
        )
    }

    // Older Android versions crash without these overrides
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}
    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

    private fun newTrip() {
        tracker.reset()
        Car.drive.update { it.copy(trip = tracker.trip) }
        Car.save(tracker.trip)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        getSystemService(LocationManager::class.java).removeUpdates(this)
        Car.save(tracker.trip)
        running = null
        voice.close()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("drive", "บันทึกทริป", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, HomeActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "drive").setSmallIcon(R.drawable.ic_gauge)
            .setContentTitle("กำลังบันทึกทริป").setContentIntent(open).setOngoing(true).build()
    }

    companion object {
        private var running: DriveService? = null

        fun hasLocation(c: Context) =
            c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

        fun start(c: Context) {
            if (running == null && hasLocation(c)) c.startForegroundService(Intent(c, DriveService::class.java))
        }

        fun newTrip() = running?.newTrip()

        /** Plays a whole warning for a camera that is not there. False while the service cannot run. */
        fun demo(): Boolean = running?.run {
            demoUntil = SystemClock.elapsedRealtime() + 15_000
            // One of each stage, as if the car came closer
            for ((n, far) in listOf(4900.0, 2800.0, 900.0).withIndex()) handler.postDelayed({
                val fake = CameraAhead(Camera(0.0, 0.0, limit = 90), far)
                Car.drive.update { it.copy(camera = fake) }
                if (n != 1) say(fake, false)
            }, n * 5000L)
        } != null
    }
}
