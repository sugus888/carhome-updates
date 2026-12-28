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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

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

fun DrawScope.accelBar(at: Float, from: Offset, box: Size, track: Color, tone: Color, ink: Color) {
    val round = CornerRadius(box.height / 2)
    val middle = from.x + box.width / 2
    drawRoundRect(track, from, box, round)
    val reach = box.width / 2 * at
    if (abs(at) > 0.01f) drawRoundRect(if (at < 0) SignRed else tone, Offset(middle + minOf(reach, 0f), from.y), Size(abs(reach), box.height), round)
    drawLine(ink, Offset(middle, from.y - box.height * 0.35f), Offset(middle, from.y + box.height * 1.35f), box.height * 0.28f, StrokeCap.Round)
}

/** The show when the car is switched on: it races past with fire from the exhaust, then the hands sweep the dials. */
object Intro {
    private const val LENGTH_MS = 4600
    private const val AWAY_MS = 10 * 60_000L

    /** From 0 to 1; at 1 it is over. */
    private var at by mutableFloatStateOf(0f)
    private var awaySince = 0L

    /** Only while the first page draws it: the strip beside the map must never wait for a show that nobody runs. */
    private var showing by mutableStateOf(false)

    val over get() = at >= 1f
    val playing get() = showing && !over

    fun show() { showing = true }

    /** Also when the phone's map cuts it short. */
    fun end() {
        showing = false
        at = 1f
    }

    fun leave() {
        awaySince = SystemClock.elapsedRealtime()
        end()
    }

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

    /** Milliseconds since the start. */
    val ms get() = at * LENGTH_MS

    /** 0 before [from], 1 after [to], easing in between. */
    fun ramp(from: Float, to: Float): Float = ((at - from) / (to - from)).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    /** Up to the end of the dial and down to the real speed. */
    fun speed(real: Float): Float = when {
        !playing -> real
        at < 0.68f -> 170 * ramp(0.42f, 0.66f)
        else -> 170 + (real - 170) * ramp(0.68f, 0.95f)
    }
}

/** Everything of [Intro] that lies over the first page. A touch ends it. */
@Composable
fun BoxScope.IntroCover() {
    if (Intro.over) return
    DisposableEffect(Unit) {
        Intro.show()
        onDispose { Intro.end() }
    }
    LaunchedEffect(Unit) { Intro.play() }
    Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { Intro.skip() }) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1 - Intro.ramp(0.42f, 0.54f) }.background(Color.Black)) {
            Column(
                Modifier.align(Alignment.TopCenter).fillMaxHeight(0.24f).graphicsLayer { alpha = Intro.ramp(0.12f, 0.24f) - Intro.ramp(0.38f, 0.44f) },
                Arrangement.Bottom, Alignment.CenterHorizontally,
            ) { CompositionLocalProvider(LocalPalette provides colors.copy(ink = Color.White)) { Wide("CITY  TURBO  RS", 44) } }
            val side = ImageBitmap.imageResource(R.drawable.car_side)
            val fire = ImageBitmap.imageResource(R.drawable.flame)
            Canvas(Modifier.fillMaxSize()) { race(side, fire, Intro.ms) }
        }
    }
}

// Places in the picture car_side, in its own pixels
private const val SIDE_WIDE = 900f
private const val SIDE_GROUND = 346f
private val Wheels = listOf(Offset(149f, 281f), Offset(726f, 281f))
private const val RIM_WIDE = 60f
private const val RIM_HIGH = 54.5f
private val Exhaust = Offset(34f, 284f)
private val TailLamp = Offset(30f, 152f)

private const val RACE_MS = 2050f

/** Where the middle of the car is, 0 at the left edge and 1 at the right: in fast, a moment in the middle, and away. */
fun raceAt(ms: Float): Float {
    val t = (ms / RACE_MS).coerceIn(0f, 1f) * 2 - 1
    return 0.5f + 0.16f * t + 0.84f * t * t * t
}

/** How hard the exhaust burns, 0 to 1: two bangs on the way in, then full fire as it leaves. */
fun fire(ms: Float): Float {
    fun bang(at: Float, length: Float) = if (ms < at) 0f else (1 - (ms - at) / length).coerceIn(0f, 1f)
    return maxOf(bang(420f, 260f), bang(760f, 240f) * 0.8f, ((ms - 1080) / 160).coerceIn(0f, 1f))
}

