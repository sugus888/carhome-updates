package app.carhome

import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.draw.drawWithCache
import android.graphics.Bitmap
import kotlinx.coroutines.launch
import kotlinx.coroutines.MainScope
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.CompositingStrategy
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
import kotlin.math.tan
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

/** Width of the picture of the car, and how far below the middle of the car the road is in it. */
private const val VIEW = 750f
private const val GROUND = -0.74f

val Weekdays = listOf("จันทร์", "อังคาร", "พุธ", "พฤหัสบดี", "ศุกร์", "เสาร์", "อาทิตย์")
val Months = listOf(
    "มกราคม", "กุมภาพันธ์", "มีนาคม", "เมษายน", "พฤษภาคม", "มิถุนายน",
    "กรกฎาคม", "สิงหาคม", "กันยายน", "ตุลาคม", "พฤศจิกายน", "ธันวาคม",
)
private const val BAR_MAX = 170

/** How far along the arc a full Acc or Dcc reaches. */
private const val PUSH_KMH = 45

/** Stays true through a short stop, by the same rule the trip uses, so the page does not flip in slow traffic. */
fun isDriving(was: Boolean, drive: Drive) = drive.speedKmh > 0 || was && drive.gps && drive.stillMs < TripTracker.MIN_STOP_MS

/** The short way round from one heading to another, -180 to 180. */
fun shortTurn(from: Float, to: Float): Float = ((to - from) % 360 + 540) % 360 - 180

val dark @Composable get() = colors.bg == Color.Black

/** The place of the phone's map on the first page, in the page's own units: this wide, and down to the keys. */
const val PHONE_WIDE = 576
const val PHONE_BOTTOM = 118

/** Height of the phone's own row of icons at the foot of its picture. */
private const val PHONE_ICONS = 92

/**
 * How much of the phone's map shows, 0 to 1, [right] from the right edge of its place and [up] from the lower one, both in dp.
 * The map melts into the road early, the phone's row of icons only near the very end: they are to be read and touched.
 * From the one to the other the edge runs in a curve, without a step.
 */
fun phoneShows(right: Float, up: Float): Float {
    val t = ((up - PHONE_ICONS) / 90f).coerceIn(0f, 1f)
    val f = right / (80 + 110 * t * t * (3 - 2 * t))
    val side = when {
        f >= 1 -> 1f
        f > 0.65f -> 0.8f + (f - 0.65f) / 0.35f * 0.2f
        f > 0.25f -> 0.2f + (f - 0.25f) / 0.4f * 0.6f
        else -> f / 0.25f * 0.2f
    }
    return side * (up / 12).coerceIn(0f, 1f)
}

