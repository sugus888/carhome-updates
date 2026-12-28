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
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.update
import kotlin.concurrent.thread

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
    private var warnM = 0.0

    private val tick = object : Runnable {
        override fun run() {
            if (SystemClock.elapsedRealtime() - lastFixAt > 5000) Car.drive.update { it.copy(gps = false, accel = 0.0) }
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

    /** Two short beeps, once per camera and once on joining a road full of cameras. */
    private fun warn(ahead: CameraAhead?, onWatchedRoad: Boolean) {
        val joined = onWatchedRoad && !wasWatched
        wasWatched = onWatchedRoad
        val fresh = ahead != null && ahead.camera.id != warned
        if (fresh) warned = ahead.camera.id
        if (!fresh && !joined) return
        if (!Car.config.value.cameraSound) return
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 80)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 400)
            handler.postDelayed({ tone.release() }, 600)
        }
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
        // Braking shortens the warning distance; keep the longer one so a warning on screen does not vanish
        warnM = maxOf(cameraWarnM(tracker.speedKmh), if (Car.drive.value.camera != null) warnM else 0.0)
        val camera = if (heading == null || tracker.speedKmh < 8) Car.drive.value.camera?.takeIf { tracker.speedKmh < 8 }
        else cameraAhead(Car.cameras.value, l.latitude, l.longitude, heading.toDouble(), warnM)
        val roadLimit = limits?.onFix(l.latitude, l.longitude, heading, tracker.speedKmh)
        warn(camera, roadLimit?.watched == true)
        Car.drive.value = Drive(
            gps = true, speedKmh = tracker.speedKmh, accel = tracker.accel, altitude = tracker.altitude,
            bearing = tracker.bearing, accuracyM = l.accuracy.takeIf { l.hasAccuracy() },
            lat = l.latitude, lon = l.longitude,
            stillMs = if (stillSince == 0L) 0 else now - stillSince, trip = tracker.trip,
            roadLimit = roadLimit, camera = camera,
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
    }
}