private fun DrawScope.race(car: ImageBitmap, fire: ImageBitmap, ms: Float) {
    val zoom = size.width * 0.62f / SIDE_WIDE
    val ground = size.height * 0.74f
    val x = size.width * (raceAt(ms) * 1.9f - 0.45f)
    val left = x - SIDE_WIDE / 2 * zoom
    val pace = (raceAt(ms + 8) - raceAt(ms - 8)) / 16 * RACE_MS
    fun spot(p: Offset) = Offset(left + p.x * zoom, ground + (p.y - SIDE_GROUND) * zoom)
    fun glow(color: Color, at: Offset, wide: Float, high: Float) = withTransform({ scale(1f, high / wide, at) }) {
        drawCircle(Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), at, wide), wide, at)
    }
    val burn = fire(ms) * (0.82f + 0.18f * sin(ms * 0.11f))

    // A black car shows only against light, so some comes along behind it
    glow(Color(0xFF5B6B86).copy(alpha = 0.75f), spot(Offset(450f, 150f)), 760 * zoom, 300 * zoom)
    drawRect(Brush.verticalGradient(listOf(Color(0xFF23272F), Color.Black), ground, size.height), Offset(0f, ground), Size(size.width, size.height - ground))
    // The faster, the longer the streaks beside the road
    for (n in 0 until 14) {
        val length = (60 + 37 * (n * 5 % 7)) * density * (0.4f + pace)
        val span = size.width + length
        val from = size.width - (ms * (1.5f + n % 4 * 0.5f) * density + n * 211 * density).mod(span)
        val y = if (n % 2 == 0) ground + (34 + n * 9) * density else ground - (330 + n * 9) * density
        drawLine(Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.28f * (ms / 300).coerceAtMost(1f)), Color.Transparent), from, from + length), Offset(from, y), Offset(from + length, y), 2 * density)
    }

    val lamp = spot(TailLamp)
    val trail = 620 * zoom * (0.25f + pace.coerceAtMost(2f))
    drawLine(Brush.horizontalGradient(listOf(Color.Transparent, Color(0xFFFF2A1E)), lamp.x - trail, lamp.x), Offset(lamp.x - trail, lamp.y), lamp, 9 * zoom)
    if (burn > 0) glow(NitroLight.copy(alpha = 0.45f * burn), spot(Offset(-60f, SIDE_GROUND)), 420 * zoom, 60 * zoom)
    glow(Color(0xFFFF2A1E).copy(alpha = 0.45f), spot(Offset(430f, SIDE_GROUND + 4)), 470 * zoom, 34 * zoom)

    // Behind the car, for the pipe sits under the bumper; the light it throws falls on everything around
    if (burn > 0.04f) glow(NitroLight.copy(alpha = 0.34f * burn), spot(Offset(-110f, Exhaust.y)), 330 * zoom, 190 * zoom)
    flame(fire, spot(Exhaust), 180f, 1.5f * zoom, 0.95f * zoom, burn, ms)

    withTransform({ translate(left, ground - SIDE_GROUND * zoom); scale(zoom, zoom, Offset.Zero) }) {
        // Copies behind it smear the car as a camera would
        for (n in 3 downTo 1) drawImage(car, Offset(-n * 16 * pace, 0f), alpha = 0.16f)
        drawImage(car)
        // As far as the car went, that far the wheels rolled
        val turned = Math.toDegrees((x / zoom / 66f).toDouble()).toFloat()
        for (hub in Wheels) {
            val rim = Path().apply { addOval(Rect(hub.x - RIM_WIDE, hub.y - RIM_HIGH, hub.x + RIM_WIDE, hub.y + RIM_HIGH)) }
            clipPath(rim) {
                for (n in 0..2) withTransform({
                    scale(1f, RIM_HIGH / RIM_WIDE, hub)
                    rotate(turned - n * 9f, hub)
                    scale(1f, RIM_WIDE / RIM_HIGH, hub)
                }) { drawImage(car, alpha = 1f / (n + 1)) }
            }
        }
    }
}

/** What the flame throws on the road and the car. */
val NitroLight = Color(0xFF5B6CFF)

private const val FLAME_WIDE = 384
private const val FLAME_HIGH = 160
private const val FLAMES = 24
private const val FLAMES_IN_ROW = 4

/**
 * Fire that leaves a pipe at [pipe], from the picture that tools/flame.py simulated. [turn] is its direction, 0 to the right
 * and 90 down; [long] and [wide] stretch it, 1 being one unit of the canvas for each pixel of the picture.
 */
fun DrawScope.flame(sheet: ImageBitmap, pipe: Offset, turn: Float, long: Float, wide: Float, burn: Float, ms: Float) {
    if (burn < 0.04f) return
    val frame = (ms / 33).toInt().mod(FLAMES)
    withTransform({
        rotate(turn, pipe)
        translate(pipe.x, pipe.y)
        // Little gas makes a short flame first and a thin one second
        scale(long * (0.25f + 0.75f * burn), wide * (0.55f + 0.45f * burn), Offset.Zero)
        translate(-3f, -FLAME_HIGH / 2f)
    }) {
        drawImage(
            sheet, IntOffset(frame % FLAMES_IN_ROW * FLAME_WIDE, frame / FLAMES_IN_ROW * FLAME_HIGH), IntSize(FLAME_WIDE, FLAME_HIGH),
            IntOffset.Zero, IntSize(FLAME_WIDE, FLAME_HIGH), alpha = (burn * 4).coerceAtMost(1f),
        )
    }
}
