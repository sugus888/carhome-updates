package app.carhome

import androidx.compose.ui.graphics.lerp
import androidx.compose.animation.animateColorAsState
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import kotlin.math.roundToInt

data class Palette(
    val bg: Color, val card: Color, val ink: Color, val sub: Color, val accent: Color, val onAccent: Color,
    val track: Color, val stop: Color, val danger: Color, val near: Color,
)

private val Day = Palette(
    Color(0xFFE4E9EC), Color(0xFFFBFCFD), Color(0xFF14202A), Color(0xFF52626E), Color(0xFF0B6E63), Color.White,
    Color(0xFFCDD6DB), Color(0xFFC98A1B), Color(0xFFC3222B), Color(0xFFB07400),
)
private val Night = Palette(
    Color.Black, Color(0xFF12161C), Color(0xFFF3F5F8), Color(0xFF9AA4B2), Color(0xFF6F8CFF), Color(0xFF0A1020),
    Color(0xFF2A313C), Color(0xFF7F8EA0), Color(0xFFFF5A52), Color(0xFFFFE03B),
)
val SignRed = Color(0xFFD3202B)
val AlertRed = Color(0xFFC3222B)

val LocalPalette = staticCompositionLocalOf { Day }
val colors @Composable get() = LocalPalette.current

@OptIn(ExperimentalTextApi::class)
val Anuphan = FontFamily(
    listOf(200, 300, 400, 500, 600).map {
        Font(R.font.anuphan, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
    },
)

/**
 * Applies the day/night palette and scales the design, drawn for a 720-unit-high screen, to
 * whatever size the car reports. Box makers set odd screen densities, so dp cannot be trusted.
 */
@Composable
fun CarTheme(minWidth: Int, back: Boolean = true, steady: Boolean = false, content: @Composable () -> Unit) {
    val config by Car.config.collectAsState()
    val now = clock()
    val drive by Car.drive.collectAsState()
    val night = when (config.theme) {
        ThemeMode.DAY -> false
        ThemeMode.NIGHT -> true
        ThemeMode.AUTO -> {
            val lat = drive.lat
            val lon = drive.lon
            if (lat != null && lon != null) !remember(now.minute, lat.toInt(), lon.toInt()) { isDaylight(lat, lon, System.currentTimeMillis()) }
            else now.hour !in 6..17
        }
    }
    CompositionLocalProvider(LocalPalette provides (if (night) Night else Day).copy(accent = config.accent.of(night))) {
        val beside = Beside.open.collectAsState().value ?: Beside.wanted.collectAsState().value ?: Beside.nav.collectAsState().value
        val c = LocalContext.current
        var at by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
        val bars = if (beside == null && !steady) WindowInsets.systemBars else remember(beside, at) { barsAlways(c, at) }
        BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { at = it.boundsInWindow() }.background(if (back) colors.bg else Color.Transparent).windowInsetsPadding(bars)) {
            val scale = minOf(constraints.maxHeight / 720f, constraints.maxWidth / minWidth.toFloat())
            CompositionLocalProvider(LocalDensity provides Density(scale, 1f)) { content() }
        }
    }
}

/**
 * The room the system bars take when shown, less what whoever holds the content [at] its place already leaves free: the
 * Android Auto screen hands its views no insets, but at times makes room by itself.
 */
private fun barsAlways(c: android.content.Context, at: androidx.compose.ui.geometry.Rect?): WindowInsets {
    if (android.os.Build.VERSION.SDK_INT < 30) return WindowInsets(0)
    val window = c.getSystemService(android.view.WindowManager::class.java).currentWindowMetrics
    val i = window.windowInsets
        .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.systemBars())
    if (at == null) return WindowInsets(i.left, i.top, i.right, i.bottom)
    fun left(bar: Int, free: Float) = (bar - free.toInt()).coerceAtLeast(0)
    // The strip ends in the middle of the screen, so a bar on the right never reaches it there
    return WindowInsets(left(i.left, at.left), left(i.top, at.top), left(i.right, window.bounds.width() - at.right), left(i.bottom, window.bounds.height() - at.bottom))
}