/** Opens the picture towards what lies beneath it, [PHONE_WIDE] from the left and from [top] down, with soft edges where the map meets the page. */
private fun Modifier.phoneHole(top: Float) = graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithCache {
    val high = (size.height - PHONE_BOTTOM.dp.toPx() - top.dp.toPx()).coerceAtLeast(1f)
    // Soft as it is, a small picture of the hole will do, made once: the road above it is drawn anew with every frame
    val w = PHONE_WIDE / 4
    val h = (high.toDp().value / 4).toInt().coerceAtLeast(2)
    val hole = Bitmap.createBitmap(IntArray(w * h) { i ->
        val down = (i / w + 0.5f) * 4
        val shows = phoneShows((w - 1 - i % w) * 4f, (h - 1 - i / w) * 4f) * if (top > 0) (down / 15).coerceIn(0f, 1f) else 1f
        (shows * 255).roundToInt() shl 24
    }, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
    val at = IntOffset(0, top.dp.toPx().roundToInt())
    val to = IntSize(PHONE_WIDE.dp.toPx().roundToInt(), high.roundToInt())
    onDrawWithContent {
        drawContent()
        drawImage(hole, dstOffset = at, dstSize = to, blendMode = BlendMode.DstOut, filterQuality = FilterQuality.Low)
    }
}

/**
 * The first page, which needs no phone and no internet: map on the left, the car in its lane, the speed on the right.
 * With [phone] the phone's map shows through in the place of our own, from that far below the upper edge: 0 once the phone draws
 * high enough. The clock goes to the right then, and the road makes room.
 */
@Composable
fun HomePage(web: WebPages?, visit: Int, phone: Float? = null, pick: (Slot) -> Unit, onPage: (Page) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val aside = if (phone == null) 0f else PHONE_WIDE + 130 - maxWidth.value / 2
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
    var spotOpen by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var placeOpen by remember { mutableStateOf<Goal?>(null) }
    val guide by Guide.now.collectAsState()
    var keyOpen by remember { mutableStateOf<Int?>(null) }
    val speed = smoothSpeed(drive)
    KeepWeatherFresh(drive.gps)

    Box(if (phone == null) Modifier.fillMaxSize() else Modifier.fillMaxSize().phoneHole(phone)) { Road(tone, speed, drive.accel, pace == Pace.OVER, config.plate, aside) }
    if (phone != null) Unit
    else if (config.traffic && web != null) TrafficMap(web, drive, Modifier.padding(start = 22.dp, top = 146.dp).size(404.dp, 356.dp))
    else RoadMap(drive, Modifier.width(560.dp).height(600.dp), Car.cameras.collectAsState().value, guide = guide)

    val now = clock()
    val day = "วัน${Weekdays[now.dayOfWeek.value - 1]} ${now.dayOfMonth} ${Months[now.monthValue - 1]}${ProvinceNames[provinceHere()]?.let { " · $it" } ?: ""}"
    if (phone == null) Column(Modifier.padding(38.dp, 28.dp)) {
        Big(now.hhmm(), 66, 200)
        T(day, 20, Modifier.padding(top = 2.dp), colors.sub)
    } else Column(Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 28.dp), horizontalAlignment = Alignment.End) {
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusLine(Modifier)
            Big(now.hhmm(), 46, 300)
        }
        T(day, 17, Modifier.offset(y = (-4).dp), colors.sub)
    }
    if (phone == null) Box(Modifier.padding(start = 442.dp, top = 196.dp)) { LimitSign(limit) { limitOpen = true } }
    if (phone == null) StatusLine(Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 28.dp))
    val dial = Modifier.align(Alignment.TopEnd).padding(top = if (phone == null) 42.dp else 84.dp, end = if (phone == null) 28.dp else 44.dp).size(400.dp, 356.dp)
    SpeedGauge(drive, speed, limit, dial, figure = middleOf(drive) != Middle.SPEED) { onPage(Page.TRIP) }
    GaugeMiddle(drive, speed, tooFastAtCamera(drive, limit), dial) { spotOpen = true }
    // In the corner of the gauge, and above it to be touched
    if (phone != null) Box(Modifier.align(Alignment.TopEnd).padding(top = 88.dp, end = 6.dp)) { LimitSign(limit, small = true) { limitOpen = true } }
    // Only from the top: the same padding below as well would leave no height at all
    val told by Phone.turn.collectAsState()
    // The phone goes first: it knows the traffic
    val turn = told ?: guide?.turn
    // Above the road, where the eyes are; while it fades out it still shows the last turn
    val lastTurn = remember { arrayOf(turn) }.also { if (turn != null) it[0] = turn }[0]
    AnimatedVisibility(turn != null, if (phone == null) Modifier.align(Alignment.TopCenter).padding(top = 18.dp, end = 44.dp) else Modifier.padding(start = (PHONE_WIDE + 8).dp, top = 46.dp), fadeIn(tween(300)) + scaleIn(tween(300), 0.8f), fadeOut(tween(250)) + scaleOut(tween(250), 0.8f)) {
        lastTurn?.let { TurnTop(it, told != null, if (phone == null) Modifier.size(410.dp, 140.dp) else Modifier.size(300.dp, 122.dp), large = phone == null) }
    }
    // With the phone's map in sight it is the one to ask, except for a drive that has begun without it
    if (phone == null || guide != null) PlaceCards(Modifier.align(Alignment.TopEnd).padding(top = if (phone == null) 394.dp else 414.dp, end = 36.dp).size(372.dp, if (phone == null) 118.dp else 98.dp)) { placeOpen = it }
    // The foot of the phone's picture has keys of its own
    if (phone == null) Row(Modifier.align(Alignment.BottomStart).padding(18.dp, 126.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Chip(R.drawable.ic_plus, "กล้อง") { spotOpen = true }
        LinkChip(Modifier) { onPage(Page.LINK) }
        if (web != null) Chip(R.drawable.ic_road, "จราจร", on = config.traffic) { Car.edit { it.copy(traffic = !it.traffic) } }
    }
    // Over the road, where it is seen at once; it is only there while parked
    UpdateChip(drive.speedKmh <= 0, Modifier.align(Alignment.BottomCenter).padding(bottom = 146.dp))
    Row(Modifier.align(Alignment.BottomEnd).padding(18.dp, 122.dp), verticalAlignment = Alignment.CenterVertically) {
        // Leftmost, so that the other keys stay put when it goes: it is of use only while parked
        if (drive.speedKmh < 1) Column(
            Modifier.width(80.dp).height(84.dp).clip(RoundedCornerShape(16.dp)).clickable { onPage(Page.PET) }, Arrangement.Center, Alignment.CenterHorizontally,
        ) {
            KeyFace(R.drawable.ic_paw, Color(0xFFB4637A))
            T("ฝากน้อง", 16, Modifier.padding(top = 4.dp))
        } else if (phone != null) Column(
            Modifier.width(80.dp).height(84.dp).clip(RoundedCornerShape(16.dp)).clickable { spotOpen = true }, Arrangement.Center, Alignment.CenterHorizontally,
        ) {
            KeyFace(R.drawable.ic_plus, colors.accent)
            T("กล้อง", 16, Modifier.padding(top = 4.dp))
        }
        config.keys.forEachIndexed { i, key ->
            key(i, key) { HomeKeyView(key, { keyOpen = i }) { useKey(c, key, onPage) } }
        }
        Box(Modifier.size(68.dp).tile(Color.Transparent) { showVolume(c) }, Alignment.Center) { Icon(R.drawable.ic_volume, 30, colors.ink, "ระดับเสียง") }
    }

    Dock(visit, Modifier.align(Alignment.BottomCenter).graphicsLayer { translationY = (1 - Intro.ramp(0.45f, 0.7f)) * size.height * 1.3f }.padding(BAR_AWAY)) { menuOpen = true }
    TooFastGlow(tooFastAtCamera(drive, limit))
    if (spotOpen) {
        BackHandler { spotOpen = false }
        CameraSheet { spotOpen = false }
    }
    if (limitOpen) {
        BackHandler { limitOpen = false }
        LimitSheet(4) { limitOpen = false }
    }
    placeOpen?.let { PlaceSheet(it) { placeOpen = null } }
    keyOpen?.let { at ->
        BackHandler { keyOpen = null }
        HomeKeysSheet(at, pick) { keyOpen = null }
    }
    if (menuOpen) MainMenu(4) { menuOpen = false }
    IntroCover()
}

