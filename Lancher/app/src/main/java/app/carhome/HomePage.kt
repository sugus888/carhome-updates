package app.carhome

import kotlinx.coroutines.launch
import kotlinx.coroutines.MainScope
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.animateColorAsState
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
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
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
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
import androidx.compose.ui.res.imageResource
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
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin

/** Width of the picture of the car, and how far below the middle of the car the road is in it. */
private const val VIEW = 750f
private const val GROUND = -0.74f

val Weekdays = listOf("จันทร์", "อังคาร", "พุธ", "พฤหัสบดี", "ศุกร์", "เสาร์", "อาทิตย์")
val Months = listOf(
    "มกราคม", "กุมภาพันธ์", "มีนาคม", "เมษายน", "พฤษภาคม", "มิถุนายน",
    "กรกฎาคม", "สิงหาคม", "กันยายน", "ตุลาคม", "พฤศจิกายน", "ธันวาคม",
)
private const val BAR_MAX = 170

/** Stays true through a short stop, by the same rule the trip uses, so the page does not flip in slow traffic. */
fun isDriving(was: Boolean, drive: Drive) = drive.speedKmh > 0 || was && drive.gps && drive.stillMs < TripTracker.MIN_STOP_MS

/** The short way round from one heading to another, -180 to 180. */
fun shortTurn(from: Float, to: Float): Float = ((to - from) % 360 + 540) % 360 - 180

val dark @Composable get() = colors.bg == Color.Black

