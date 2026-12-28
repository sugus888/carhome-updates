package app.carhome

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A speed limit. [estimated] means the usual limit for this type of road, not a mapped sign.
 * [watched] roads have cameras all along, in places nobody has listed.
 * [mine] was set by the user, for this road or for everywhere.
 */
data class Limit(val kmh: Int, val estimated: Boolean = false, val watched: Boolean = false, val mine: Boolean = false)

/** What the sign beside the road really says, noted by the user where the map said [was]. */
data class Sign(val lat: Double, val lon: Double, val heading: Int, val kmh: Int, val was: Int?) {
    fun toCsv() = "$lat,$lon,$heading,$kmh,${was ?: ""}"

    companion object {
        fun parse(line: String): Sign? {
            val p = line.split(',')
            if (p.size < 5) return null
            return Sign(p[0].toDoubleOrNull() ?: return null, p[1].toDoubleOrNull() ?: return null, p[2].toIntOrNull() ?: return null, p[3].toIntOrNull() ?: return null, p[4].toIntOrNull())
        }
    }
}

private const val SIGN_REACH_M = 3000.0

/** The user's own sign for this stretch: close by, the same way, and with the map still saying the same as when it was noted. */
fun signHere(signs: List<Sign>, lat: Double, lon: Double, heading: Double, map: Int?): Sign? =
    signs.filter { it.was == map && turn(it.heading.toDouble(), heading) < 45 && metres(lat, lon, it.lat, it.lon) < SIGN_REACH_M }
        .minByOrNull { metres(lat, lon, it.lat, it.lon) }

private const val METRES = 1.11195 // in 1e-5 degrees of latitude

private fun turn(a: Double, b: Double) = abs((a - b + 540).mod(360.0) - 180)

/** Finds the road under the car in roads.bin; tools/build_roads.py describes the format. */
class Roads(bytes: ByteArray) {
    private val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    private val cells = b.getInt(0)
    private val firstByte = 4 + cells * 8 + 4

    private fun key(i: Int) = b.getInt(4 + i * 8)
    private fun start(i: Int) = if (i < cells) b.getInt(8 + i * 8) else b.getInt(4 + cells * 8)

    /** The limit here, a [Limit] of 0 on a known road without one, or null when no road fits. */
    fun find(lat: Double, lon: Double, heading: Double): Limit? {
        val x = (lon * 1e5).roundToInt()
        val y = (lat * 1e5).roundToInt()
        val squeeze = cos(Math.toRadians(lat))
        var best: Limit? = null
        var bestScore = Double.MAX_VALUE
        // A segment is filed under its middle, up to 500 units from either end
        for (cy in Math.floorDiv(y - REACH - LAT0, CELL)..Math.floorDiv(y + REACH - LAT0, CELL))
            for (cx in Math.floorDiv(x - REACH - LON0, CELL)..Math.floorDiv(x + REACH - LON0, CELL)) {
                val i = cell(cy * 4096 + cx)
                if (i < 0) continue
                val px = x - (LON0 + cx * CELL + CELL / 2)
                val py = y - (LAT0 + cy * CELL + CELL / 2)
                for (s in start(i) until start(i + 1)) {
                    val at = firstByte + s * 10
                    val ax = (b.getShort(at) - px) * squeeze * METRES
                    val ay = (b.getShort(at + 2) - py) * METRES
                    val dx = (b.getShort(at + 4) - px) * squeeze * METRES - ax
                    val dy = (b.getShort(at + 6) - py) * METRES - ay
                    val length2 = dx * dx + dy * dy
                    val t = if (length2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / length2).coerceIn(0.0, 1.0)
                    val distance = hypot(ax + t * dx, ay + t * dy)
                    if (distance > MAX_OFF_M) continue
                    val flags = b.get(at + 9).toInt()
                    var angle = turn(Math.toDegrees(atan2(dx, dy)), heading)
                    if (flags and 1 == 0 && angle > 90) angle = 180 - angle
                    if (angle > 35) continue
                    val score = distance + angle * 0.4
                    if (score < bestScore) {
                        bestScore = score
                        best = Limit(b.get(at + 8).toInt(), flags and 2 != 0, flags and 4 != 0)
                    }
                }
            }
        return best
    }

