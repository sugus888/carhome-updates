package app.carhome

import android.os.SystemClock
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * GPS speaks once a second. A spring keeps its own speed when the target moves, so hands and numbers
 * never stop between two readings as they do with a fixed duration.
 */
val Glide: AnimationSpec<Float> = spring(dampingRatio = 1f, stiffness = 14f)

/** How far the spring trails behind a steadily moving target, in seconds. */
const val GLIDE_LAG_S = 0.5

/** Where the speed is heading: half a second ahead, to make up for the lag of [Glide]. */
fun speedTarget(drive: Drive): Float =
    if (!drive.gps || drive.speedKmh <= 0) 0f else (drive.speedKmh + drive.accel * 3.6 * GLIDE_LAG_S).coerceAtLeast(0.0).toFloat()

/** The speed for hands and numbers, moving on every frame. Read it as late as possible: each reader redraws at 60 a second. */
@Composable
fun smoothSpeed(drive: Drive): State<Float> {
    val glide = animateFloatAsState(speedTarget(drive), Glide, label = "speed")
    return remember { derivedStateOf { Intro.speed(glide.value) } }
}

/** The speed as a large number that counts through every value. */
@Composable
fun SpeedNumber(speed: State<Float>, gps: Boolean, size: Int, weight: Int) {
    val shown by remember { derivedStateOf { speed.value.roundToInt() } }
    Big(if (gps || Intro.playing) "$shown" else "–", size, weight)
}

/** Braking to the left in red, speeding up to the right. Full at 4 m/s², which is already hard for a passenger. */
@Composable
fun AccelStrip(drive: Drive, tone: Color, modifier: Modifier) {
    val at = animateFloatAsState((drive.accel / 4).coerceIn(-1.0, 1.0).toFloat(), Glide, label = "accel")
    val track = colors.ink.copy(alpha = 0.22f)
    val ink = colors.ink
    Canvas(modifier) { accelBar(at.value, Offset.Zero, size, track, tone, ink) }
}

fun androidx.compose.ui.graphics.drawscope.DrawScope.accelBar(at: Float, from: Offset, box: Size, track: Color, tone: Color, ink: Color) {
    val round = CornerRadius(box.height / 2)
    val middle = from.x + box.width / 2
    drawRoundRect(track, from, box, round)
    val reach = box.width / 2 * at
    if (abs(at) > 0.01f) drawRoundRect(if (at < 0) SignRed else tone, Offset(middle + minOf(reach, 0f), from.y), Size(abs(reach), box.height), round)
    drawLine(ink, Offset(middle, from.y - box.height * 0.35f), Offset(middle, from.y + box.height * 1.35f), box.height * 0.28f, StrokeCap.Round)
}

/** The show when the car is switched on: the lights come up on the dark car, then the hands sweep the dials. */
object Intro {
    private const val LENGTH_MS = 4200
    private const val AWAY_MS = 10 * 60_000L

    /** From 0 to 1; at 1 it is over. */
    private var at by mutableFloatStateOf(0f)
    private var awaySince = 0L

    val playing get() = at < 1f

    fun leave() { awaySince = SystemClock.elapsedRealtime() }

    /** A box that slept with the ignition off never starts the app again, so a long absence counts as a start. */
    fun arrive() { if (awaySince > 0 && SystemClock.elapsedRealtime() - awaySince > AWAY_MS) at = 0f }

    fun skip() { at = 1f }

    suspend fun play() {
        // A cold start blocks some frames for a second; count at most 50 ms for each, so that no part of the show is lost
        var last = withFrameNanos { it }
        while (at < 1f) withFrameNanos {
            if (at < 1f) at = (at + ((it - last) / 1e6f).coerceAtMost(50f) / LENGTH_MS).coerceAtMost(1f)
            last = it
        }
    }

    /** 0 before [from], 1 after [to], easing in between. */
    fun ramp(from: Float, to: Float): Float = ((at - from) / (to - from)).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    /** Up to the end of the dial and down to the real speed. */
    fun speed(real: Float): Float = when {
        at >= 1f -> real
        at < 0.68f -> 170 * ramp(0.42f, 0.66f)
        else -> 170 + (real - 170) * ramp(0.68f, 0.95f)
    }
}

/** Everything of [Intro] that lies over the first page. A touch ends it. */
@Composable
fun BoxScope.IntroCover() {
    if (!Intro.playing) return
    LaunchedEffect(Unit) { Intro.play() }
    Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { Intro.skip() }) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1 - Intro.ramp(0.3f, 0.5f) }.background(Color.Black)) {
            // Once the page is behind it, this car lies exactly on the one below
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = Intro.ramp(0.08f, 0.3f) }) { CarBehind(glow = 0.9f) }
            Canvas(Modifier.fillMaxSize()) {
                tailLights(Intro.ramp(0.01f, 0.07f) * (if (Intro.ramp(0.07f, 0.09f) in 0.01f..0.99f) 0.3f else 1f))
                // A thin light that opens from the middle, like the light bar of the car
                val open = Intro.ramp(0.1f, 0.34f)
                val y = size.height * 0.2f + 58 * density
                val half = size.width * 0.32f * open
                if (open > 0) drawLine(
                    Brush.horizontalGradient(listOf(Color.Transparent, Color.White, Color.Transparent), center.x - half, center.x + half),
                    Offset(center.x - half, y), Offset(center.x + half, y), 2 * density,
                )
            }
            Column(
                Modifier.align(Alignment.TopCenter).fillMaxHeight(0.2f).graphicsLayer { alpha = Intro.ramp(0.12f, 0.28f) },
                Arrangement.Bottom, Alignment.CenterHorizontally,
            ) { CompositionLocalProvider(LocalPalette provides colors.copy(ink = Color.White)) { Wide("CITY  TURBO  RS", 44) } }
        }
    }
}