/** The first page, which needs no phone and no internet: map on the left, the car in its lane, the speed on the right. */
@Composable
fun HomePage(web: WebPages, visit: Int, pick: (Slot) -> Unit, onPage: (Page) -> Unit) = Box(Modifier.fillMaxSize()) {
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
    var keyOpen by remember { mutableStateOf<Int?>(null) }
    val speed = smoothSpeed(drive)
    KeepWeatherFresh(drive.gps)

    Road(tone, speed, drive.accel, pace == Pace.OVER)
    if (config.traffic) TrafficMap(web, drive, Modifier.padding(start = 22.dp, top = 146.dp).size(404.dp, 356.dp))
    else RoadMap(drive, Modifier.width(560.dp).height(600.dp))

    val now = clock()
    Column(Modifier.padding(38.dp, 28.dp)) {
        Big(now.hhmm(), 66, 200)
        T("วัน${Weekdays[now.dayOfWeek.value - 1]} ${now.dayOfMonth} ${Months[now.monthValue - 1]}${ProvinceNames[provinceHere()]?.let { " · $it" } ?: ""}", 20, Modifier.padding(top = 2.dp), colors.sub)
    }
    Column(Modifier.align(Alignment.TopCenter).padding(top = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        SpeedNumber(speed, drive.gps, 112, 500)
        T(if (drive.gps) "กม./ชม." else "กำลังหา GPS", 19, color = colors.sub)
        Box(Modifier.padding(top = 8.dp).size(300.dp, 2.dp).background(Brush.horizontalGradient(listOf(Color.Transparent, colors.sub, Color.Transparent))))
    }
    Box(Modifier.padding(442.dp, 196.dp)) { LimitSign(limit) { limitOpen = true } }
    SpeedGauge(drive, speed, limit, Modifier.align(Alignment.TopEnd).padding(28.dp, 34.dp).size(400.dp, 356.dp)) { onPage(Page.TRIP) }
    // Only from the top: the same padding below as well would leave no height at all
    val turn by Phone.turn.collectAsState()
    turn?.let { TurnCard(it, Modifier.align(Alignment.TopEnd).padding(top = 400.dp, end = 28.dp).width(400.dp)) }
        ?: WeatherLine(Modifier.align(Alignment.TopEnd).padding(top = 404.dp, end = 38.dp))
    // Across the road from the limit, like a second road sign
    Box(Modifier.padding(start = 722.dp, top = 198.dp).size(150.dp, 126.dp), Alignment.Center) { Warning(drive, pace == Pace.AT || pace == Pace.OVER) }

    Row(Modifier.align(Alignment.BottomStart).padding(18.dp, 146.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Box(Modifier.size(68.dp).tile(Color.Transparent) { lookOpen = true }, Alignment.Center) { Icon(R.drawable.ic_adjustments, 30, colors.ink, "ปรับแต่งหน้าจอ") }
        LinkChip(Modifier) { onPage(Page.LINK) }
        Chip(R.drawable.ic_road, "จราจร", on = config.traffic) { Car.edit { it.copy(traffic = !it.traffic) } }
    }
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

    Dock(visit, onPage, { keyOpen = it }, Modifier.align(Alignment.BottomCenter).graphicsLayer { translationY = (1 - Intro.ramp(0.45f, 0.7f)) * size.height * 1.3f }.padding(22.dp, 18.dp))
    if (limitOpen) {
        BackHandler { limitOpen = false }
        LimitSheet(4) { limitOpen = false }
    }
    keyOpen?.let { at ->
        BackHandler { keyOpen = null }
        HomeKeysSheet(at, pick) { keyOpen = null }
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
    val flash = cameraFlash(camera)
    @Composable fun sign(icon: Int, small: String, large: String, back: Color, ink: Color) = Column(
        Modifier.fillMaxSize().tile(back).padding(6.dp), Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        Icon(icon, 40, ink)
        T(large, 28, color = ink, weight = 700)
        T(small, 17, color = ink, weight = 500)
    }
    if (camera != null) cameraColors(camera, fast, flash).let { (back, ink) -> sign(camera.icon, camera.kind, camera.away, back, ink) }
    else if (drive.roadLimit?.watched == true) sign(R.drawable.ic_device_cctv, "มีกล้องหลายจุด", "ถนนนี้", colors.card, colors.ink)
}

private const val LATELY_S = 180

/** The speed of the last [LATELY_S] seconds, one value a second. */
private val lately = mutableStateListOf<Float>()
private var recording = false

/** Goes on for as long as the app lives, so that the graph has no gap after a while on another page. */
private fun record() {
    if (recording) return
    recording = true
    MainScope().launch {
        while (true) {
            lately += Car.drive.value.let { if (it.gps) it.speedKmh.toFloat() else 0f }
            if (lately.size > LATELY_S) lately.removeAt(0)
            delay(1000)
        }
    }
}

/** An arc from 0 at the lower right round to 170 at the upper left, with the last three minutes drawn inside it. The colours are those of [speedColor]. */
@Composable
private fun SpeedGauge(drive: Drive, speed: State<Float>, limit: Limit?, modifier: Modifier, onClick: () -> Unit) {
    LaunchedEffect(Unit) { record() }
    val night = dark
    val shown by remember { derivedStateOf { speed.value.roundToInt() } }
    val (plain, tone) = speedTone(shown)
    val flash = tone.alpha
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
            val here = at.roundToInt()
            val driving = here >= 1
            // Numbers this close would touch; the limit keeps its place, then the present speed, then the highest
            fun touch(a: Int, b: Int) = abs(a - b) <= 12
            val nearLimit = driving && limit != null && touch(here, limit.kmh)
            for (v in listOf(0, 60, 120, BAR_MAX)) {
                drawLine(line, spot(v.toFloat(), r - 5), spot(v.toFloat(), r + 7), 3.5f)
                if ((limit == null || abs(v - limit.kmh) > 12) && (best < 5 || abs(v - best) > 12) && (!driving || !touch(v, here))) label(measurer, "$v", spot(v.toFloat(), r + 25), 21f, p.ink, 500)
            }
            // The highest speed of this trip, left standing like the hand of a maximum thermometer
            if (best >= 5) {
                drawLine(p.near, spot(best.toFloat(), r - 22), spot(best.toFloat(), r + 9), 6f, StrokeCap.Round)
                val nearHere = driving && touch(best, here)
                val outside = !(limit != null && touch(best, limit.kmh)) && (!nearHere || nearLimit)
                val inside = !(nearHere && nearLimit) && best > 45
                if (best != here && (outside || inside)) label(measurer, "$best", spot(best.toFloat(), if (outside) r + 27 else r - 40), 21f, p.near, 700)
            }
            if (limit != null) {
                drawLine(SignRed, spot(limit.kmh.toFloat(), r - 22), spot(limit.kmh.toFloat(), r + 9), 6f, StrokeCap.Round)
                label(measurer, "${limit.kmh}", spot(limit.kmh.toFloat(), r + 27), 23f, p.ink, 700)
            }
            // The speed right now, on top of the others
            if (driving) {
                drawLine(p.bg, spot(at, r - 25), spot(at, r + 11), 9f, StrokeCap.Round)
                drawLine(p.ink, spot(at, r - 25), spot(at, r + 11), 5f, StrokeCap.Round)
                label(measurer, "$here", spot(at, if (nearLimit) r - 42 else r + 28), 23f, plain, 700)
            }

            // Speed over the last minutes, 0 at the bottom, ending in a ring at the present
            val left = 62f
            val right = 296f
            val floor = 240f
            fun point(i: Int) = Offset(right - (lately.size - 1 - i) * (right - left) / (LATELY_S - 1), floor - lately[i].coerceAtMost(BAR_MAX.toFloat()) / BAR_MAX * 130)
            drawLine(line.copy(alpha = 0.6f), Offset(left, floor), Offset(right, floor), 2.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 5f)))
            if (lately.size > 1) {
                val wave = Path().apply { for (i in lately.indices) point(i).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
                val under = Path().apply { addPath(wave); lineTo(right, floor); lineTo(point(0).x, floor); close() }
                // Height is speed, so each part of the line shows the colour of its own speed
                val heights = listOf(0f, 49.9f, 50f, 90f, 100f, RED_KMH - 0.1f, RED_KMH.toFloat(), BAR_MAX.toFloat()).reversed()
                fun shades(alpha: (Float) -> Float) = Brush.verticalGradient(*Array(heights.size) { n ->
                    (1 - heights[n] / BAR_MAX) to speedColor(heights[n], night).copy(alpha = alpha(heights[n]) * flash)
                }, startY = floor - 130, endY = floor)
                drawPath(under, shades { 0.05f + 0.45f * it / BAR_MAX })
                drawPath(wave, shades { 1f }, style = Stroke(4.5f, join = StrokeJoin.Round))
            }
            if (lately.isNotEmpty()) point(lately.size - 1).let { drawCircle(p.bg, 6f, it); drawCircle(p.ink, 6f, it, style = Stroke(2.4f)) }

            val trip = drive.trip
            // Below the end of the arc and its 0, so that they never touch
            accelBar(push, Offset(middle.x - 88, 309f), Size(176f, 15f), p.ink.copy(alpha = 0.22f), tone, p.ink)
            label(measurer, "Dcc −", Offset(middle.x - 120, 317f), 19f, if (push < -0.05f) SignRed else p.sub, 600)
            label(measurer, "+ Acc", Offset(middle.x + 120, 317f), 19f, if (push > 0.05f) tone else p.sub, 600)
            if (trip.movingMs >= 1000) label(measurer, "เฉลี่ย ${trip.averageKmh.roundToInt()} กม./ชม.", Offset(middle.x, 345f), 21f, p.ink, 500)
        }
    }
}

