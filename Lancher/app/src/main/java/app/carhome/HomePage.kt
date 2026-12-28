package app.carhome

import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** The car from all sides, 5 degrees apart: its front points right in the first picture and towards the viewer at 90 degrees. */
private val CarTurns = intArrayOf(
    R.drawable.car_00, R.drawable.car_01, R.drawable.car_02, R.drawable.car_03, R.drawable.car_04, R.drawable.car_05,
    R.drawable.car_06, R.drawable.car_07, R.drawable.car_08, R.drawable.car_09, R.drawable.car_10, R.drawable.car_11,
    R.drawable.car_12, R.drawable.car_13, R.drawable.car_14, R.drawable.car_15, R.drawable.car_16, R.drawable.car_17,
    R.drawable.car_18, R.drawable.car_19, R.drawable.car_20, R.drawable.car_21, R.drawable.car_22, R.drawable.car_23,
    R.drawable.car_24, R.drawable.car_25, R.drawable.car_26, R.drawable.car_27, R.drawable.car_28, R.drawable.car_29,
    R.drawable.car_30, R.drawable.car_31, R.drawable.car_32, R.drawable.car_33, R.drawable.car_34, R.drawable.car_35,
    R.drawable.car_36, R.drawable.car_37, R.drawable.car_38, R.drawable.car_39, R.drawable.car_40, R.drawable.car_41,
    R.drawable.car_42, R.drawable.car_43, R.drawable.car_44, R.drawable.car_45, R.drawable.car_46, R.drawable.car_47,
    R.drawable.car_48, R.drawable.car_49, R.drawable.car_50, R.drawable.car_51, R.drawable.car_52, R.drawable.car_53,
    R.drawable.car_54, R.drawable.car_55, R.drawable.car_56, R.drawable.car_57, R.drawable.car_58, R.drawable.car_59,
    R.drawable.car_60, R.drawable.car_61, R.drawable.car_62, R.drawable.car_63, R.drawable.car_64, R.drawable.car_65,
    R.drawable.car_66, R.drawable.car_67, R.drawable.car_68, R.drawable.car_69, R.drawable.car_70, R.drawable.car_71,
)

/** The light on the ground under the car, as a mask to be tinted, for the same turns. */
private val GlowTurns = intArrayOf(
    R.drawable.glow_00, R.drawable.glow_01, R.drawable.glow_02, R.drawable.glow_03, R.drawable.glow_04, R.drawable.glow_05,
    R.drawable.glow_06, R.drawable.glow_07, R.drawable.glow_08, R.drawable.glow_09, R.drawable.glow_10, R.drawable.glow_11,
    R.drawable.glow_12, R.drawable.glow_13, R.drawable.glow_14, R.drawable.glow_15, R.drawable.glow_16, R.drawable.glow_17,
    R.drawable.glow_18, R.drawable.glow_19, R.drawable.glow_20, R.drawable.glow_21, R.drawable.glow_22, R.drawable.glow_23,
    R.drawable.glow_24, R.drawable.glow_25, R.drawable.glow_26, R.drawable.glow_27, R.drawable.glow_28, R.drawable.glow_29,
    R.drawable.glow_30, R.drawable.glow_31, R.drawable.glow_32, R.drawable.glow_33, R.drawable.glow_34, R.drawable.glow_35,
    R.drawable.glow_36, R.drawable.glow_37, R.drawable.glow_38, R.drawable.glow_39, R.drawable.glow_40, R.drawable.glow_41,
    R.drawable.glow_42, R.drawable.glow_43, R.drawable.glow_44, R.drawable.glow_45, R.drawable.glow_46, R.drawable.glow_47,
    R.drawable.glow_48, R.drawable.glow_49, R.drawable.glow_50, R.drawable.glow_51, R.drawable.glow_52, R.drawable.glow_53,
    R.drawable.glow_54, R.drawable.glow_55, R.drawable.glow_56, R.drawable.glow_57, R.drawable.glow_58, R.drawable.glow_59,
    R.drawable.glow_60, R.drawable.glow_61, R.drawable.glow_62, R.drawable.glow_63, R.drawable.glow_64, R.drawable.glow_65,
    R.drawable.glow_66, R.drawable.glow_67, R.drawable.glow_68, R.drawable.glow_69, R.drawable.glow_70, R.drawable.glow_71,
)