fun showVolume(c: Context) =
    c.getSystemService(AudioManager::class.java).adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)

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

/** The weather, as a part of [StatusLine]. */
@Composable
fun WeatherLine(ink: Color) {
    val w = WeatherSource.now.collectAsState().value ?: return
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (w.tempC != null) Fact(skyIcon(w.code, dark), ink, "${w.tempC.roundToInt()}°", ink)
        if (w.rainPct != null) Fact(R.drawable.ic_droplet, colors.accent, "${w.rainPct}%", ink)
        if (w.pm25 != null) {
            val steps = if (dark) listOf(0xFF6DB8FF, 0xFF6FDC7A, 0xFFFFE03B, 0xFFFFA040, 0xFFFF6A60) else listOf(0xFF1D66AE, 0xFF2A7332, 0xFF7D6000, 0xFFA85000, 0xFFB51F28)
            Fact(R.drawable.ic_wind, colors.accent, "PM ${w.pm25.roundToInt()}", Color(steps[pmStep(w.pm25)]))
        }
    }
}

@Composable
private fun Fact(icon: Int, iconColor: Color, value: String, valueColor: Color) =
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, 20, iconColor)
        T(value, 17, color = valueColor, weight = 600)
    }

/** What stands in the middle of the gauge: the speed, until something ahead matters more. */
private enum class Middle { SPEED, CAMERA, LOWER }

/** The camera only within its last kilometre: the speed would be away for minutes otherwise. */
private fun middleOf(drive: Drive) = when {
    drive.camera != null && drive.camera.metres <= CameraStage.NEAR.withinM -> Middle.CAMERA
    drive.lower != null -> Middle.LOWER
    else -> Middle.SPEED
}

