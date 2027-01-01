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
    private var lastLink: LinkState? = null
    @Volatile private var limits: LimitFinder? = null
    private var warned: String? = null
    private var wasWatched = false
    private val watch = CameraWatch()
    private var warnedStage: CameraStage? = null
    private val speedWatch = SpeedWatch()
    private var saidLower: Int? = null
    private var lowerAt = 0L
    private var yaw = 0f
    private var lastHeading: Pair<Long, Float>? = null
    private var wasNear = false
    private var demoUntil = 0L
    private var ends = TripEnds()
    private var placedAt = 0L
    private var top = 0.0
    private var tickAt = SystemClock.elapsedRealtime()
    private var signShown = false
    private var wifiTold = false

    private val tick = object : Runnable {
        override fun run() {
            if (SystemClock.elapsedRealtime() - lastFixAt > 5000) Car.drive.update { it.copy(gps = false, accel = 0.0, sideG = 0f) }
            if (demoUntil in 1..SystemClock.elapsedRealtime()) {
                demoUntil = 0
                Car.drive.update { it.copy(camera = null) }
            }
            // The box only slept while the car was off: a new start all the same
            val now = SystemClock.elapsedRealtime()
            if (now - tickAt > SLEPT_MS) newTop()
            tickAt = now
            if (++ticks % 15 == 0) Car.save(tracker.trip, ends)
            petSign(now)
            val link = Launch.receiver?.state?.value
            if (link != lastLink) Diary.add("link $lastLink -> $link")
            lastLink = link
            if (link != LinkState.CONNECTED) wifiTold = false
            else if (!wifiTold && ticks % 10 == 0) rivalWifi(this@DriveService)?.let {
                wifiTold = true
                Diary.add("the box is on another wifi during the session")
                android.widget.Toast.makeText(this@DriveService, "กล่องต่อ Wi-Fi $it อยู่ด้วย เพลงอาจกระตุก ตัดได้ที่หน้าเชื่อมต่อมือถือ", android.widget.Toast.LENGTH_LONG).show()
            }
            if (ticks % 60 == 1) {
                Diary.health(this@DriveService, link)
                Ways.note()
            }
            // The first time soon after the start, before the phone's map comes up
            if (ticks % 5 == 2) Report.send(this@DriveService, link)
            handler.postDelayed(this, 1000)
        }
    }

    @SuppressLint("MissingPermission")
    override fun onCreate() {
        super.onCreate()
        running = this
        tracker = TripTracker(Car.loadTrip())
        ends = Car.loadEnds()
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

    /** On seeing a camera, when it is one kilometre and when it is 300 metres away, and once on joining a road with cameras in unknown spots. */
    private fun warn(ahead: CameraAhead?, onWatchedRoad: Boolean) {
        val joined = onWatchedRoad && !wasWatched
        wasWatched = onWatchedRoad
        val fresh = ahead != null && ahead.camera.id != warned
        val passed = ahead == null && wasNear
        if (passed) wasNear = false
        if (fresh) {
            warned = ahead.camera.id
            warnedStage = null
            wasNear = false
        }
        val stage = ahead?.let { cameraStage(it.metres) }
        val nearer = stage != null && stage != warnedStage
        if (stage != null) warnedStage = stage
        val close = nearer && stage == CameraStage.CLOSE
        if (close) wasNear = true
        if (!Car.config.value.cameraSound) return
        if (close) Beep.CLOSE.play() else if (nearer || joined) Beep.AHEAD.play() else if (passed) Beep.PASSED.play()
    }

    /** Too fast, or soon to be: heard at most once per stretch, and more often right before a camera. */
    private fun warnSpeed(limit: Limit?, ahead: CameraAhead?, lower: LimitAhead?) {
        if (!Car.config.value.speedSound) return
        val now = SystemClock.elapsedRealtime()
        val close = ahead != null && ahead.metres < CameraStage.NEAR.withinM
        val rule = if (close && ahead!!.camera.limit != null) Limit(ahead.camera.limit!!) else limit
        if (speedWatch.onFix(tracker.speedKmh, rule, close, now)) {
            Beep.TOO_FAST.play()
        } else if (lower != null && (lower.kmh != saidLower || now - lowerAt > 60_000)) {
            saidLower = lower.kmh
            lowerAt = now
            Beep.LOWER_LIMIT.play()
        }
    }

    /** How fast the car turns, in radians a second, from one heading to the next. */
    private fun turning(now: Long, heading: Float?): Float {
        val was = lastHeading
        lastHeading = heading?.let { now to it }
        if (was == null || heading == null || now - was.first !in 1L..3000L || tracker.speedKmh < 8) yaw = 0f
        else {
            val fresh = Math.toRadians(shortTurn(was.second, heading).toDouble()).toFloat() / ((now - was.first) / 1000f)
            // No tyre holds more than this: the position jumped, the car did not turn
            if (kotlin.math.abs(fresh * tracker.speedKmh / 3.6) < 9) yaw += (fresh - yaw) * 0.6f
        }
        return yaw
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onLocationChanged(l: Location) {
        val now = l.elapsedRealtimeNanos / 1_000_000
        lastFixAt = SystemClock.elapsedRealtime()
        if (isNewTrip(ends.end, l.time)) newTrip()
        ends = ends.copy(start = if (ends.start == 0L) l.time else ends.start, end = l.time)
        place(l)
        tracker.onFix(
            Fix(
                now, if (l.hasSpeed()) l.speed.toDouble() else 0.0, l.latitude, l.longitude,
                l.altitude.takeIf { l.hasAltitude() }, l.bearing.takeIf { l.hasBearing() }, l.accuracy,
            ),
        )
        Car.addDistance(tracker.lastStepM)
        top = maxOf(top, tracker.speedKmh)
        if (tracker.speedKmh > 0) stillSince = 0 else if (stillSince == 0L) stillSince = now
        val heading = tracker.bearing
        val map = limits?.onFix(l.latitude, l.longitude, heading, tracker.speedKmh)
        val camera = watch.onFix(Car.cameras.value, l.latitude, l.longitude, heading?.toDouble(), tracker.speedKmh, map?.watched)
        val own = heading?.let { signHere(Car.signs, l.latitude, l.longitude, it.toDouble(), map?.kmh) }
        val roadLimit = if (own != null) Limit(own.kmh, watched = map?.watched == true, mine = true) else map
        val ahead = limits?.ahead
        // The driver's own sign may be newer than what the map says further on
        val lower = ahead?.lower?.takeIf { own == null && roadLimit != null && it.kmh < roadLimit.kmh }
        if (SystemClock.elapsedRealtime() > demoUntil) {
            // Said only where no list tells the spots, like on the M81
            warn(camera, roadLimit?.watched == true && Car.cameras.value.none { it.motorway == true && metres(l.latitude, l.longitude, it.lat, it.lon) < 100_000 })
            warnSpeed(limitNow(Car.config.value, Car.drive.value.copy(roadLimit = roadLimit)), camera, lower)
        }
        val speed = (tracker.speedKmh / 3.6).toFloat()
        val yaw = turning(now, heading)
        val shownCamera = if (SystemClock.elapsedRealtime() > demoUntil) camera else Car.drive.value.camera
        Car.drive.value = Drive(
            gps = true, speedKmh = tracker.speedKmh, accel = tracker.accel, altitude = tracker.altitude,
            bearing = tracker.bearing, accuracyM = l.accuracy.takeIf { l.hasAccuracy() },
            lat = l.latitude, lon = l.longitude,
            stillMs = if (stillSince == 0L) 0 else now - stillSince, trip = tracker.trip, topKmh = top,
            roadLimit = roadLimit, camera = shownCamera, mapLimit = map?.kmh, lanes = limits?.lanes,
            bend = if (speed < 2) 0f else bendShown(ahead?.bend ?: 0f, yaw / speed), sideG = speed * yaw / 9.81f, lower = lower,
        )
        Guide.onFix(Car.drive.value)
    }

    // Older Android versions crash without these overrides
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}
    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

    private fun newTrip() {
        TripLog.add(this, tracker.trip, ends)
        ends = TripEnds()
        placedAt = 0
        tracker.reset()
        Car.drive.update { it.copy(trip = tracker.trip) }
        Car.save(tracker.trip, ends)
    }

    private fun newTop() {
        top = 0.0
        Car.drive.update { it.copy(topKmh = 0.0) }
    }

    /** Which provinces the trip leads from and to; looked up now and then, off this thread. */
    private fun place(l: Location) {
        val now = SystemClock.elapsedRealtime()
        if (placedAt != 0L && now - placedAt < 60_000) return
        placedAt = now
        val start = ends.start
        thread {
            val iso = kotlinx.coroutines.runBlocking { runCatching { ProvinceArt.provinceAt(l.latitude, l.longitude) }.getOrNull() } ?: return@thread
            handler.post { if (ends.start == start) ends = ends.copy(from = ends.from ?: iso, to = iso) }
        }
    }

    /** Puts up the sign for the pet by itself, once per stop, when nobody has driven or touched the screen for as long as the user chose. */
    private fun petSign(now: Long) {
        if (stillSince == 0L) {
            signShown = false
            return
        }
        val pet = Car.config.value.pet
        if (signShown || !petSignDue(pet, now - stillSince, now - Launch.touchedAt) || Launch.signUp || Launch.watching) return
        signShown = true
        Launch.petSince = stillSince
        Diary.add("pet sign by itself")
        Launch.page(this, Page.PET)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        getSystemService(LocationManager::class.java).removeUpdates(this)
        Car.save(tracker.trip, ends)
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

        /** The app was opened anew. */
        fun newTop() = running?.newTop()

        private const val SLEPT_MS = 60_000L

        /** Plays a whole warning for a camera that is not there. False while the service cannot run. */
        fun demo(): Boolean = running?.run {
            demoUntil = SystemClock.elapsedRealtime() + 15_000
            // One of each stage, as if the car came closer
            for ((n, far) in listOf(2900.0, 900.0, 250.0).withIndex()) handler.postDelayed({
                val fake = CameraAhead(Camera(0.0, 0.0, limit = 90), far)
                Car.drive.update { it.copy(camera = fake) }
                (if (n < 2) Beep.AHEAD else Beep.CLOSE).play()
            }, n * 5000L)
        } != null
    }
}
