package app.carhome

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

/** The pictures go from this many degrees to the left to as many to the right, one for each degree. */
private const val TURN_MOST = 12

/** How far the car stands turned on a road that bends by [bend], in degrees to the right: seen already in a wide curve, never too much in a tight one. */
fun carTurn(bend: Float) = if (abs(bend) < 0.0003f) 0f else 11 * tanh(bend * 150)

/** The car and the light below it from every side it is shown from, rendered by design/car/car.py. Read once and kept. */
object Turned {
    var ready by mutableStateOf(false)
        private set
    private var cars = emptyList<ImageBitmap>()
    private var glows = emptyList<ImageBitmap>()

    suspend fun load(c: Context) {
        if (ready) return
        val (a, b) = withContext(Dispatchers.IO) {
            // In the memory of the graphics chip only, not a second time in the app's own
            val how = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.HARDWARE; inScaled = false }
            fun all(name: String) = (0..2 * TURN_MOST).mapNotNull { n ->
                val id = c.resources.getIdentifier("%s_turn_%02d".format(name, n), "drawable", c.packageName)
                if (id == 0) null else BitmapFactory.decodeResource(c.resources, id, how)?.asImageBitmap()
            }
            all("car") to all("glow")
        }
        if (a.size != 2 * TURN_MOST + 1 || b.size != a.size) return
        cars = a
        glows = b
        ready = true
    }

    // Where the pictures were cut out of the whole one, as shares of its width
    private val carPart = Rect(366 / 1200f, 312 / 1200f, 834 / 1200f, 642 / 1200f)
    private val glowPart = Rect(144 / 640f, 216 / 640f, 496 / 640f, 398 / 640f)

    /** The whole picture would lie at [at] and be [wide] pixels wide. */
    fun DrawScope.drawCarTurned(degrees: Float, at: Offset, wide: Float) = both(cars, carPart, degrees, at, wide, 1f, null)
    fun DrawScope.drawGlowTurned(degrees: Float, at: Offset, wide: Float, alpha: Float, tint: ColorFilter) = both(glows, glowPart, degrees, at, wide, alpha, tint)

    /** The next picture lies over the last one, more of it the nearer the car is to it, so that it turns without steps. */
    private fun DrawScope.both(from: List<ImageBitmap>, part: Rect, degrees: Float, at: Offset, wide: Float, alpha: Float, tint: ColorFilter?) {
        val n = (degrees + TURN_MOST).coerceIn(0f, 2f * TURN_MOST)
        val first = n.toInt().coerceAtMost(2 * TURN_MOST - 1)
        val place = IntOffset((at.x + part.left * wide).roundToInt(), (at.y + part.top * wide).roundToInt())
        val size = IntSize((part.width * wide).roundToInt(), (part.height * wide).roundToInt())
        fun draw(i: Int, a: Float) { if (a > 0.01f) drawImage(from[i], dstOffset = place, dstSize = size, alpha = a, colorFilter = tint) }
        val next = n - first
        if (tint == null) {
            draw(first, if (next > 0.99f) 0f else 1f)
            draw(first + 1, next)
        } else {
            draw(first, alpha * (1 - next))
            draw(first + 1, alpha * next)
        }
    }
}

/** Metres from the camera to the back of the car, and from the middle of the car to its back. */
private const val TO_BACK = 6f
private const val HALF_CAR = 1.95f

/** Where a spot on the back of the car, given as seen from straight behind, is once the car stands turned. Both from the middle of its picture, which is [wide] wide. */
fun onTurned(spot: Offset, degrees: Float, wide: Float): Offset {
    val a = Math.toRadians(degrees.toDouble())
    val s = sin(a).toFloat()
    val c = cos(a).toFloat()
    val side = spot.x * TO_BACK / wide
    val nearer = HALF_CAR * c + side * s - HALF_CAR
    val away = TO_BACK - nearer * cos(Math.toRadians(BEHIND_UP)).toFloat()
    return Offset((side * c - HALF_CAR * s) / away * wide, (spot.y * TO_BACK / wide + nearer * sin(Math.toRadians(BEHIND_UP)).toFloat()) / away * wide)
}

/** How a level line on the back of the car slants once it stands turned, in degrees. */
fun slant(degrees: Float, wide: Float): Float {
    val l = onTurned(Offset(-20f, 67f), degrees, wide)
    val r = onTurned(Offset(20f, 67f), degrees, wide)
    return Math.toDegrees(atan2(r.y - l.y, r.x - l.x).toDouble()).toFloat()
}