/** Which way the front points on the compass ring: 0 is right, 90 is towards the viewer. A finger turns the parked car. */
private const val NOSE_PARKED = 130f
private var carNose by mutableFloatStateOf(NOSE_PARKED)
var spinning by mutableStateOf(false)

/** The place in the lists of the picture nearest to [nose]. */
fun carFrame(nose: Float): Int = (nose.mod(360f) / 5).roundToInt() % 72

// The part of the rendered picture that design/car/pack.py kept, in widths of the whole picture
private const val CROP_LEFT = 0.03438f
private const val CROP_TOP = 0.21406f
private const val CROP_RIGHT = 0.96719f
private const val CROP_BOTTOM = 0.69375f

// The camera that design/car/car.py rendered the pictures with, so that the ring lies on the same ground as the car
private const val VIEW = 750f
private const val CAMERA_AWAY = 6.2f
private const val CAMERA_UP = 9.0
private const val GROUND = -0.74f

/** Where a spot on the ground, [metres] from the middle of the car, is seen from the middle of the picture. */
private fun ground(degrees: Float, metres: Float): Offset {
    val a = Math.toRadians(degrees.toDouble())
    val near = metres * sin(a).toFloat()
    val c = cos(Math.toRadians(CAMERA_UP)).toFloat()
    val s = sin(Math.toRadians(CAMERA_UP)).toFloat()
    val depth = CAMERA_AWAY - near * c - GROUND * s
    return Offset(metres * cos(a).toFloat() / depth, (near * s - GROUND * c) / depth) * VIEW
}

val Weekdays = listOf("จันทร์", "อังคาร", "พุธ", "พฤหัสบดี", "ศุกร์", "เสาร์", "อาทิตย์")
val Months = listOf(
    "มกราคม", "กุมภาพันธ์", "มีนาคม", "เมษายน", "พฤษภาคม", "มิถุนายน",
    "กรกฎาคม", "สิงหาคม", "กันยายน", "ตุลาคม", "พฤศจิกายน", "ธันวาคม",
)
private val Winds = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")

private const val BAR_MAX = 170

/** Stays true through a short stop, by the same rule the trip uses, so the page does not flip in slow traffic. */
fun isDriving(was: Boolean, drive: Drive) = drive.speedKmh > 0 || was && drive.gps && drive.stillMs < TripTracker.MIN_STOP_MS

/** The short way round from one heading to another, -180 to 180. */
fun shortTurn(from: Float, to: Float): Float = ((to - from) % 360 + 540) % 360 - 180

/** Where the wind direction [mark] sits on the ring when the car, drawn with its front at [nose], heads for [heading]. */
fun ringAngle(mark: Float, heading: Float, nose: Float): Float = (nose + mark - heading).mod(360f)

val dark @Composable get() = colors.bg == Color.Black

