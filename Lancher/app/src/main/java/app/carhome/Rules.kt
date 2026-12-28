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
enum class CameraStage(val withinM: Double) { CLOSE(1000.0), NEAR(3000.0), FAR(5000.0) }

fun cameraStage(metres: Double): CameraStage? = CameraStage.entries.find { metres <= it.withinM }

/** True while the sun is above the horizon at the given place. */
fun isDaylight(lat: Double, lon: Double, utcMs: Long): Boolean {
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
    return Math.toDegrees(elevation) > -0.833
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