/** The camera that design/car/car.py rendered the picture car_behind with, so that the road fits the car. */
private const val BEHIND_AWAY = 8f
private const val BEHIND_UP = 17.0

/** Where a spot on the road, [side] metres to the right and [ahead] of the car, is seen from the middle of its picture. */
private fun road(side: Float, ahead: Float): Offset {
    val c = cos(Math.toRadians(BEHIND_UP)).toFloat()
    val s = sin(Math.toRadians(BEHIND_UP)).toFloat()
    val depth = BEHIND_AWAY + ahead * c - GROUND * s
    return Offset(side / depth, (-ahead * s - GROUND * c) / depth) * VIEW
}

@Composable
private fun BoxScope.Road(tone: Color, speed: State<Float>, accel: Double, boost: Boolean) {
    val back = if (dark) listOf(Color(0xFF08090B), Color(0xFF17191D), Color(0xFF2B2E34), Color(0xFF15171A)) else listOf(Color(0xFFB9C4D0), Color(0xFFD3DAE2), Color(0xFFE9EDF1), Color(0xFFC6CED7))
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(back)))
    CarOnRoad(tone, speed, accel, boost, ROAD_MIDDLE, 1f)
}

/** How far from the camera the road is that shows at height [y]; turns the y of [road] around. */
private fun roadDepth(y: Float): Float {
    val c = cos(Math.toRadians(BEHIND_UP)).toFloat()
    val s = sin(Math.toRadians(BEHIND_UP)).toFloat()
    val v = y / VIEW
    val ahead = -(GROUND * c + v * (BEHIND_AWAY - GROUND * s)) / (s + v * c)
    return BEHIND_AWAY + ahead * c - GROUND * s
}