/** The speed, with a small sign below it for a camera further away; close to that, or with a lower limit ahead, a round sign takes its place, and the speed moves to the hand of the gauge. */
@Composable
private fun GaugeMiddle(drive: Drive, speed: State<Float>, fast: Boolean, modifier: Modifier, onCamera: () -> Unit) = Box(modifier) {
    val what = middleOf(drive)
    // While they fade out, the signs still show what they were for
    val camera = remember { arrayOf(drive.camera) }.also { if (drive.camera != null) it[0] = drive.camera }[0]
    val lower = remember { arrayOf(drive.lower) }.also { if (drive.lower != null) it[0] = drive.lower }[0]
    AnimatedContent(
        what, Modifier.offset(100.dp, 84.dp).size(220.dp, 176.dp),
        transitionSpec = { (fadeIn(tween(350)) + scaleIn(tween(350), 0.7f)) togetherWith (fadeOut(tween(200)) + scaleOut(tween(200), 0.7f)) },
        contentAlignment = Alignment.Center, label = "middle",
    ) { now ->
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            when {
                now == Middle.CAMERA && camera != null -> {
                    val strong = cameraBlink(drive.camera)
                    val (back, ink) = cameraColors(camera, fast)
                    RoundAhead(camera.icon, camera.away, if (camera.camera.mobile) "ด่านลอย" else "กล้อง", back, ink, camera.left, { strong }, onCamera)
                }
                now == Middle.LOWER && lower != null -> RoundAhead(R.drawable.ic_gauge, "${lower.kmh}", "อีก ${lower.metres} ม.", colors.near, colors.bg, null, { 1f }, null)
                now == Middle.SPEED -> {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        SpeedNumber(speed, drive.gps, 100, 500)
                        if (!drive.gps) T("กำลังหา GPS", 19, color = colors.sub)
                    }
                    val far = drive.camera
                    if (far != null) Row(
                        Modifier.align(Alignment.BottomCenter).offset(y = 24.dp).height(38.dp).tile(AlertRed, 19.dp, onCamera).padding(horizontal = 14.dp),
                        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
                    ) {
                        Icon(far.icon, 24, Color.White)
                        T(far.away, 21, color = Color.White, weight = 700)
                    }
                }
            }
        }
    }
}

/** What comes, as a round sign that fills the gauge; the ring around it runs out with [left], from 1 to 0. */
@Composable
private fun RoundAhead(icon: Int, large: String, small: String, back: Color, ink: Color, left: Float?, strong: () -> Float, onClick: (() -> Unit)?) = Box(Modifier.size(176.dp), Alignment.Center) {
    val track = colors.ink.copy(alpha = 0.2f)
    val ring = colors.ink
    if (left != null) Canvas(Modifier.fillMaxSize()) {
        val line = 6.dp.toPx()
        val box = Size(size.width - line, size.height - line)
        drawArc(track, 0f, 360f, false, Offset(line / 2, line / 2), box, style = Stroke(line))
        drawArc(ring, -90f, -360 * left, false, Offset(line / 2, line / 2), box, style = Stroke(line, cap = StrokeCap.Round))
    }
    Column(Modifier.size(156.dp).graphicsLayer { alpha = strong() }.tile(back, 78.dp, onClick), Arrangement.Center, Alignment.CenterHorizontally) {
        Icon(icon, 52, ink)
        T(large, 38, color = ink, weight = 700)
        T(small, 19, color = ink, weight = 600)
    }
}

/**
 * An arc from 0 at the lower right round to 170 at the upper left. The colours are those of [speedColor].
 * [figure] puts the speed at the hand as well, for while a sign has the middle. [small] is for the strip: without what stands further down.
 */