/** The first page, which needs no phone and no internet: map on the left, the car in its lane, the speed on the right. */
@Composable
fun HomePage(web: WebPages, visit: Int, onPage: (Page) -> Unit) = Box(Modifier.fillMaxSize()) {
    val c = LocalContext.current
    val drive by Car.drive.collectAsState()
    val config by Car.config.collectAsState()
    val limit = limitNow(config, drive)
    val pace = if (drive.gps) pace(drive.speedKmh, limit?.kmh) else Pace.OK
    // Steady, unlike the other pages: here much of the screen has this colour, and flashing it would distract
    val tone = when (pace) {
        Pace.OK -> colors.accent
        Pace.NEAR -> colors.near
        Pace.AT, Pace.OVER -> colors.danger
    }
    var limitOpen by remember { mutableStateOf(false) }
    var lookOpen by remember { mutableStateOf(false) }
    val speed = smoothSpeed(drive)
    KeepWeatherFresh(drive.gps)

    Road(tone, speed, drive.accel)
    if (config.traffic) TrafficMap(web, drive, Modifier.padding(start = 22.dp, top = 146.dp).size(404.dp, 356.dp))
    else RoadMap(drive, Modifier.width(560.dp).height(600.dp))

    val now = clock()
    Column(Modifier.padding(38.dp, 28.dp)) {
        Big(now.hhmm(), 66, 200)
        T("วัน${Weekdays[now.dayOfWeek.value - 1]} ${now.dayOfMonth} ${Months[now.monthValue - 1]}", 20, Modifier.padding(top = 2.dp), colors.sub)
    }
    Column(Modifier.align(Alignment.TopCenter).padding(top = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        SpeedNumber(speed, drive.gps, 112, 500)
        T(if (drive.gps) "กม./ชม." else "กำลังหา GPS", 19, color = colors.sub)
        Box(Modifier.padding(top = 8.dp).size(300.dp, 2.dp).background(Brush.horizontalGradient(listOf(Color.Transparent, colors.sub, Color.Transparent))))
    }
    Box(Modifier.padding(442.dp, 196.dp)) { LimitSign(limit) { limitOpen = true } }
    SpeedGauge(drive, speed, limit, tone, Modifier.align(Alignment.TopEnd).padding(28.dp, 34.dp).size(400.dp, 356.dp)) { onPage(Page.TRIP) }
    // Only from the top: the same padding below as well would leave no height at all
    WeatherLine(Modifier.align(Alignment.TopEnd).padding(top = 404.dp, end = 38.dp))
    Box(Modifier.align(Alignment.TopEnd).padding(top = 438.dp, end = 38.dp)) { Warning(drive, pace == Pace.AT || pace == Pace.OVER) }

    Row(Modifier.align(Alignment.BottomStart).padding(18.dp, 146.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Box(Modifier.size(68.dp).tile(Color.Transparent) { lookOpen = true }, Alignment.Center) { Icon(R.drawable.ic_adjustments, 30, colors.ink, "ปรับแต่งหน้าจอ") }
        LinkChip(Modifier) { onPage(Page.LINK) }
        Chip(R.drawable.ic_road, "จราจร", on = config.traffic) { Car.edit { it.copy(traffic = !it.traffic) } }
    }
    Phone.turn.collectAsState().value?.let { TurnCard(it, Modifier.align(Alignment.TopCenter).padding(top = 168.dp).width(400.dp)) }
    // Over the road, where it is seen at once; it is only there while parked
    UpdateChip(drive.speedKmh <= 0, Modifier.align(Alignment.BottomCenter).padding(bottom = 146.dp))
    Row(Modifier.align(Alignment.BottomEnd).padding(18.dp, 146.dp)) {
        Box(Modifier.size(68.dp).tile(Color.Transparent) { nextTheme() }, Alignment.Center) {
            when (config.theme) {
                ThemeMode.AUTO -> T("ออโต้", 19, weight = 500)
                ThemeMode.DAY -> Icon(R.drawable.ic_sun, 30, colors.ink, "กลางวัน")
                ThemeMode.NIGHT -> Icon(R.drawable.ic_moon, 30, colors.ink, "กลางคืน")
            }
        }
        Box(Modifier.size(68.dp).tile(Color.Transparent) { showVolume(c) }, Alignment.Center) { Icon(R.drawable.ic_volume, 30, colors.ink, "ระดับเสียง") }
    }

    Dock(visit, onPage, Modifier.align(Alignment.BottomCenter).graphicsLayer { translationY = (1 - Intro.ramp(0.45f, 0.7f)) * size.height * 1.3f }.padding(22.dp, 18.dp))
    if (limitOpen) {
        BackHandler { limitOpen = false }
        LimitSheet(4) { limitOpen = false }
    }
    if (lookOpen) {
        BackHandler { lookOpen = false }
        LookSheet({ onPage(Page.SETTINGS) }) { lookOpen = false }
    }
    IntroCover()
}

fun showVolume(c: Context) =
    c.getSystemService(AudioManager::class.java).adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)

/** Asks while this page is on screen; [WeatherSource] decides whether it is time. */
@Composable
private fun KeepWeatherFresh(gps: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(gps, lifecycle) {
        if (gps) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val drive = Car.drive.value
                if (drive.lat != null && drive.lon != null) WeatherSource.refresh(drive.lat, drive.lon)
                delay(60_000)
            }
        }
    }
}

/** Large, thin figures. */
@Composable
fun Big(text: String, size: Int, weight: Int, glow: Color? = null) = BasicText(
    text, maxLines = 1,
    style = TextStyle(
        color = colors.ink, fontSize = size.sp, lineHeight = (size * 0.9f).sp, fontWeight = FontWeight(weight),
        fontFamily = Anuphan, fontFeatureSettings = "tnum", letterSpacing = (-2).sp,
        shadow = if (glow != null && dark) Shadow(glow.copy(alpha = 0.6f), blurRadius = 44f) else null,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    ),
)

/**
 * Backdrop, compass ring, light and car, for a page 720 units high. [middle] is where the middle of the car
 * picture sits, [zoom] its size, and [sky] stretches the backdrop downwards to meet it.
 */