    private fun cell(key: Int): Int {
        var low = 0
        var high = cells - 1
        while (low <= high) {
            val mid = (low + high) / 2
            val k = key(mid)
            if (k == key) return mid
            if (k < key) low = mid + 1 else high = mid - 1
        }
        return -1
    }

    private companion object {
        const val CELL = 2000
        const val LON0 = 9_700_000
        const val LAT0 = 500_000
        const val REACH = 540
        const val MAX_OFF_M = 30.0
    }
}

/** Smooths single wrong matches, so the sign does not flicker at junctions and bridges. */
class LimitFinder(private val roads: Roads) {
    private var shown: Limit? = null
    private var next: Limit? = null
    private var seen = 0

    fun onFix(lat: Double, lon: Double, heading: Float?, speedKmh: Double): Limit? {
        // The heading means nothing when crawling, so keep what is on the sign
        if (heading == null || speedKmh < 8) return shown
        val found = roads.find(lat, lon, heading.toDouble())
        if (found == next) seen++ else { next = found; seen = 1 }
        // Losing the road needs more proof than changing roads
        if (seen >= if (found == null) 8 else 2) shown = found?.takeIf { it.kmh > 0 }
        return shown
    }
}

/** [confirmed] is false for spots from old lists, where the camera may have moved. [mobile] is a usual checkpoint, not a fixed camera. */
data class Camera(
    val lat: Double, val lon: Double, val heading: Int? = null, val limit: Int? = null,
    val confirmed: Boolean = true, val mine: Boolean = false, val mobile: Boolean = false,
) {
    /** Survives data updates as long as the spot stays put. */
    val id get() = "%.4f,%.4f".format(java.util.Locale.ROOT, lat, lon)
    fun toCsv() = "$lat,$lon,${heading ?: ""},${limit ?: ""},${if (confirmed) 1 else 0},${if (mobile) "mobile" else "fixed"}"

    companion object {
        fun parse(line: String, mine: Boolean = false): Camera? {
            val p = line.split(',')
            if (p.size < 5) return null
            return Camera(p[0].toDoubleOrNull() ?: return null, p[1].toDoubleOrNull() ?: return null, p[2].toIntOrNull(), p[3].toIntOrNull(), p[4] == "1", mine, p.getOrNull(5) == "mobile")
        }
    }
}

/** Checkpoints are only known to within a few hundred metres, so warn about them earlier. */
private const val MOBILE_WARN_M = 1000.0

data class CameraAhead(val camera: Camera, val metres: Double)

fun metres(lat1: Double, lon1: Double, lat2: Double, lon2: Double) =
    hypot((lon2 - lon1) * cos(Math.toRadians(lat1)), lat2 - lat1) * METRES * 1e5

/** The closest camera in front of the car and on its road, within [withinM]. */
fun cameraAhead(cameras: List<Camera>, lat: Double, lon: Double, heading: Double, withinM: Double): CameraAhead? =
    cameras.mapNotNull { cam ->
        if (abs(cam.lat - lat) > 0.02 || abs(cam.lon - lon) > 0.02) return@mapNotNull null
        if (cam.heading != null && turn(cam.heading.toDouble(), heading) > 60) return@mapNotNull null
        val d = metres(lat, lon, cam.lat, cam.lon)
        val to = Math.toDegrees(atan2((cam.lon - lon) * cos(Math.toRadians(lat)), cam.lat - lat))
        val off = turn(to, heading)
        // Allow more sideways distance further out, because roads bend
        val sideways = d * sin(Math.toRadians(off))
        if (d > (if (cam.mobile) maxOf(withinM, MOBILE_WARN_M) else withinM) || off > 90 || sideways > 40 + d * 0.2) null else CameraAhead(cam, d)
    }.minByOrNull { it.metres }