@Composable
fun SpeedGauge(drive: Drive, speed: State<Float>, limit: Limit?, modifier: Modifier, small: Boolean = false, figure: Boolean = false, onClick: () -> Unit) {
    val night = dark
    val shown by remember { derivedStateOf { speed.value.roundToInt() } }
    val tone = speedTone(shown).second
    val flash = tone.alpha
    val push by animateFloatAsState(accelShare(drive.accel), Glide, label = "push")
    val measurer = rememberTextMeasurer(16)
    val p = colors
    val line = colors.ink.copy(alpha = 0.9f)
    val best = drive.topKmh.roundToInt().coerceAtMost(BAR_MAX)
    Canvas(modifier.tile(Color.Transparent, 40.dp, onClick)) {
        val px = density
        val at = speed.value.coerceIn(0f, BAR_MAX.toFloat())
        val zoom = if (small) size.width / 335 else px
        val more = if (small) 1.3f else 1f
        withTransform({ scale(zoom, zoom, Offset.Zero); if (small) translate(-58f, 6f) }) {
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
            // In the strip Acc and Dcc run along the arc from the present speed: ahead of it while speeding up, back in red while braking
            if (small && abs(push) > 0.03f) {
                val to = (at + push * PUSH_KMH).coerceIn(-8f, BAR_MAX.toFloat())
                val i = q - 16
                drawArc(if (push < 0) SignRed else tone, angle(at), angle(to) - angle(at), false, middle - Offset(i, i), Size(2 * i, 2 * i), style = Stroke(11f, cap = StrokeCap.Round))
            }
            // Numbers this close would touch; the present speed goes first, then the limit, then the highest
            val apart = if (small) 19 else 12
            // At the hand only while a sign has the middle
            val here = if (!figure || at < 0.5f) null else at.roundToInt()
            fun taken(v: Int) = here != null && abs(v - here) <= apart
            fun touch(a: Int, b: Int) = abs(a - b) <= apart
            for (v in listOf(0, 60, 120, BAR_MAX)) {
                drawLine(line, spot(v.toFloat(), r - 5), spot(v.toFloat(), r + 7), 3.5f)
                if ((limit == null || abs(v - limit.kmh) > apart) && (best < 5 || abs(v - best) > apart) && !taken(v)) label(measurer, "$v", spot(v.toFloat(), r + 25), 21f * more, p.ink, 500)
            }
            // The highest speed of this trip, left standing like the hand of a maximum thermometer
            if (best >= 5) {
                drawLine(p.near, spot(best.toFloat(), r - 22), spot(best.toFloat(), r + 9), 6f, StrokeCap.Round)
                if (!taken(best) && (limit == null || !touch(best, limit.kmh))) label(measurer, "$best", spot(best.toFloat(), r + 27), 21f * more, p.near, 700)
            }
            if (limit != null) {
                drawLine(SignRed, spot(limit.kmh.toFloat(), r - 22), spot(limit.kmh.toFloat(), r + 9), 6f, StrokeCap.Round)
                if (!taken(limit.kmh)) label(measurer, "${limit.kmh}", spot(limit.kmh.toFloat(), r + 27), 23f * more, p.ink, 700)
            }
            // The speed right now, on top of the others
            if (at >= 0.5f) {
                drawLine(p.bg, spot(at, r - 25), spot(at, r + 11), 9f, StrokeCap.Round)
                drawLine(p.ink, spot(at, r - 25), spot(at, r + 11), 5f, StrokeCap.Round)
                if (here != null) label(measurer, "$here", spot(at, r + 31), 28f, tone.copy(alpha = 1f), 700)
            }

            if (small) return@withTransform
            // Below the end of the arc and its 0, so that they never touch
            accelBar(push, Offset(middle.x - 88, 309f), Size(176f, 15f), p.ink.copy(alpha = 0.22f), tone, p.ink)
            label(measurer, "Dcc −", Offset(middle.x - 120, 317f), 19f, if (push < -0.05f) SignRed else p.sub, 600)
            label(measurer, "+ Acc", Offset(middle.x + 120, 317f), 19f, if (push > 0.05f) tone else p.sub, 600)
        }
    }
}

/** The camera that design/car/car.py rendered the picture car_behind with, so that the road fits the car. */
private const val BEHIND_AWAY = 8f
internal const val BEHIND_UP = 17.0

/** Where a spot on the road, [side] metres to the right and [ahead] of the car, is seen from the middle of its picture. */
private fun straight(side: Float, ahead: Float): Offset {
    val c = cos(Math.toRadians(BEHIND_UP)).toFloat()
    val s = sin(Math.toRadians(BEHIND_UP)).toFloat()
    val depth = BEHIND_AWAY + ahead * c - GROUND * s
    return Offset(side / depth, (-ahead * s - GROUND * c) / depth) * VIEW
}

