package app.carhome

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

/** How the speed compares with the limit; drives the colour of every speed display. */
enum class Pace { OK, NEAR, AT, OVER }

/** Yellow from 10 km/h below the limit, red on it, and [Pace.OVER] (flashing) from 3 km/h above. */
fun pace(speedKmh: Double, limitKmh: Int?): Pace = when {
    limitKmh == null || speedKmh < limitKmh - 10 -> Pace.OK
    speedKmh < limitKmh -> Pace.NEAR
    speedKmh < limitKmh + 3 -> Pace.AT
    else -> Pace.OVER
}

/** How close a camera or checkpoint ahead is; each step is more urgent on the screen. */
enum class CameraStage(val withinM: Double) { CLOSE(300.0), NEAR(1000.0), FAR(3000.0) }

fun cameraStage(metres: Double): CameraStage? = CameraStage.entries.find { metres <= it.withinM }

/**
 * Decides when to speak up about the speed: soon after going over the limit and then now and again, more often
 * with a camera close ahead. Nothing is said about a limit that is only a guess.
 */
class SpeedWatch {
    private var over = 0
    private var last = Long.MIN_VALUE / 2

    fun onFix(speedKmh: Double, limit: Limit?, cameraClose: Boolean, nowMs: Long): Boolean {
        if (limit == null || limit.estimated && !cameraClose || pace(speedKmh, limit.kmh) != Pace.OVER) {
            over = 0
            return false
        }
        // A single fix above it is an overtaking car or a jump of the GPS
        if (++over < 3 || nowMs - last < if (cameraClose) CAMERA_AGAIN_MS else AGAIN_MS) return false
        last = nowMs
        return true
    }

    private companion object {
        const val CAMERA_AGAIN_MS = 8_000L
        const val AGAIN_MS = 45_000L
    }
}

/** Where the bar is full, in m/s²: a car brakes harder than it speeds up, so each side has a scale of its own. */
private const val ACC_FULL = 1.5
private const val DCC_FULL = 2.0

/** How far the bar reaches for [accel] in m/s²: from -1, braking, to 1, speeding up. */
fun accelShare(accel: Double): Float = (accel / if (accel < 0) DCC_FULL else ACC_FULL).coerceIn(-1.0, 1.0).toFloat()

/** A lower limit that begins [metres] further on. */
data class LimitAhead(val kmh: Int, val metres: Int)

/** True while the sun is above the horizon at the given place. */
fun isDaylight(lat: Double, lon: Double, utcMs: Long): Boolean = sunHeight(lat, lon, utcMs) > -0.833

/** Degrees of the sun above the horizon, negative below it. */
fun sunHeight(lat: Double, lon: Double, utcMs: Long): Double {
    val days = utcMs / 86_400_000.0 - 10_957.5 // days since J2000
    val meanLon = Math.toRadians(280.460 + 0.9856474 * days)
    val anomaly = Math.toRadians(357.528 + 0.9856003 * days)
    val eclipticLon = meanLon + Math.toRadians(1.915 * sin(anomaly) + 0.020 * sin(2 * anomaly))
    val tilt = Math.toRadians(23.439 - 0.0000004 * days)
    val declination = asin(sin(tilt) * sin(eclipticLon))
    val rightAscension = kotlin.math.atan2(cos(tilt) * sin(eclipticLon), cos(eclipticLon))
    val sidereal = Math.toRadians((18.697374558 + 24.06570982441908 * days) * 15 + lon)
    val hourAngle = sidereal - rightAscension
    val phi = Math.toRadians(lat)
    val elevation = asin(sin(phi) * sin(declination) + cos(phi) * cos(declination) * cos(hourAngle))
    return Math.toDegrees(elevation)
}

/** Fuel economy from two full-tank refuels, or null when the numbers make no sense yet. */
fun kmPerLitre(distanceKm: Double, litres: Double): Double? =
    if (litres <= 0 || distanceKm < 1) null else distanceKm / litres

/** Fuel economy read from the fuel gauge, with [level] of the tank left since it was last full. */
fun kmPerLitreFromGauge(distanceKm: Double, tankLitres: Int, level: Double): Double? =
    kmPerLitre(distanceKm, tankLitres * (1 - level))

/** Litres left since the last full tank, or null while the economy is unknown. */
fun litresLeft(tankLitres: Int, sinceFullKm: Double, kmPerLitre: Double?): Double? =
    kmPerLitre?.let { (tankLitres - sinceFullKm / it).coerceAtLeast(0.0) }

/** The bend to draw: that of the [map] ahead, unless the car itself is [turning] tighter, as at a junction where the map goes straight on. */
fun bendShown(map: Float, turning: Float) = if (map == 0f || kotlin.math.abs(turning) > maxOf(0.006f, kotlin.math.abs(map))) turning else map