@Composable
fun clock(): LocalDateTime {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = LocalDateTime.now()
            delay(1000)
        }
    }
    return now
}

fun LocalDateTime.hhmm() = "%02d:%02d".format(hour, minute)

@Composable
fun T(
    text: String, size: Int, modifier: Modifier = Modifier, color: Color = colors.ink, weight: Int = 400,
    maxLines: Int = 1,
) = BasicText(
    text, modifier,
    TextStyle(color = color, fontSize = size.sp, fontWeight = FontWeight(weight), fontFamily = Anuphan, fontFeatureSettings = "tnum"),
    overflow = TextOverflow.Ellipsis, maxLines = maxLines,
)

@Composable
fun Icon(@DrawableRes id: Int, size: Int, color: Color = colors.accent, label: String? = null, modifier: Modifier = Modifier) =
    Image(painterResource(id), label, modifier.size(size.dp), colorFilter = ColorFilter.tint(color))

fun Modifier.tile(color: Color, radius: Dp = 18.dp, onClick: (() -> Unit)? = null): Modifier =
    clip(RoundedCornerShape(radius)).background(color).let { if (onClick == null) it else it.clickable(onClick = onClick) }

@Composable
fun Key(icon: Int, text: String, modifier: Modifier, onClick: () -> Unit) = Column(
    modifier.tile(colors.card, onClick = onClick), Arrangement.Center, Alignment.CenterHorizontally,
) {
    Icon(icon, 32)
    T(text, 18, weight = 500)
}

/** To the page before this one. */
@Composable
fun BackKey(modifier: Modifier, back: Color = colors.card, ink: Color = colors.ink) {
    val c = LocalContext.current
    Box(modifier.tile(back) { Launch.back(c) }, Alignment.Center) { Icon(R.drawable.ic_arrow_left, 36, ink, "กลับหน้าก่อน") }
}

@Composable
fun Mic(modifier: Modifier, onClick: () -> Unit) =
    Box(modifier.tile(colors.accent, onClick = onClick), Alignment.Center) { Icon(R.drawable.ic_microphone, 38, colors.onAccent, "ผู้ช่วยเสียง") }

enum class Tab(val icon: Int, val label: String) {
    HOME(R.drawable.car_ic_home, "หน้าแรก"),
    MAP(R.drawable.ic_map_2, "แผนที่"), TRIP(R.drawable.ic_route, "ทริป"),
    VIDEO(R.drawable.ic_brand_youtube, "YouTube"), GAUGE(R.drawable.ic_gauge, "OBD"),
    APPS(R.drawable.ic_layout_grid, "แอป"), AUTO(R.drawable.ic_auto, "Android Auto")
}

/** From this speed every speed display is red and its gauge flashes. */
const val RED_KMH = 120

/** The colour of a speed by itself, whatever the limit: blue to 50, light green to 90, orange from 100, red from [RED_KMH]. */
fun speedColor(kmh: Float, night: Boolean): Color {
    val green = if (night) Color(0xFF86E57F) else Color(0xFF46B04A)
    val orange = if (night) Color(0xFFFF9F2E) else Color(0xFFE87B00)
    return when {
        kmh < 50 -> if (night) Color(0xFF6F8CFF) else Color(0xFF2B50E0)
        kmh <= 90 -> green
        kmh < 100 -> lerp(green, orange, (kmh - 90) / 10)
        kmh < RED_KMH -> orange
        else -> if (night) Color(0xFFFF4A42) else Color(0xFFD3202B)
    }
}

/** The colour of the speed on every page: first steady, for text and large areas, then the same one flashing from [RED_KMH]. */
@Composable
fun speedTone(kmh: Int): Pair<Color, Color> {
    val steady by animateColorAsState(speedColor(kmh.toFloat(), dark), tween(300), label = "speed")
    // Two states, not a fade: a fade would draw the whole page anew sixty times a second for as long as the car is fast
    return steady to steady.copy(alpha = if (blink(kmh >= RED_KMH, 300) < 1f) 0.2f else 1f)
}