@Composable
fun BoxScope.Stage(tone: Color, driving: Boolean, bearing: Float?, middle: Float, zoom: Float, sky: Float) {
    val config by Car.config.collectAsState()
    val night = dark
    val p = colors
    if (spinning && !driving) LaunchedEffect(Unit) {
        while (true) {
            delay(90)
            carNose = (carNose + 5).mod(360f)
        }
    }
    val nose = carNose
    val measurer = rememberTextMeasurer(16)
    // Keep turning the short way round when passing north
    var turn by remember { mutableFloatStateOf(bearing ?: 0f) }
    LaunchedEffect(bearing) { if (bearing != null) turn += shortTurn(turn, bearing) }
    val heading by animateFloatAsState(turn, Glide, label = "ring")

    Image(
        painterResource(if (night) config.backdrop.night else config.backdrop.day), null,
        Modifier.fillMaxSize().clipToBounds().graphicsLayer(scaleX = sky, scaleY = sky, transformOrigin = TransformOrigin(0.5f, 0f)),
        contentScale = ContentScale.Crop,
    )
    Canvas(Modifier.fillMaxSize()) {
        val px = density
        withTransform({ translate(size.width / 2, (size.height - 720 * px) / 2 + middle * px); scale(px * zoom, px * zoom, Offset.Zero) }) {
            fun ring(metres: Float) = Path().apply {
                for (d in 0 until 360 step 3) ground(d.toFloat(), metres).let { if (d == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) }
                close()
            }
            val edge = ring(3f)
            for (w in 1..14) drawPath(edge, tone.copy(alpha = if (night) 0.028f else 0.02f), style = Stroke(w * 3.2f))
            drawPath(edge, tone, style = Stroke(2.4f))
            for (d in 0 until 360 step 5) {
                val big = d % 45 == 0
                val at = ringAngle(d.toFloat(), heading, nose)
                drawLine(if (big) p.ink else tone.copy(alpha = 0.65f), ground(at, 2.94f), ground(at, if (big) 2.76f else 2.86f), if (big) 3f else 1.5f)
            }
            // Without a heading the ring has no letters, rather than a made-up north
            if (bearing != null) Winds.forEachIndexed { i, name ->
                val spot = ground(ringAngle(i * 45f, heading, nose), 2.5f)
                // Behind the car they would only peek out in pieces
                if (spot.y > 118 || abs(spot.x) > 290) {
                    label(measurer, name, spot, if (name.length > 1) 18f else 25f, if (name == "N") tone else if (name.length > 1) p.sub else p.ink, 400)
                }
            }
        }
    }

    val density = LocalDensity.current.density
    val frame = carFrame(nose)
    val view = VIEW * zoom
    Box(
        Modifier.align(Alignment.Center).offset(x = (view * (CROP_LEFT + CROP_RIGHT - 1) / 2).dp, y = (middle - 360 + view * (CROP_TOP + CROP_BOTTOM - 0.7f) / 2).dp)
            .size((view * (CROP_RIGHT - CROP_LEFT)).dp, (view * (CROP_BOTTOM - CROP_TOP)).dp)
            // The near side follows the finger; a sweep across the car is half a turn
            .draggable(
                rememberDraggableState { carNose = (carNose - it / density / zoom * 180 / 540).mod(360f) }, Orientation.Horizontal,
                enabled = !driving, onDragStarted = { spinning = false },
            ),
    ) {
        Image(painterResource(GlowTurns[frame]), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, alpha = if (night) 0.85f else 0.6f, colorFilter = ColorFilter.tint(config.glow.of(night)))
        Image(painterResource(CarTurns[frame]), "รถของฉัน", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
    }
}

@Composable
private fun WeatherLine(modifier: Modifier) {
    val w = WeatherSource.now.collectAsState().value ?: return
    Row(modifier, Arrangement.spacedBy(22.dp), Alignment.CenterVertically) {
        if (w.tempC != null) Fact(skyIcon(w.code, dark), colors.ink, "${w.tempC.roundToInt()}°")
        if (w.rainPct != null) Fact(R.drawable.ic_droplet, colors.accent, "${w.rainPct}%")
        if (w.pm25 != null) {
            val steps = if (dark) listOf(0xFF6DB8FF, 0xFF6FDC7A, 0xFFFFE03B, 0xFFFFA040, 0xFFFF6A60) else listOf(0xFF1D66AE, 0xFF2A7332, 0xFF7D6000, 0xFFA85000, 0xFFB51F28)
            Fact(R.drawable.ic_wind, colors.accent, "PM ${w.pm25.roundToInt()}", Color(steps[pmStep(w.pm25)]))
        }
    }
}

@Composable
private fun Fact(icon: Int, iconColor: Color, value: String, valueColor: Color = colors.ink) =
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, 24, iconColor)
        T(value, 22, color = valueColor)
    }