@Composable
private fun BoxScope.Road(tone: Color, speed: State<Float>, accel: Double, boost: Boolean, plate: Plate, aside: Float) {
    SkyAndGround()
    Box(Modifier.fillMaxSize().offset(x = aside.dp)) { CarOnRoad(tone, speed, accel, boost, ROAD_MIDDLE, 1f, plate, strip = false, calm = aside != 0f) }
    WeatherInFront(strip = false)
    // The road ends softly above the keys, which have no background of their own
    val floor = if (dark) Color(0xFF15171A) else Color(0xFFC6CED7)
    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(190.dp).background(Brush.verticalGradient(0f to floor.copy(alpha = 0f), 0.35f to floor.copy(alpha = 0.92f), 1f to floor)))
}

/** How far from the camera the road is that shows at height [y]; turns the y of [straight] around. */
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
    SkyOverPicture()
    CarOnRoad(tone, speed, accel, boost, middle, zoom, config.plate, strip = true)
    WeatherInFront(strip = true)
}

/**
 * The car from behind on a road that moves with it. The lanes are only for looks: nothing here sees the real ones.
 * While [boost] is on, fire comes out of the exhaust, streaks fly past and the road turns into a rainbow.
 * The road bends as the one ahead does, and the car turns with it but stays upright.
 * In the [strip] the road also ends softly below the car, because there the keys follow at once.
 */
