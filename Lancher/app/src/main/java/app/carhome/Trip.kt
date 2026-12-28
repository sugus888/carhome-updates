package app.carhome

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.atan2

/** One GPS reading. [timeMs] must come from a clock that never jumps (elapsed realtime). */
data class Fix(
    val timeMs: Long,
    val speedMps: Double,
    val lat: Double,
    val lon: Double,
    val altitude: Double? = null,
    val bearing: Float? = null,
    val accuracyM: Float? = null,
)

/** A stretch of the trip timeline: driving, or stationary. */
data class Segment(val stopped: Boolean, val ms: Long)

data class Trip(
    val distanceM: Double = 0.0,
    val elapsedMs: Long = 0,
    val stoppedMs: Long = 0,
    val stops: Int = 0,
    val maxKmh: Double = 0.0,
    val hardAccels: Int = 0,
    val hardBrakes: Int = 0,
    val segments: List<Segment> = emptyList(),
) {
    val movingMs get() = elapsedMs - stoppedMs
    val averageKmh get() = if (movingMs < 1000) 0.0 else distanceM / movingMs * 3600
}

/** Turns a stream of fixes into live values and trip totals. Pure Kotlin, no Android types. */
class TripTracker(trip: Trip = Trip()) {
    var trip = trip
        private set
    var speedKmh = 0.0
        private set
    var accel = 0.0
        private set
    var altitude: Double? = null
        private set
    var bearing: Float? = null
        private set
    private var turnFrom: Fix? = null

    /** Distance added by the latest fix, for the monthly and fuel totals. */
    var lastStepM = 0.0
        private set

    private var last: Fix? = null
    private var stopRunMs = 0L
    private var hardArmed = true

    fun reset() {
        trip = Trip()
        stopRunMs = 0
    }

    fun onFix(fix: Fix) {
        lastStepM = 0.0
        val prev = last
        // GPS wanders by 1-2 km/h while parked, so treat a crawl as standing still
        val speed = if (fix.speedMps * 3.6 < STILL_KMH) 0.0 else fix.speedMps
        speedKmh = speed * 3.6
        fix.altitude?.let { a -> altitude = altitude?.let { it + (a - it) * 0.15 } ?: a }
        // Some GPS chips give no direction, or always exactly north; then the way travelled tells it
        val from = turnFrom
        if (from == null || metres(from.lat, from.lon, fix.lat, fix.lon) > 10) {
            if (from != null && speedKmh > 5 && (fix.bearing ?: 0f) == 0f) {
                bearing = Math.toDegrees(atan2((fix.lon - from.lon) * cos(Math.toRadians(fix.lat)), fix.lat - from.lat)).mod(360.0).toFloat()
            }
            turnFrom = fix
        }
        if (speedKmh > 5) fix.bearing?.takeIf { it != 0f }?.let { bearing = it }
        if (prev != null && fix.timeMs <= prev.timeMs) return
        last = fix.copy(speedMps = speed)
        if (prev == null) return

        val dt = fix.timeMs - prev.timeMs
        if (dt > MAX_GAP_MS) {
            accel = 0.0
            return
        }
        val step: Double
        if (dt <= SIGNAL_GAP_MS) {
            step = (prev.speedMps + speed) / 2 * dt / 1000
            updateAccel((speed - prev.speedMps) / (dt / 1000.0))
        } else {
            // Signal was lost, e.g. in a tunnel: fall back to the straight line between the points
            val line = metersBetween(prev, fix)
            step = if (line < 50 || line / (dt / 1000.0) > 70) 0.0 else line
            accel = 0.0
        }
        lastStepM = step
        val still = if (dt <= SIGNAL_GAP_MS) speed == 0.0 else step == 0.0
        trip = trip.copy(
            distanceM = trip.distanceM + step,
            elapsedMs = trip.elapsedMs + dt,
            maxKmh = max(trip.maxKmh, speedKmh),
        )
        if (still) addStill(dt) else {
            stopRunMs = 0
            trip = trip.copy(segments = trip.segments.plusTime(false, dt))
        }
    }

    /**
     * A stop only counts once it reaches [MIN_STOP_MS]; then the whole stop counts, from its first
     * second. Until that point the time is booked as driving, so it has to be moved over.
     */
    private fun addStill(dt: Long) {
        val before = stopRunMs
        stopRunMs += dt
        trip = when {
            stopRunMs < MIN_STOP_MS -> trip.copy(segments = trip.segments.plusTime(false, dt))
            before < MIN_STOP_MS -> trip.copy(
                stops = trip.stops + 1,
                stoppedMs = trip.stoppedMs + stopRunMs,
                segments = trip.segments.minusDriving(before).plusTime(true, stopRunMs),
            )
            else -> trip.copy(
                stoppedMs = trip.stoppedMs + dt,
                segments = trip.segments.plusTime(true, dt),
            )
        }
    }

    private fun updateAccel(raw: Double) {
        accel += (raw - accel) * 0.6
        if (abs(raw) < 1.5) hardArmed = true
        else if (hardArmed && raw >= HARD_ACCEL) {
            hardArmed = false
            trip = trip.copy(hardAccels = trip.hardAccels + 1)
        } else if (hardArmed && raw <= -HARD_BRAKE) {
            hardArmed = false
            trip = trip.copy(hardBrakes = trip.hardBrakes + 1)
        }
    }

    companion object {
        const val STILL_KMH = 2.0
        const val MIN_STOP_MS = 10_000L
        const val SIGNAL_GAP_MS = 5_000L
        const val MAX_GAP_MS = 10 * 60_000L
        const val HARD_ACCEL = 2.5
        const val HARD_BRAKE = 3.0
    }
}

private fun List<Segment>.plusTime(stopped: Boolean, ms: Long): List<Segment> {
    val tail = lastOrNull()
    return if (tail?.stopped == stopped) dropLast(1) + tail.copy(ms = tail.ms + ms)
    else this + Segment(stopped, ms)
}

private fun List<Segment>.minusDriving(ms: Long): List<Segment> {
    val tail = lastOrNull() ?: return this
    if (tail.stopped) return this
    return if (tail.ms <= ms) dropLast(1) else dropLast(1) + tail.copy(ms = tail.ms - ms)
}

private fun metersBetween(a: Fix, b: Fix): Double {
    val dLat = Math.toRadians(b.lat - a.lat)
    val dLon = Math.toRadians(b.lon - a.lon)
    val h = sin(dLat / 2).pow(2) +
        cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2).pow(2)
    return 2 * 6_371_000 * asin(sqrt(h))
}