/** The camera or checkpoint ahead, or a quiet note on a road known to be full of cameras. */
@Composable
private fun Warning(drive: Drive, fast: Boolean) {
    val camera = drive.camera
    if (camera == null) {
        if (drive.roadLimit?.watched == true) Row(
            Modifier.width(262.dp).tile(colors.card).padding(16.dp, 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Icon(R.drawable.ic_device_cctv, 28)
            T(WATCHED_ROAD, 19, weight = 500)
        } else drive.nearestCameraM?.let {
            // Without this nobody could tell a quiet road from a broken warning
            Row(Modifier.height(56.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Icon(R.drawable.ic_device_cctv, 24, colors.sub)
                T("กล้องใกล้สุด ${distance(it.toInt())}", 19, color = colors.sub, weight = 500)
            }
        }
        return
    }
    val ink = if (!fast && dark) Color(0xFF201A00) else Color.White
    Row(
        Modifier.width(262.dp).tile(if (fast) AlertRed else colors.near).padding(16.dp, 5.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Icon(camera.icon, 38, ink)
        Column {
            T(camera.kind, 18, color = ink, weight = 500)
            T(if (camera.rounded == 0) "ตรงนี้" else "อีก ${camera.rounded} ม.", 30, color = ink, weight = 600)
        }
    }
}

/** The speed of the last minute, one value a second. */
private val lately = mutableStateListOf<Float>()

/** An arc from 0 at the lower right round to 170 at the upper left, with the last minute drawn inside it. */
@Composable
private fun SpeedGauge(drive: Drive, speed: State<Float>, limit: Limit?, tone: Color, modifier: Modifier, onClick: () -> Unit) {
    LaunchedEffect(Unit) {
        while (true) {
            lately += Car.drive.value.let { if (it.gps) it.speedKmh.toFloat() else 0f }
            if (lately.size > 60) lately.removeAt(0)
            delay(1000)
        }
    }
    val push by animateFloatAsState((drive.accel / 4).coerceIn(-1.0, 1.0).toFloat(), Glide, label = "push")
    val measurer = rememberTextMeasurer(16)
    val p = colors
    val line = colors.ink.copy(alpha = 0.9f)
    val best = drive.trip.maxKmh.roundToInt().coerceAtMost(BAR_MAX)
    Canvas(modifier.tile(Color.Transparent, 40.dp, onClick)) {
        val px = density
        val at = speed.value.coerceIn(0f, BAR_MAX.toFloat())
        withTransform({ scale(px, px, Offset.Zero) }) {
            val middle = Offset(210f, 172f)
            val r = 134f
            fun angle(v: Float) = 50 - v / BAR_MAX * 195
            fun spot(v: Float, far: Float) = Math.toRadians(angle(v).toDouble()).let { middle + Offset(cos(it).toFloat(), sin(it).toFloat()) * far }
            val box = Size(2 * r, 2 * r)
            drawArc(line, 50f, -195f, false, middle - Offset(r, r), box, style = Stroke(4f))
            // The filled part lies just inside the line
            val q = r - 12
            drawArc(p.ink.copy(alpha = 0.16f), 50f, -195f, false, middle - Offset(q, q), Size(2 * q, 2 * q), style = Stroke(17f))
            if (at > 0.5f) drawArc(tone, 50f, angle(at) - 50, false, middle - Offset(q, q), Size(2 * q, 2 * q), style = Stroke(17f))
            for (v in listOf(0, 60, 120, BAR_MAX)) {
                drawLine(line, spot(v.toFloat(), r - 5), spot(v.toFloat(), r + 7), 3.5f)
                if ((limit == null || abs(v - limit.kmh) > 12) && (best < 5 || abs(v - best) > 12)) label(measurer, "$v", spot(v.toFloat(), r + 25), 21f, p.ink, 500)
            }
            // The highest speed of this trip, left standing like the hand of a maximum thermometer
            if (best >= 5) {
                drawLine(p.near, spot(best.toFloat(), r - 22), spot(best.toFloat(), r + 9), 6f, StrokeCap.Round)
                // Beside the limit there is no room outside the line
                val crowded = limit != null && abs(best - limit.kmh) <= 12
                label(measurer, "$best", spot(best.toFloat(), if (crowded) r - 40 else r + 27), 21f, p.near, 700)
            }
            if (limit != null) {
                drawLine(SignRed, spot(limit.kmh.toFloat(), r - 22), spot(limit.kmh.toFloat(), r + 9), 6f, StrokeCap.Round)
                label(measurer, "${limit.kmh}", spot(limit.kmh.toFloat(), r + 27), 23f, p.ink, 700)
            }

            // Speed over the last minute, 0 at the bottom, ending in a ring at the present
            val left = 62f
            val right = 296f
            val floor = 178f
            fun point(i: Int) = Offset(right - (lately.size - 1 - i) * (right - left) / 59, floor - lately[i].coerceAtMost(BAR_MAX.toFloat()) / BAR_MAX * 74)
            drawLine(line.copy(alpha = 0.6f), Offset(left, floor), Offset(right, floor), 2.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 5f)))
            if (lately.size > 1) {
                val wave = Path().apply { for (i in lately.indices) point(i).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
                val under = Path().apply { addPath(wave); lineTo(right, floor); lineTo(point(0).x, floor); close() }
                drawPath(under, Brush.verticalGradient(listOf(tone.copy(alpha = 0.5f), tone.copy(alpha = 0.05f)), floor - 74, floor))
                drawPath(wave, tone, style = Stroke(4.5f, join = StrokeJoin.Round))
            }
            if (lately.isNotEmpty()) point(lately.size - 1).let { drawCircle(p.bg, 6f, it); drawCircle(p.ink, 6f, it, style = Stroke(2.4f)) }

            val trip = drive.trip
            for ((x, name, value) in listOf(
                Triple(middle.x - 62, "เฉลี่ย", if (trip.movingMs < 1000) null else trip.averageKmh.roundToInt()),
                Triple(middle.x + 62, "สูงสุด", best.takeIf { it >= 5 }),
            )) {
                label(measurer, name, Offset(x, 204f), 20f, p.sub, 500)
                label(measurer, value?.toString() ?: "–", Offset(x, 234f), 34f, if (name == "สูงสุด") p.near else p.ink, 700)
            }
            accelBar(push, Offset(middle.x - 115, 268f), Size(230f, 15f), p.ink.copy(alpha = 0.22f), tone, p.ink)
            label(measurer, "เบรก", Offset(middle.x - 62, 300f), 19f, if (push < -0.05f) SignRed else p.sub, 600)
            label(measurer, "เร่ง", Offset(middle.x + 62, 300f), 19f, if (push > 0.05f) tone else p.sub, 600)
            label(measurer, "%.1f กม.  ${if (trip.movingMs >= 3_600_000) hoursMinutes(trip.movingMs) + " ชม." else "${trip.movingMs / 60_000} นาที"}".format(trip.distanceM / 1000), Offset(middle.x, 331f), 21f, p.ink, 500)
        }
    }
}

/** The camera of the picture car_behind: higher and further back than the one of the turning car. */
private const val BEHIND_AWAY = 8f
private const val BEHIND_UP = 17.0

/** Where a spot on the road, [side] metres to the right and [ahead] of the car, is seen from the middle of its picture. */
private fun road(side: Float, ahead: Float): Offset {
    val c = cos(Math.toRadians(BEHIND_UP)).toFloat()
    val s = sin(Math.toRadians(BEHIND_UP)).toFloat()
    val depth = BEHIND_AWAY + ahead * c - GROUND * s
    return Offset(side / depth, (-ahead * s - GROUND * c) / depth) * VIEW
}

/** The car from behind on a road that moves with it. The lanes are only for looks: nothing here sees the real ones. */
@Composable
private fun BoxScope.Road(tone: Color, speed: State<Float>, accel: Double) {
    val night = dark
    val p = colors
    var gone by remember { mutableFloatStateOf(0f) }
    val moving by remember { derivedStateOf { !Intro.playing && speed.value > 0.5f } }
    if (moving) LaunchedEffect(Unit) {
        var last = withFrameNanos { it }
        while (true) withFrameNanos {
            gone = (gone + (it - last) / 1e9f * speed.value / 3.6f) % 12
            last = it
        }
    }
    val back = if (night) listOf(Color(0xFF08090B), Color(0xFF17191D), Color(0xFF2B2E34), Color(0xFF15171A)) else listOf(Color(0xFFB9C4D0), Color(0xFFD3DAE2), Color(0xFFE9EDF1), Color(0xFFC6CED7))
    Canvas(Modifier.fillMaxSize().background(Brush.verticalGradient(back))) {
        val px = density
        withTransform({ translate(size.width / 2, (size.height - 720 * px) / 2 + ROAD_MIDDLE * px); scale(px, px, Offset.Zero) }) {
            val near = -2.8f
            val far = 60f
            val top = road(0f, far).y
            val bottom = road(0f, near).y
            fun fade(color: Color, most: Float) = Brush.verticalGradient(0f to color.copy(alpha = 0f), 0.35f to color.copy(alpha = most * 0.6f), 1f to color.copy(alpha = most), startY = top, endY = bottom)
            val lane = Path().apply {
                road(-1.75f, far).let { moveTo(it.x, it.y) }
                for ((a, b) in listOf(1.75f to far, 1.75f to near, -1.75f to near)) road(a, b).let { lineTo(it.x, it.y) }
                close()
            }
            drawPath(lane, fade(if (night) Color(0xFF6B7079) else Color.White, if (night) 0.5f else 0.75f))
            for (side in listOf(-1.75f, 1.75f)) {
                drawLine(fade(tone, 0.22f), road(side, far), road(side, near), 14f)
                drawLine(fade(tone, 1f), road(side, far), road(side, near), 3.4f)
            }
            // Broken lines, 4 metres long and 12 apart, run past at the real speed
            for (side in listOf(-5.25f, 5.25f)) {
                var at = near - gone
                while (at < 48) {
                    // They fade in ahead of the car, clear of the buttons in the corners
                    if (at > 1) drawLine(p.ink.copy(alpha = 0.4f * (1 - at / 48) * ((at - 1) / 4).coerceAtMost(1f)), road(side, at), road(side, at + 4), 3f)
                    at += 12
                }
            }
        }
    }
    CarBehind(if (night) 0.8f else 0.6f)
    val brake = animateFloatAsState(if (accel < -0.6) 1f else 0f, tween(220), label = "brake")
    Canvas(Modifier.fillMaxSize()) { tailLights(brake.value) }
}

@Composable
fun BoxScope.CarBehind(glow: Float) {
    val config by Car.config.collectAsState()
    val picture = Modifier.align(Alignment.Center).offset(y = (ROAD_MIDDLE - 360).dp).size(VIEW.dp, (VIEW * 0.7f).dp)
    Image(painterResource(R.drawable.glow_behind), null, picture, contentScale = ContentScale.FillBounds, alpha = glow, colorFilter = ColorFilter.tint(config.glow.of(dark)))
    Image(painterResource(R.drawable.car_behind), "รถของฉัน", picture, contentScale = ContentScale.FillBounds)
}

/** Lights up the rear lamps of [CarBehind]; places measured in the picture. */
fun DrawScope.tailLights(power: Float) {
    if (power <= 0f) return
    fun at(x: Float, y: Float) = center + Offset((x - 0.5f) * VIEW, (y - 0.5f) * VIEW * 0.7f + ROAD_MIDDLE - 360) * density
    for ((spot, far) in listOf(at(0.408f, 0.597f) to 62f, at(0.592f, 0.597f) to 62f, at(0.5f, 0.481f) to 26f)) {
        val r = far * density
        withTransform({ scale(1f, 0.62f, spot) }) {
            drawCircle(Brush.radialGradient(0f to Color(0xFFFF5A40).copy(alpha = 0.95f * power), 0.3f to Color(0xFFFF1E10).copy(alpha = 0.55f * power), 1f to Color(0x00FF1E10), center = spot, radius = r), r, spot)
        }
    }
}

/** Widely spaced capitals, for the name of the car. */
@Composable
fun Wide(text: String, size: Int) = BasicText(text, maxLines = 1, style = TextStyle(color = colors.ink, fontSize = size.sp, fontWeight = FontWeight(300), fontFamily = Anuphan, letterSpacing = 10.sp))

private const val ROAD_MIDDLE = 396f

@Composable
private fun Dock(visit: Int, onPage: (Page) -> Unit, modifier: Modifier) {
    val c = LocalContext.current
    val shape = RoundedCornerShape(24.dp)
    val back = if (dark) listOf(lerp(Color(0xFF1A212C), colors.accent, 0.22f), lerp(Color(0xFF0E131B), colors.accent, 0.1f)) else listOf(Color(0xFFFBFCFD), Color(0xFFD5DDE6))
    Row(
        modifier.fillMaxWidth().height(122.dp).background(Brush.verticalGradient(back), shape)
            .border(1.dp, if (dark) Color(0x2AFFFFFF) else Color(0x1A000000), shape).padding(horizontal = 22.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        DockKey(R.drawable.ic_phone_solid, "โทรศัพท์", Color(0xFF2A9F4E)) { Launch.phone(c) }
        DockKey(R.drawable.ic_microphone, "ผู้ช่วย", Color(0xFF3A4A8C)) { Launch.assistant(c) }
        DockKey(R.drawable.ic_gauge, "เกจ", Color(0xFF8A5A1F)) { onPage(Page.GAUGE) }
        DockKey(R.drawable.ic_car, "ข้อมูลรถ", Color(0xFF37434A)) { onPage(Page.CAR) }
        MusicBox(visit, Modifier.weight(1f).height(94.dp))
        DockKey(R.drawable.ic_layout_grid, "ทั้งหมด", Color(0xFF3C474B)) { onPage(Page.APPS) }
        Row(
            Modifier.size(196.dp, 94.dp).tile(colors.accent) { go(c, Tab.MAP) },
            Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
        ) {
            Icon(R.drawable.ic_map_pin, 38, colors.onAccent)
            T("แผนที่", 28, color = colors.onAccent, weight = 500)
        }
    }
}

@Composable
private fun DockKey(icon: Int, text: String, color: Color, onClick: () -> Unit) = Column(
    Modifier.width(86.dp).height(108.dp).tile(Color.Transparent, onClick = onClick), Arrangement.Center, Alignment.CenterHorizontally,
) {
    Box(Modifier.size(60.dp).tile(color, 14.dp).background(Brush.verticalGradient(listOf(Color(0x33FFFFFF), Color(0x1A000000)))), Alignment.Center) { Icon(icon, 34, Color.White) }
    T(text, 16, Modifier.padding(top = 4.dp))
}

/** What is playing now; with nothing playing it is the way to YouTube. */
@Composable
private fun MusicBox(visit: Int, modifier: Modifier) {
    val c = LocalContext.current
    val song = MediaAccess.nowPlaying()
    val allowed = remember(visit) { MediaAccess.allowed(c) }
    val youtube = { go(c, Tab.VIDEO) }
    Row(modifier.tile(if (dark) Color(0xFF0A0E15) else colors.bg).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).fillMaxHeight().let { if (song?.playing == true) it else it.clickable(onClick = youtube) },
            Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
        ) {
            song?.art?.let { Image(it.asImageBitmap(), null, Modifier.size(70.dp).tile(Color.Transparent, 12.dp), contentScale = ContentScale.Crop) }
            if (song == null) Box(Modifier.size(60.dp).tile(Color.White, 14.dp), Alignment.Center) { Icon(R.drawable.ic_youtube_solid, 46, Color(0xFFFF0000)) }
            Column {
                T(song?.title?.ifEmpty { "กำลังเล่นเพลง" } ?: "YouTube", 23)
                T(if (song == null) "แตะเพื่อเปิด" else if (song.playing) song.artist else "หยุดอยู่ แตะเพื่อเปิด YouTube", 16, color = colors.sub)
            }
        }
        // Media keys work without the permission to see songs, so then the keys stay; otherwise nothing is there to skip
        val keys = song != null || !allowed
        if (keys) Icon(R.drawable.ic_back_solid, 60, colors.ink, "เพลงก่อนหน้า", Modifier.clickable { MediaAccess.press(c, KeyEvent.KEYCODE_MEDIA_PREVIOUS) }.padding(16.dp))
        Box(
            Modifier.size(62.dp).tile(colors.accent, 17.dp) { if (keys) MediaAccess.press(c, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) else youtube() },
            Alignment.Center,
        ) { Icon(if (song?.playing == true) R.drawable.ic_pause_solid else R.drawable.ic_play_solid, 34, colors.onAccent, if (keys) "เล่นหรือหยุด" else "เปิด YouTube") }
        if (keys) Icon(R.drawable.ic_next_solid, 60, colors.ink, "เพลงถัดไป", Modifier.clickable { MediaAccess.press(c, KeyEvent.KEYCODE_MEDIA_NEXT) }.padding(16.dp))
    }
}