@Composable
private fun BoxScope.CarOnRoad(tone: Color, speed: State<Float>, accel: Double, boost: Boolean, middle: Float, zoom: Float, plate: Plate, strip: Boolean, calm: Boolean = strip) {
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
    val drive by Car.drive.collectAsState()
    // Sharper than a tight junction would lead the road out of the picture
    val bend = animateFloatAsState(drive.bend.coerceIn(-0.009f, 0.009f), tween(900), label = "bend")
    val facing = animateFloatAsState(carTurn(drive.bend), tween(900), label = "facing")
    val moving by remember { derivedStateOf { !Intro.playing && speed.value > 0.5f } }
    if (moving) LaunchedEffect(Unit) {
        var last = withFrameNanos { it }
        while (true) {
            // Beside the phone's video this runs for hours: fewer pictures a second keep the box cool
            delay(if (calm) 45 else 28)
            withFrameNanos {
                gone = (gone + (it - last) / 1e9f * speed.value / 3.6f) % 12
                ms = (ms + (it - last) / 1e6f) % 600_000
                last = it
            }
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        val px = density
        withTransform({ translate(size.width / 2, (size.height - 720 * px) / 2 + middle * px); scale(px * zoom, px * zoom, Offset.Zero) }) {
            val near = -2.8f
            val far = 60f
            val k = bend.value
            // Straight on below the car as it stands, and curved from there on
            val aim = tan(Math.toRadians(facing.value.toDouble())).toFloat()
            fun road(side: Float, ahead: Float) = straight(side + aim * ahead + (if (ahead > 0) k * ahead * ahead / 2 else 0f), ahead)
            /** A line along the road, in steps that are short where the picture is large. */
            fun along(side: Float, path: Path = Path(), back: Boolean = false): Path {
                val stops = if (back) CURVE.reversed() else CURVE
                for (a in stops) road(side, a).let { if (path.isEmpty) path.moveTo(it.x, it.y) else path.lineTo(it.x, it.y) }
                return path
            }
            val top = road(0f, far).y
            val bottom = road(0f, near).y
            fun fade(color: Color, most: Float) = Brush.verticalGradient(0f to color.copy(alpha = 0f), 0.35f to color.copy(alpha = most * 0.6f), 0.8f to color.copy(alpha = most * 0.88f), 1f to color.copy(alpha = if (strip) 0f else most), startY = top, endY = bottom)
            val lane = along(1.75f, along(-1.75f), back = true).apply { close() }
            drawPath(lane, fade(if (night) Color(0xFF6B7079) else Color.White, if (night) 0.5f else 0.75f))
            val shine = rainbow.value
            if (shine > 0) {
                // Bands lie on the road, so they are long near the car and short far away, and flow towards it
                val steps = 40
                val bands = Array(steps + 1) { n ->
                    val y = top + (bottom - top) * n / steps
                    // Clear at the horizon, and below the car where the keys follow at once
                    val clear = (n / 5f).coerceAtMost(1f) * if (!strip) 1f else ((steps - n) / 8f).coerceAtMost(1f)
                    n / steps.toFloat() to Color.hsv((0.62f * ln(roadDepth(y)) + ms / 1900).mod(1f) * 360, 0.92f, 1f, clear * shine * (if (night) 0.8f else 0.85f))
                }
                drawPath(lane, Brush.verticalGradient(*bands, startY = top, endY = bottom))
            }
            val edge = lerp(tone, Color(0xFF2F6BFF), shine)
            for (side in listOf(-1.75f, 1.75f)) {
                val line = along(side)
                drawPath(line, fade(edge, 0.22f), style = Stroke(14f))
                drawPath(line, fade(edge, 1f), style = Stroke(3.4f))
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
            fun solid(side: Float, color: Color, most: Float) = drawPath(along(side), fade(color, most), style = Stroke(3f))
            val line = if (night) Color(0xFFE8ECF2) else Color.White
            if (known.value < 1) for (side in listOf(-5.25f, 5.25f)) broken(side, p.ink, 0.4f * (1 - known.value))
            if (known.value > 0) {
                val wide = if (!strip) LANE else LANE_IN_STRIP
                val canvas = drawContext.canvas
                canvas.saveLayer(Rect(-2000f, -1000f, 2000f, 1000f), Paint())
                val l = -1.75f - wide * left.value
                val r = 1.75f + wide * right.value
                // Beyond the middle line come the lanes of the others, on the same asphalt
                val end = r + wide * other.value
                val asphalt = along(end + 0.5f, along(l - 0.5f), back = true).apply { close() }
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
                if (!strip) {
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
    Mist(strip)
    Box(Modifier.fillMaxSize()) {
        // Its light on the ground would turn the rainbow brown
        CarBehind((if (night) 0.8f else 0.6f) * (1 - 0.8f * rainbow.value), middle, zoom, facing)
        PlateOnCar(plate, Modifier.align(Alignment.Center).offset(y = (middle - 360 + PLATE_Y * zoom).dp).requiredSize((PLATE_WIDE * zoom).dp, (PLATE_HIGH * zoom).dp).graphicsLayer {
            val to = onTurned(Offset(0f, PLATE_Y), facing.value, VIEW)
            translationX = to.x * zoom * density
            translationY = (to.y - PLATE_Y) * zoom * density
            rotationZ = slant(facing.value, VIEW)
            scaleX = cos(Math.toRadians(facing.value.toDouble())).toFloat()
        })
        val brake = animateFloatAsState(if (accel < -0.6) 1f else 0f, tween(220), label = "brake")
        Canvas(Modifier.fillMaxSize()) { tailLights(brake.value, middle, zoom, facing.value) }
        Canvas(Modifier.fillMaxSize()) {
            if (burn.value < 0.05f) return@Canvas
            // The model has a pipe on the right only; one on each side looks more like a boost
            for (x in listOf(-52f, 52f)) {
                val pipe = center + (onTurned(Offset(x, 122f), facing.value, VIEW) * zoom + Offset(0f, middle - 360)) * density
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
}

@Composable
fun BoxScope.CarBehind(glow: Float, middle: Float = ROAD_MIDDLE, zoom: Float = 1f, facing: State<Float>? = null) {
    val c = LocalContext.current
    LaunchedEffect(Unit) { Turned.load(c) }
    val config by Car.config.collectAsState()
    val picture = Modifier.align(Alignment.Center).offset(y = (middle - 360).dp).requiredSize((VIEW * zoom).dp, (VIEW * 0.7f * zoom).dp)
    if (Turned.ready) {
        val tint = ColorFilter.tint(config.glow.of(dark))
        Canvas(picture.semantics { contentDescription = "รถของฉัน" }) {
            val turn = facing?.value ?: 0f
            with(Turned) {
                drawGlowTurned(turn, Offset.Zero, size.width, glow, tint)
                drawCarTurned(turn, Offset.Zero, size.width)
            }
        }
        return
    }
    Image(painterResource(R.drawable.glow_behind), null, picture, contentScale = ContentScale.FillBounds, alpha = glow, colorFilter = ColorFilter.tint(config.glow.of(dark)))
    Image(painterResource(R.drawable.car_behind), "รถของฉัน", picture, contentScale = ContentScale.FillBounds)
}

/** Lights up the rear lamps of [CarBehind]; places measured in the picture. */
fun DrawScope.tailLights(power: Float, middle: Float = ROAD_MIDDLE, zoom: Float = 1f, facing: Float = 0f) {
    if (power <= 0f) return
    fun at(x: Float, y: Float) = center + (onTurned(Offset((x - 0.5f) * VIEW, (y - 0.5f) * VIEW * 0.7f), facing, VIEW) * zoom + Offset(0f, middle - 360)) * density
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

/** Metres before the car at which a curved line gets a corner, from the near end to the far one. */
private val CURVE = listOf(-2.8f, 0f, 4f, 8f, 12f, 17f, 23f, 30f, 38f, 48f, 60f)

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
private fun Dock(visit: Int, modifier: Modifier, menu: () -> Unit) {
    Row(
        modifier.fillMaxWidth().swipePages(Tab.HOME), Arrangement.spacedBy(8.dp), Alignment.Bottom,
    ) {
        PageBar(Tab.HOME, Modifier, menu = menu)
        MusicBox(visit, Modifier.weight(1f).height(BAR_HIGH))
    }
}

fun keyTitle(c: Context, key: String) = HomeKey.entries.find { it.name == key }?.title ?: appLabel(c, key) ?: "แอปถูกลบ"

private fun useKey(c: Context, key: String, onPage: (Page) -> Unit) {
    when (HomeKey.entries.find { it.name == key }) {
        HomeKey.PHONE -> Launch.phone(c)
        HomeKey.ASSISTANT -> Launch.assistant(c)
        HomeKey.APPS -> onPage(Page.APPS)
        HomeKey.CAR -> onPage(Page.CAR)
        HomeKey.LINK -> Launch.auto(c)
        HomeKey.NAV -> {
            Car.edit { it.copy(right = RightSide.APP) }
            onPage(Page.NAV)
        }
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
        Modifier.width(if (own == HomeKey.LINK) 104.dp else 80.dp).height(84.dp).clip(RoundedCornerShape(16.dp)).combinedClickable(onClick = tap, onLongClick = hold),
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        if (own != null) KeyFace(own.icon, Color(own.color))
        else Box(Modifier.size(50.dp).tile(Color.Transparent, 12.dp), Alignment.Center) { icon?.let { Image(it, null, Modifier.fillMaxSize()) } }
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
    Box(Modifier.size(50.dp), Alignment.Center) { Icon(icon, 44, if (dark) lerp(color, Color.White, 0.45f) else color) }

/** What is playing now; with nothing playing it is the way to YouTube. */
@Composable
private fun MusicBox(visit: Int, modifier: Modifier) {
    val c = LocalContext.current
    val song = MediaAccess.nowPlaying()
    val allowed = remember(visit) { MediaAccess.allowed(c) }
    val youtube = { go(c, Tab.VIDEO) }
    Row(modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).fillMaxHeight().let { if (song?.playing == true) it else it.clickable(onClick = youtube) },
            Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
        ) {
            song?.art?.let { Image(it.asImageBitmap(), null, Modifier.size(70.dp).tile(Color.Transparent, 12.dp), contentScale = ContentScale.Crop) }
            if (song == null) Box(Modifier.size(60.dp), Alignment.Center) { Icon(R.drawable.ic_youtube_solid, 56, Color(0xFFFF0000)) }
            Column {
                T(song?.title?.ifEmpty { "กำลังเล่นเพลง" } ?: "YouTube", 23)
                T(if (song == null) "แตะเพื่อเปิด" else if (song.playing) song.artist else "หยุดอยู่ แตะเพื่อเปิด YouTube", 16, color = colors.sub)
            }
        }
        // Media keys work without the permission to see songs, so then the keys stay; otherwise nothing is there to skip
        val keys = song != null || !allowed
        if (keys) Icon(R.drawable.ic_back_solid, 54, colors.ink, "เพลงก่อนหน้า", Modifier.clickable { MediaAccess.press(c, KeyEvent.KEYCODE_MEDIA_PREVIOUS) }.padding(16.dp))
        Box(
            Modifier.size(72.dp).tile(Color.Transparent, 17.dp) { if (keys) MediaAccess.press(c, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) else youtube() },
            Alignment.Center,
        ) { Icon(if (song?.playing == true) R.drawable.ic_pause_solid else R.drawable.ic_play_solid, 48, colors.accent, if (keys) "เล่นหรือหยุด" else "เปิด YouTube") }
        if (keys) Icon(R.drawable.ic_next_solid, 54, colors.ink, "เพลงถัดไป", Modifier.clickable { MediaAccess.press(c, KeyEvent.KEYCODE_MEDIA_NEXT) }.padding(16.dp))
    }
}