/** The big speed number with the limit sign. Tapping the sign changes the limit. */
@Composable
fun SpeedRow(size: Int, modifier: Modifier, onSign: () -> Unit) = Row(modifier, Arrangement.SpaceBetween, Alignment.CenterVertically) {
    val drive by Car.drive.collectAsState()
    val speed = smoothSpeed(drive)
    val shown by remember { derivedStateOf { speed.value.roundToInt() } }
    Column {
        BasicText(
            if (drive.gps) "$shown" else "–",
            style = TextStyle(
                color = speedTone(if (drive.gps) shown else 0).first, fontSize = size.sp, lineHeight = (size * 0.9f).sp,
                fontWeight = FontWeight(600), fontFamily = Anuphan, fontFeatureSettings = "tnum",
                platformStyle = PlatformTextStyle(includeFontPadding = false),
                lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
            ),
        )
        T("กม./ชม.", 19, color = colors.sub)
    }
    val config by Car.config.collectAsState()
    LimitSign(limitNow(config, drive), onClick = onSign)
}

/** [small] is for a tight place: no word below it. */
@Composable
fun LimitSign(limit: Limit?, small: Boolean = false, onClick: () -> Unit) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    // Red only for a sign that really exists or was set by hand; grey for a guess
    val ring = if (limit == null) colors.track else if (limit.estimated) colors.sub else SignRed
    val drive by Car.drive.collectAsState()
    val over = limit != null && drive.gps && pace(drive.speedKmh, limit.kmh) == Pace.OVER
    val strong = blink(over, 400)
    Box(
        Modifier.requiredSize(if (small) 84.dp else 104.dp).graphicsLayer { alpha = strong }.tile(ring, 52.dp, onClick).padding(if (small) 10.dp else 12.dp).tile(Color.White, 40.dp),
        Alignment.Center,
    ) { T(limit?.kmh?.toString() ?: "–", (if ((limit?.kmh ?: 0) >= 100) 38 else 46) * (if (small) 4 else 5) / 5, color = Color(0xFF111111), weight = 600) }
    if (!small) T(if (limit?.mine == true) "ตั้งเอง" else if (limit?.estimated == true) "ประมาณ" else "", 17, color = colors.sub)
}

data class Choice(val label: String, val icon: Int?, val on: Boolean, val pick: () -> Unit)

/** A list of large choices that covers whatever is below it. */
@Composable
fun Sheet(title: String, choices: List<Choice>, close: () -> Unit, columns: Int = 1) = Column(
    Modifier.fillMaxSize().background(colors.bg).clickable(enabled = false) {}.padding(20.dp),
    Arrangement.spacedBy(12.dp),
) {
    SheetTitle(title, close)
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items(choices.chunked(columns)) { ChoiceRow(it, columns, close) }
    }
}

@Composable
fun SheetTitle(title: String, close: () -> Unit) =
    Row(Modifier.fillMaxWidth().height(68.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        T(title, 28, Modifier.weight(1f), weight = 600)
        Box(Modifier.size(68.dp).tile(colors.card, onClick = close), Alignment.Center) { Icon(R.drawable.ic_x, 34, colors.ink, "ปิด") }
    }

/** Choices side by side, as wide as [columns] of them. */
@Composable
fun ChoiceRow(row: List<Choice>, columns: Int, close: () -> Unit) =
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        row.forEach { c ->
            val ink = if (c.on) colors.onAccent else colors.ink
            Row(
                Modifier.weight(1f).height(80.dp).tile(if (c.on) colors.accent else colors.card) { c.pick(); close() }.padding(horizontal = 20.dp),
                Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
            ) {
                if (c.icon != null) Icon(c.icon, 32, if (c.on) ink else colors.accent)
                T(c.label, 24, Modifier.weight(1f), ink, 500)
                if (c.on) Icon(R.drawable.car_ic_check, 32, ink)
            }
        }
        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
    }

@Composable
fun LimitSheet(columns: Int, close: () -> Unit) {
    val limit = limitNow(Car.config.collectAsState().value, Car.drive.collectAsState().value)
    val now = limit?.kmh?.takeIf { limit.mine }
    Sheet(
        "ป้ายจริงบนถนนนี้บอกเท่าไร (จำไว้ให้ครั้งหน้า)",
        (listOf(null) + listOf(30, 40, 50, 60, 70, 80, 90, 100, 110, 120)).map { v ->
            Choice(v?.let { "$it" } ?: "ตามแผนที่", null, v == now) { Car.setLimit(v) }
        },
        close, columns,
    )
}