/** The chosen backdrop with the same car on the same road, for the strip; [middle] and [zoom] place the car. */
@Composable
fun BoxScope.Stage(tone: Color, speed: State<Float>, accel: Double, boost: Boolean, middle: Float, zoom: Float) {
    val config by Car.config.collectAsState()
    val province = if (config.backdrop == Backdrop.PROVINCE) provincePicture() else null
    if (province != null) ProvinceBackdrop(province) else Image(
        painterResource(if (dark) config.backdrop.night else config.backdrop.day), null,
        Modifier.fillMaxSize().clipToBounds().graphicsLayer(scaleX = 1.14f, scaleY = 1.14f, transformOrigin = TransformOrigin(0.5f, 0f)),
        contentScale = ContentScale.Crop,
    )
    CarOnRoad(tone, speed, accel, boost, middle, zoom, plate = config.plate)
}

/**
 * The car from behind on a road that moves with it. The lanes are only for looks: nothing here sees the real ones.
 * While [boost] is on, fire comes out of the exhaust, streaks fly past and the road turns into a rainbow.
 * With a [plate] the road also ends softly below the car, because there the keys follow at once.
 */
@Composable
private fun BoxScope.CarOnRoad(tone: Color, speed: State<Float>, accel: Double, boost: Boolean, middle: Float, zoom: Float, plate: Plate? = null) {
    val night = dark
    val p = colors
    var gone by remember { mutableFloatStateOf(0f) }
    var ms by remember { mutableFloatStateOf(0f) }
    // A bang when it lights, then a smaller flame for as long as it lasts
    val burn = remember { Animatable(0f) }
    val fire = ImageBitmap.imageResource(R.drawable.flame)
    val rainbow = animateFloatAsState(if (boost) 1f else 0f, tween(700), label = "rainbow")
    LaunchedEffect(boost) {
        if (boost) {
            burn.animateTo(1f, tween(140))
            burn.animateTo(0.6f, tween(1400))
        } else burn.animateTo(0f, tween(350))
    }
    // As many lanes as the map gives the road, with the car in a likely one; a new road slides into place
    val lanes = Car.drive.collectAsState().value.lanes
    val drawn = remember { arrayOf(Lanes(1, true)) }.also { if (lanes != null) it[0] = lanes }[0]
    val mine = laneOf(drawn.count)
    val known = animateFloatAsState(if (lanes != null) 1f else 0f, tween(600), label = "known")
    val left = animateFloatAsState(mine.toFloat(), tween(600), label = "left")
    val right = animateFloatAsState((drawn.count - 1 - mine).toFloat(), tween(600), label = "right")
    val other = animateFloatAsState(if (drawn.oneWay) 0f else drawn.count.toFloat(), tween(600), label = "other")
    val moving by remember { derivedStateOf { !Intro.playing && speed.value > 0.5f } }
    if (moving) LaunchedEffect(Unit) {
        var last = withFrameNanos { it }
        while (true) withFrameNanos {
            gone = (gone + (it - last) / 1e9f * speed.value / 3.6f) % 12
            ms = (ms + (it - last) / 1e6f) % 600_000
            last = it
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        val px = density
        withTransform({ translate(size.width / 2, (size.height - 720 * px) / 2 + middle * px); scale(px * zoom, px * zoom, Offset.Zero) }) {
            val near = -2.8f
            val far = 60f
            val top = road(0f, far).y
            val bottom = road(0f, near).y
            fun fade(color: Color, most: Float) = Brush.verticalGradient(0f to color.copy(alpha = 0f), 0.35f to color.copy(alpha = most * 0.6f), 0.8f to color.copy(alpha = most * 0.88f), 1f to color.copy(alpha = if (plate == null) most else 0f), startY = top, endY = bottom)
            val lane = Path().apply {
                road(-1.75f, far).let { moveTo(it.x, it.y) }
                for ((a, b) in listOf(1.75f to far, 1.75f to near, -1.75f to near)) road(a, b).let { lineTo(it.x, it.y) }
                close()
            }
            drawPath(lane, fade(if (night) Color(0xFF6B7079) else Color.White, if (night) 0.5f else 0.75f))
            val shine = rainbow.value
            if (shine > 0) {
                // Bands lie on the road, so they are long near the car and short far away, and flow towards it
                val steps = 40
                val bands = Array(steps + 1) { n ->
                    val y = top + (bottom - top) * n / steps
                    // Clear at the horizon, and below the car where the keys follow at once
                    val clear = (n / 5f).coerceAtMost(1f) * if (plate == null) 1f else ((steps - n) / 8f).coerceAtMost(1f)
                    n / steps.toFloat() to Color.hsv((0.62f * ln(roadDepth(y)) + ms / 1900).mod(1f) * 360, 0.92f, 1f, clear * shine * (if (night) 0.8f else 0.85f))
                }
                drawPath(lane, Brush.verticalGradient(*bands, startY = top, endY = bottom))
            }
            val edge = lerp(tone, Color(0xFF2F6BFF), shine)
            for (side in listOf(-1.75f, 1.75f)) {
                drawLine(fade(edge, 0.22f), road(side, far), road(side, near), 14f)
                drawLine(fade(edge, 1f), road(side, far), road(side, near), 3.4f)
            }
            // Broken lines, 4 metres long and 12 apart, run past at the real speed
            fun broken(side: Float, color: Color, most: Float, long: Float = 4f) {
                var at = near - gone
                while (at < 48) {
                    // They fade in ahead of the car, clear of the buttons in the corners
                    if (at > 1) drawLine(color.copy(alpha = most * (1 - at / 48) * ((at - 1) / 4).coerceAtMost(1f)), road(side, at), road(side, at + long), 3f)
                    at += 12
                }
            }
            fun solid(side: Float, color: Color, most: Float) = drawLine(fade(color, most), road(side, far), road(side, near), 3f)
            val line = if (night) Color(0xFFE8ECF2) else Color.White
            if (known.value < 1) for (side in listOf(-5.25f, 5.25f)) broken(side, p.ink, 0.4f * (1 - known.value))
            if (known.value > 0) {
                val wide = if (plate == null) LANE else LANE_IN_STRIP
                val canvas = drawContext.canvas
                canvas.saveLayer(Rect(-2000f, -1000f, 2000f, 1000f), Paint())
                val l = -1.75f - wide * left.value
                val r = 1.75f + wide * right.value
                // Beyond the middle line come the lanes of the others, on the same asphalt
                val end = r + wide * other.value
                val asphalt = Path().apply {
                    road(l - 0.5f, far).let { moveTo(it.x, it.y) }
                    for ((x, y) in listOf(end + 0.5f to far, end + 0.5f to near, l - 0.5f to near)) road(x, y).let { lineTo(it.x, it.y) }
                    close()
                }
                drawPath(asphalt, fade(if (night) Color(0xFF3A3E46) else Color(0xFF8B94A1), (if (night) 0.5f else 0.42f) * known.value))
                for (n in 1..6) {
                    broken(-1.75f - wide * n, line, known.value * (left.value - n).coerceIn(0f, 1f), 7f)
                    broken(1.75f + wide * n, line, known.value * (right.value - n).coerceIn(0f, 1f), 7f)
                }
                if (left.value > 0.5f) solid(l, line, 0.95f * known.value)
                if (other.value > 0.05f) {
                    for (x in listOf(0.25f, 0.6f)) solid(r + x, RoadYellow, 0.85f * known.value * other.value.coerceAtMost(1f))
                    for (n in 1..6) broken(r + wide * n, line, 0.6f * known.value * (other.value - n).coerceIn(0f, 1f))
                    solid(end, line, 0.5f * known.value)
                } else if (right.value > 0.5f) solid(r, line, 0.95f * known.value)
                // On the first page they end before the map and the gauge, whose text they would run through
                if (plate == null) {
                    val shown = listOf(Color.Transparent, Color.Black)
                    drawRect(Brush.horizontalGradient(shown, -340f, -250f), Offset(-2000f, -1000f), Size(2000f, 2000f), blendMode = BlendMode.DstIn)
                    drawRect(Brush.horizontalGradient(shown.reversed(), 200f, 285f), Offset(0f, -1000f), Size(2000f, 2000f), blendMode = BlendMode.DstIn)
                }
                canvas.restore()
            }
            if (burn.value > 0) for (n in 0 until 12) {
                val side = (if (n % 2 == 0) 1 else -1) * (2.3f + n * 7 % 5 * 0.8f)
                val at = 40 - (ms * 0.07f + n * 13.7f).mod(42f)
                drawLine(Color(0xFF9DB0FF).copy(alpha = 0.75f * burn.value * (1 - at / 42).coerceIn(0f, 1f)), road(side, at), road(side, at + 3 + 3 * burn.value), 3f)
            }
        }
    }
    // Its light on the ground would turn the rainbow brown
    CarBehind((if (night) 0.8f else 0.6f) * (1 - 0.8f * rainbow.value), middle, zoom)
    if (plate != null) PlateOnCar(plate, Modifier.align(Alignment.Center).offset(y = (middle - 360 + PLATE_Y * zoom).dp).requiredSize((PLATE_WIDE * zoom).dp, (PLATE_HIGH * zoom).dp))
    val brake = animateFloatAsState(if (accel < -0.6) 1f else 0f, tween(220), label = "brake")
    Canvas(Modifier.fillMaxSize()) { tailLights(brake.value, middle, zoom) }
    Canvas(Modifier.fillMaxSize()) {
        if (burn.value < 0.05f) return@Canvas
        // The model has a pipe on the right only; one on each side looks more like a boost
        for (x in listOf(-52f, 52f)) {
            val pipe = center + Offset(x * zoom, middle - 360 + 122 * zoom) * density
            val unit = zoom * density
            val power = burn.value * (0.9f + 0.1f * sin(ms * 0.03f + x))
            val light = pipe + Offset(x * 0.1f, 34f) * unit
            drawCircle(Brush.radialGradient(listOf(NitroLight.copy(alpha = 0.5f * power), NitroLight.copy(alpha = 0f)), light, 74 * unit), 74 * unit, light)
            // The flame needs something to come out of
            drawOval(Color(0xFF8D939E).copy(alpha = burn.value), pipe - Offset(8.5f, 5f) * unit, Size(17f, 9f) * unit)
            drawOval(Color(0xFF101114).copy(alpha = burn.value), pipe - Offset(7f, 3.8f) * unit, Size(14f, 7f) * unit)
            // Both lean outwards as they come nearer; each burns in its own time
            flame(fire, pipe, 90f - x * 0.2f, 0.36f * unit, 0.4f * unit, power, ms + (x + 52) * 4)
        }
    }
}

@Composable
fun BoxScope.CarBehind(glow: Float, middle: Float = ROAD_MIDDLE, zoom: Float = 1f) {
    val config by Car.config.collectAsState()
    val picture = Modifier.align(Alignment.Center).offset(y = (middle - 360).dp).requiredSize((VIEW * zoom).dp, (VIEW * 0.7f * zoom).dp)
    Image(painterResource(R.drawable.glow_behind), null, picture, contentScale = ContentScale.FillBounds, alpha = glow, colorFilter = ColorFilter.tint(config.glow.of(dark)))
    Image(painterResource(R.drawable.car_behind), "รถของฉัน", picture, contentScale = ContentScale.FillBounds)
}

/** Lights up the rear lamps of [CarBehind]; places measured in the picture. */
fun DrawScope.tailLights(power: Float, middle: Float = ROAD_MIDDLE, zoom: Float = 1f) {
    if (power <= 0f) return
    fun at(x: Float, y: Float) = center + Offset((x - 0.5f) * VIEW * zoom, (y - 0.5f) * VIEW * 0.7f * zoom + middle - 360) * density
    for ((spot, far) in listOf(at(0.408f, 0.597f) to 62f, at(0.592f, 0.597f) to 62f, at(0.5f, 0.481f) to 26f)) {
        val r = far * zoom * density
        withTransform({ scale(1f, 0.62f, spot) }) {
            drawCircle(Brush.radialGradient(0f to Color(0xFFFF5A40).copy(alpha = 0.95f * power), 0.3f to Color(0xFFFF1E10).copy(alpha = 0.55f * power), 1f to Color(0x00FF1E10), center = spot, radius = r), r, spot)
        }
    }
}

/** Widely spaced capitals, for the name of the car. */
@Composable
fun Wide(text: String, size: Int) = BasicText(text, maxLines = 1, style = TextStyle(color = colors.ink, fontSize = size.sp, fontWeight = FontWeight(300), fontFamily = Anuphan, letterSpacing = 10.sp))

private const val ROAD_MIDDLE = 396f

/** Width of the lanes beside the car's own, in metres; less than real, so that a narrow strip still shows them all. */
private const val LANE = 3.2f
private const val LANE_IN_STRIP = 1.9f
private val RoadYellow = Color(0xFFF5C02E)

/** The lane the car is drawn in, counted from the left: the left one of two, otherwise next to it. */
fun laneOf(count: Int) = if (count <= 2) 0 else 1

// The place for the plate between the lamps in the picture of [CarBehind], from its middle
private const val PLATE_Y = 67f
private const val PLATE_WIDE = 45f
private const val PLATE_HIGH = 19f

@Composable
private fun Dock(visit: Int, onPage: (Page) -> Unit, onKey: (Int) -> Unit, modifier: Modifier) {
    val c = LocalContext.current
    val shape = RoundedCornerShape(24.dp)
    val back = if (dark) listOf(lerp(Color(0xFF1A212C), colors.accent, 0.22f), lerp(Color(0xFF0E131B), colors.accent, 0.1f)) else listOf(Color(0xFFFBFCFD), Color(0xFFD5DDE6))
    Row(
        modifier.fillMaxWidth().height(122.dp).background(Brush.verticalGradient(back), shape)
            .border(1.dp, if (dark) Color(0x2AFFFFFF) else Color(0x1A000000), shape).padding(horizontal = 22.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Car.config.collectAsState().value.keys.forEachIndexed { i, key ->
            key(i, key) { HomeKeyView(key, { onKey(i) }) { useKey(c, key, onPage) } }
        }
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

fun keyTitle(c: Context, key: String) = HomeKey.entries.find { it.name == key }?.title ?: appLabel(c, key) ?: "แอปถูกลบ"

private fun useKey(c: Context, key: String, onPage: (Page) -> Unit) {
    when (HomeKey.entries.find { it.name == key }) {
        HomeKey.PHONE -> Launch.phone(c)
        HomeKey.ASSISTANT -> Launch.assistant(c)
        HomeKey.GAUGE -> onPage(Page.GAUGE)
        HomeKey.CAR -> onPage(Page.CAR)
        null -> Launch.app(c, key)
    }
}

/** A key that the user can give another job by holding it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeKeyView(key: String, hold: () -> Unit, tap: () -> Unit) {
    val c = LocalContext.current
    val own = HomeKey.entries.find { it.name == key }
    val icon by produceState<ImageBitmap?>(null, key) {
        if (own == null) value = withContext(Dispatchers.IO) { runCatching { c.packageManager.getApplicationIcon(key).toBitmap(144, 144).asImageBitmap() }.getOrNull() }
    }
    Column(
        Modifier.width(86.dp).height(108.dp).clip(RoundedCornerShape(16.dp)).combinedClickable(onClick = tap, onLongClick = hold),
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        if (own != null) KeyFace(own.icon, Color(own.color))
        else Box(Modifier.size(60.dp).tile(Color.Transparent, 14.dp), Alignment.Center) { icon?.let { Image(it, null, Modifier.fillMaxSize()) } }
        T(keyTitle(c, key), 16, Modifier.padding(top = 4.dp))
    }
}

/** Gives a key at the bottom of the first page another job; without [index] it first asks which key. */
@Composable
fun HomeKeysSheet(index: Int?, pick: (Slot) -> Unit, close: () -> Unit) {
    val c = LocalContext.current
    val keys = Car.config.collectAsState().value.keys
    var chosen by remember { mutableStateOf(index) }
    val at = chosen
    // A choice closes the sheet, so the next question must be asked in the same breath
    if (at == null) Sheet(
        "จะเปลี่ยนปุ่มไหน (กดค้างที่ปุ่มในหน้าแรกก็ได้)",
        keys.mapIndexed { i, key -> Choice("ปุ่มที่ ${i + 1}: ${keyTitle(c, key)}", null, false) { chosen = i } },
        { if (chosen == null) close() }, 2,
    ) else Sheet(
        "ปุ่มที่ ${at + 1} ให้เปิดอะไร",
        listOf(Choice("เลือกแอปโปรด", R.drawable.ic_layout_grid, false) { pick(Slot.entries[Slot.KEY1.ordinal + at]) }) +
            HomeKey.entries.map { Choice(it.title, it.icon, keys[at] == it.name) { Car.edit { old -> old.copy(keys = old.keys.toMutableList().also { k -> k[at] = it.name }) } } },
        close, 2,
    )
}

@Composable
private fun KeyFace(icon: Int, color: Color) =
    Box(Modifier.size(60.dp).tile(color, 14.dp).background(Brush.verticalGradient(listOf(Color(0x33FFFFFF), Color(0x1A000000)))), Alignment.Center) { Icon(icon, 34, Color.White) }

@Composable
private fun DockKey(icon: Int, text: String, color: Color, onClick: () -> Unit) = Column(
    Modifier.width(86.dp).height(108.dp).tile(Color.Transparent, onClick = onClick), Arrangement.Center, Alignment.CenterHorizontally,
) {
    KeyFace(icon, color)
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
