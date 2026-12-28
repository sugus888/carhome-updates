package app.carhome

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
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
fun CarTheme(minWidth: Int, content: @Composable () -> Unit) {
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
        BoxWithConstraints(Modifier.fillMaxSize().background(colors.bg).windowInsetsPadding(WindowInsets.systemBars)) {
            val scale = minOf(constraints.maxHeight / 720f, constraints.maxWidth / minWidth.toFloat())
            CompositionLocalProvider(LocalDensity provides Density(scale, 1f)) { content() }
        }
    }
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

@Composable
fun Mic(modifier: Modifier, onClick: () -> Unit) =
    Box(modifier.tile(colors.accent, onClick = onClick), Alignment.Center) { Icon(R.drawable.ic_microphone, 38, colors.onAccent, "ผู้ช่วยเสียง") }

enum class Tab(val icon: Int, val label: String) {
    HOME(R.drawable.car_ic_home, "หน้าแรก"),
    MAP(R.drawable.ic_map_2, "แผนที่"), TRIP(R.drawable.ic_route, "ทริป"),
    VIDEO(R.drawable.ic_brand_youtube, "YouTube"), GAUGE(R.drawable.ic_gauge, "เกจ")
}

@Composable
fun Tabs(on: Tab?, modifier: Modifier, onPick: (Tab) -> Unit) = Row(
    modifier.height(80.dp).tile(colors.track, 20.dp).padding(5.dp), Arrangement.spacedBy(4.dp),
) {
    Tab.entries.forEach { tab ->
        val active = tab == on
        val ink = if (active) colors.onAccent else colors.ink
        Column(
            Modifier.weight(1f).fillMaxHeight().tile(if (active) colors.accent else Color.Transparent, 16.dp) { onPick(tab) },
            Arrangement.Center, Alignment.CenterHorizontally,
        ) {
            Icon(tab.icon, 30, ink)
            T(tab.label, 15, color = ink, weight = 500)
        }
    }
}

/** The colour for the current speed. Flashes over a known limit, stays steady over an estimated one. */
@Composable
fun paceColor(normal: Color = colors.accent): Color {
    val drive by Car.drive.collectAsState()
    val limit = limitNow(Car.config.collectAsState().value, drive)
    val pace = if (drive.gps) pace(drive.speedKmh, limit?.kmh) else Pace.OK
    val flash = pace == Pace.OVER && limit?.estimated == false
    val alpha = if (!flash) 1f else rememberInfiniteTransition(label = "over").animateFloat(
        1f, 0.15f, infiniteRepeatable(tween(350), RepeatMode.Reverse), label = "over",
    ).value
    return when (pace) {
        Pace.OK -> normal
        Pace.NEAR -> colors.near
        Pace.AT, Pace.OVER -> colors.danger.copy(alpha = alpha)
    }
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
                color = paceColor(), fontSize = size.sp, lineHeight = (size * 0.9f).sp,
                fontWeight = FontWeight(600), fontFamily = Anuphan, fontFeatureSettings = "tnum",
                platformStyle = PlatformTextStyle(includeFontPadding = false),
                lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
            ),
        )
        T("กม./ชม.", 19, color = colors.sub)
    }
    val config by Car.config.collectAsState()
    LimitSign(limitNow(config, drive), onSign)
}

@Composable
fun LimitSign(limit: Limit?, onClick: () -> Unit) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    // Red only for a sign that really exists or was set by hand; grey for a guess
    val ring = if (limit == null) colors.track else if (limit.estimated) colors.sub else SignRed
    Box(
        Modifier.requiredSize(104.dp).tile(ring, 52.dp, onClick).padding(12.dp).tile(Color.White, 40.dp),
        Alignment.Center,
    ) { T(limit?.kmh?.toString() ?: "–", if ((limit?.kmh ?: 0) >= 100) 38 else 46, color = Color(0xFF111111), weight = 600) }
    T(if (limit?.mine == true) "ตั้งเอง" else if (limit?.estimated == true) "ประมาณ" else "", 17, color = colors.sub)
}

data class Choice(val label: String, val icon: Int?, val on: Boolean, val pick: () -> Unit)

/** A list of large choices that covers whatever is below it. */
@Composable
fun Sheet(title: String, choices: List<Choice>, close: () -> Unit, columns: Int = 1) = Column(
    Modifier.fillMaxSize().background(colors.bg).clickable(enabled = false) {}.padding(20.dp),
    Arrangement.spacedBy(12.dp),
) {
    Row(Modifier.fillMaxWidth().height(68.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        T(title, 28, Modifier.weight(1f), weight = 600)
        Box(Modifier.size(68.dp).tile(colors.card, onClick = close), Alignment.Center) { Icon(R.drawable.ic_x, 34, colors.ink, "ปิด") }
    }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items(choices.chunked(columns)) { row ->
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
        }
    }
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

val CameraAhead.kind get() = if (camera.mobile) "จุดตั้งด่านลอย" else if (camera.confirmed) "กล้องจับความเร็ว" else "อาจมีกล้อง"
val CameraAhead.rounded get() = (metres / 50).roundToInt() * 50

fun CameraAhead.text() = "$kind $rounded ม."

val CameraAhead.icon get() = if (camera.mobile) R.drawable.ic_barrier_block else R.drawable.ic_device_cctv

const val WATCHED_ROAD = "ถนนนี้มีกล้องหลายจุด"

fun go(c: android.content.Context, tab: Tab) = when (tab) {
    Tab.HOME -> Launch.page(c, Page.HOME)
    Tab.MAP -> Launch.page(c, Page.MAP)
    Tab.VIDEO -> Launch.page(c, Page.VIDEO)
    Tab.TRIP -> Launch.page(c, Page.TRIP)
    Tab.GAUGE -> Launch.page(c, Page.GAUGE)
}