/** The yellow of warning signs, the same by day and by night. */
val SignYellow = Color(0xFFFFD23C)

val CameraAhead.kind get() = if (camera.mobile) "จุดตั้งด่านลอย" else "กล้องจับความเร็ว"
val CameraAhead.rounded get() = (metres / 50).roundToInt() * 50

fun CameraAhead.text() = "$kind ${distance(metres.toInt())}"

/** Short enough for a sign. */
val CameraAhead.away get() = if (rounded == 0) "ตรงนี้" else distance(metres.toInt())

/** How strongly a sign shows: while [on] the whole of it blinks, in its own colours. */
@Composable
fun blink(on: Boolean, everyMs: Long): Float {
    var hidden by remember { mutableStateOf(false) }
    LaunchedEffect(on) {
        hidden = false
        // Never faster than three times a second, which can harm people with epilepsy
        while (on) {
            delay(everyMs)
            hidden = !hidden
        }
    }
    // Not quite gone, so that a glance at the wrong moment still finds it
    return if (hidden) 0.12f else 1f
}

/** The sign of a camera blinks fast on the last 300 metres. */
@Composable
fun cameraBlink(camera: CameraAhead?) = blink(camera != null && cameraStage(camera.metres) == CameraStage.CLOSE, 200)

/** Back and ink of the sign for a camera ahead: red on coming into view, yellow on the last kilometre, and red again there for a car that comes in too fast. */
@Composable
fun cameraColors(camera: CameraAhead, fast: Boolean): Pair<Color, Color> {
    return if (fast || camera.metres > CameraStage.NEAR.withinM) AlertRed to Color.White else SignYellow to Color(0xFF201A00)
}

/** How much of the last kilometre before the camera is left, from 1 down to 0. */
val CameraAhead.left get() = (metres / CameraStage.NEAR.withinM).coerceIn(0.0, 1.0).toFloat()

/** A red glow around the screen for a car that comes too fast at a camera. */
@Composable
fun BoxScope.TooFastGlow(on: Boolean) {
    if (!on) return
    val strong = blink(true, 400)
    Canvas(Modifier.matchParentSize()) {
        val deep = 46 * density
        val shades = listOf(AlertRed.copy(alpha = 0.85f * strong), AlertRed.copy(alpha = 0f))
        drawRect(Brush.verticalGradient(shades, 0f, deep), size = Size(size.width, deep))
        drawRect(Brush.verticalGradient(shades.reversed(), size.height - deep, size.height), Offset(0f, size.height - deep), Size(size.width, deep))
        drawRect(Brush.horizontalGradient(shades, 0f, deep), size = Size(deep, size.height))
        drawRect(Brush.horizontalGradient(shades.reversed(), size.width - deep, size.width), Offset(size.width - deep, 0f), Size(deep, size.height))
    }
}

/** Whether the car is over the limit with a camera less than a kilometre ahead. */
fun tooFastAtCamera(drive: Drive, limit: Limit?): Boolean {
    val camera = drive.camera ?: return false
    return drive.gps && camera.metres <= CameraStage.NEAR.withinM && pace(drive.speedKmh, camera.camera.limit ?: limit?.kmh) == Pace.OVER
}

val CameraAhead.icon get() = if (camera.mobile) R.drawable.ic_barrier_block else R.drawable.ic_device_cctv

fun go(c: android.content.Context, tab: Tab) = when (tab) {
    Tab.HOME -> Launch.page(c, Page.HOME)
    Tab.MAP -> Launch.boxMap(c)
    Tab.VIDEO -> Launch.page(c, Page.VIDEO)
    Tab.TRIP -> Launch.page(c, Page.TRIP)
    Tab.GAUGE -> Launch.page(c, Page.GAUGE)
    Tab.APPS -> Launch.page(c, Page.APPS)
    Tab.AUTO -> Launch.auto(c)
}
