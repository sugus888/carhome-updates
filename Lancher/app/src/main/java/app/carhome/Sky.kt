package app.carhome

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sin

/** What the sky looks like: [clouds] in number, [rain] in streaks, and how much of a red evening shows through ([open]). */
enum class SkyKind(val clouds: Int, val rain: Int, val open: Float, val day: List<Long>, val night: List<Long>) {
    CLEAR(0, 0, 1f, listOf(0xFF8FC6F6, 0xFFB9DCFA, 0xFFE8F3FB), listOf(0xFF050A18, 0xFF0E1C38, 0xFF243758)),
    PARTLY(3, 0, 0.9f, listOf(0xFF9ACAF2, 0xFFC0DEF6, 0xFFE8F1F8), listOf(0xFF070B17, 0xFF111C33, 0xFF28374F)),
    CLOUDY(7, 0, 0.35f, listOf(0xFFB0BAC5, 0xFFC8D0D9, 0xFFDFE4E9), listOf(0xFF0A0C11, 0xFF1A1F27, 0xFF323842)),
    FOG(0, 0, 0.15f, listOf(0xFFD3D7DB, 0xFFDEE1E4, 0xFFECEEF0), listOf(0xFF15181C, 0xFF2B3036, 0xFF4A4F56)),
    DRIZZLE(6, 34, 0.15f, listOf(0xFFAEB9C4, 0xFFC2CCD5, 0xFFD8DFE5), listOf(0xFF090C11, 0xFF161D26, 0xFF2B3641)),
    RAIN(7, 80, 0f, listOf(0xFFA4B0BD, 0xFFB9C4CE, 0xFFD0D8DF), listOf(0xFF070A0F, 0xFF131A23, 0xFF27323D)),
    STORM(8, 110, 0f, listOf(0xFF9FA8BA, 0xFFB3BBCB, 0xFFCBD1DC), listOf(0xFF06060E, 0xFF15162A, 0xFF2B2D47)),
}

/** The user's choice; all but the first two show one sky whatever the weather. */
enum class SkyPick(val label: String, val kind: SkyKind? = null) {
    AUTO("ตามจริง"), OFF("ปิด"), CLEAR("ฟ้าใส", SkyKind.CLEAR), CLOUDY("เมฆมาก", SkyKind.CLOUDY),
    FOG("หมอก", SkyKind.FOG), RAIN("ฝน", SkyKind.RAIN), STORM("พายุ", SkyKind.STORM),
}

/** The look for a WMO weather code. Snow, which no Thai road sees, falls as rain. */
fun skyKind(code: Int): SkyKind? = when (code) {
    0, 1 -> SkyKind.CLEAR
    2 -> SkyKind.PARTLY
    3 -> SkyKind.CLOUDY
    45, 48 -> SkyKind.FOG
    in 51..57, 61, 66, 80 -> SkyKind.DRIZZLE
    in 62..86 -> SkyKind.RAIN
    in 95..99 -> SkyKind.STORM
    else -> null
}

/** How red the sky is with the sun so many degrees above the horizon: 1 at sunrise and sunset, 0 by full day and night. */
fun redness(sunHeight: Double): Float = (1 - abs(sunHeight - 1) / 8).coerceIn(0.0, 1.0).toFloat()

/** Null when the sky is switched off, or nobody knows the weather. */
@Composable
fun skyNow(): SkyKind? {
    val pick = Car.config.collectAsState().value.sky
    val code = WeatherSource.now.collectAsState().value?.code
    return if (pick == SkyPick.AUTO) code?.let(::skyKind) else pick.kind
}

@Composable
private fun rednessNow(): Float {
    val config by Car.config.collectAsState()
    val drive by Car.drive.collectAsState()
    val minute = clock().minute
    val lat = drive.lat ?: return 0f
    val lon = drive.lon ?: return 0f
    // Someone who fixed the page to day or night wants no evening
    if (config.theme != ThemeMode.AUTO || config.sky == SkyPick.OFF) return 0f
    return remember(minute, lat.toInt(), lon.toInt()) { redness(sunHeight(lat, lon, System.currentTimeMillis())) }
}

/** Asks while the page is on screen; [WeatherSource] decides whether it is time. */
@Composable
fun KeepWeatherFresh(gps: Boolean) {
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

/** The whole background of the first page: a sky above the end of the road, the ground below. */
@Composable
fun SkyAndGround() {
    val night = dark
    val kind = skyNow()
    val red = rednessNow() * (kind?.open ?: 0.8f)
    val ground = if (night) listOf(Color(0xFF1D2025), Color(0xFF2B2E34), Color(0xFF15171A)) else listOf(Color(0xFFD9DFE5), Color(0xFFE4E8ED), Color(0xFFC6CED7))
    val plain = if (night) listOf(Color(0xFF08090B), Color(0xFF101215), Color(0xFF1B1D21)) else listOf(Color(0xFFB9C4D0), Color(0xFFC9D2DB), Color(0xFFDCE2E8))
    val sky = kind?.let { k -> (if (night) k.night else k.day).map { Color(it) } } ?: plain
    val glow = if (night) listOf(Color(0xFF251B3A), Color(0xFF5B3048), Color(0xFF9A5038)) else listOf(Color(0xFFB9C3E4), Color(0xFFF3CDBB), Color(0xFFFFC28C))
    Canvas(Modifier.fillMaxSize()) {
        val now = sky.mapIndexed { i, c -> lerp(c, glow[i], red * 0.85f) }
        drawRect(Brush.verticalGradient(0f to now[0], 0.16f to now[1], END to now[2], END + 0.1f to ground[0], 0.7f to ground[1], 1f to ground[2]))
    }
    if (kind != null) SkyThings(kind, night, Offset(0.655f, 0.12f), 25f, END)
}

/** The weather over the picture behind the car in the strip. */
@Composable
fun SkyOverPicture() {
    val night = dark
    val kind = skyNow()
    val red = rednessNow() * (kind?.open ?: 0.8f)
    val cover = when (kind) {
        null, SkyKind.CLEAR -> 0f
        SkyKind.PARTLY -> 0.12f
        SkyKind.CLOUDY, SkyKind.DRIZZLE -> 0.5f
        SkyKind.RAIN, SkyKind.STORM, SkyKind.FOG -> 0.62f
    }
    Canvas(Modifier.fillMaxSize()) {
        if (kind != null && cover > 0) {
            val c = (if (night) kind.night else kind.day).map { Color(it) }
            drawRect(Brush.verticalGradient(0f to c[0].copy(alpha = cover), 0.2f to c[1].copy(alpha = cover), 0.45f to c[2].copy(alpha = cover * 0.55f), 0.7f to c[2].copy(alpha = 0f)))
        }
        if (red > 0) {
            val warm = if (night) Color(0xFFB4502F) else Color(0xFFFF9C55)
            drawRect(Brush.verticalGradient(0f to warm.copy(alpha = 0.06f * red), 0.38f to warm.copy(alpha = 0.42f * red), 0.6f to warm.copy(alpha = 0f)))
        }
    }
    if (kind != null) SkyThings(kind, night, Offset(0.49f, 0.075f), 14f, 0.36f)
}

/** Sun or moon at [light], stars and clouds, in the part of the page above [end]. */
@Composable
private fun SkyThings(kind: SkyKind, night: Boolean, light: Offset, radius: Float, end: Float) {
    if (kind.open >= 0.9f) Canvas(Modifier.fillMaxSize()) {
        if (night) repeat(70) { n ->
            val y = spread(n, 0.7549f)
            drawCircle(Color.White.copy(alpha = (0.2f + 0.6f * spread(n, 0.43f)) * (1 - y)), (0.7f + spread(n, 0.31f)) * density, Offset(spread(n, 0.6180f) * size.width, y * end * size.height))
        }
        val at = Offset(light.x * size.width, light.y * size.height)
        val r = radius * density
        val color = if (night) Color(0xFFF1EFE2) else Color(0xFFFFF3C4)
        drawCircle(Brush.radialGradient(listOf(color.copy(alpha = if (night) 0.28f else 0.9f), color.copy(alpha = 0f)), at, r * 3.4f), r * 3.4f, at)
        // The moon as it hangs in the tropics, a bowl: the disc less a second one above it
        if (night) drawPath(Path.combine(PathOperation.Difference, disc(at, r), disc(at + Offset(r * 0.3f, -r * 0.5f), r * 0.88f)), color)
        else drawCircle(Color(0xFFFFD95A), r, at)
    }
    if (kind.clouds > 0) {
        val ms by ticking(200)
        // Drawn once, and only moved after that
        Box(Modifier.fillMaxSize().clipToBounds()) {
            Canvas(Modifier.fillMaxSize().graphicsLayer { translationX = -(ms / 1000 * 3 * density).mod(size.width * 1.4f) }) {
                val color = when {
                    night -> lerp(Color(kind.night[2]), Color.White, if (kind == SkyKind.STORM) 0.06f else 0.14f)
                    kind.rain > 0 -> lerp(Color(kind.day[0]), Color.Black, 0.12f)
                    kind == SkyKind.CLOUDY -> Color(0xFFF1F4F7)
                    else -> Color.White
                }
                val span = size.width * 1.4f
                repeat(kind.clouds) { n ->
                    val x = (n + 0.5f * spread(n, 0.37f)) / kind.clouds * span
                    val y = (0.12f + 0.6f * spread(n, 0.6180f)) * end * size.height
                    val u = (34 + 30 * spread(n, 0.27f)) * density
                    for (turn in 0..1) cloud(Offset(x + turn * span, y), u, color)
                }
            }
        }
    }
}

private fun disc(at: Offset, r: Float) = Path().apply { addOval(androidx.compose.ui.geometry.Rect(at, r)) }

private fun DrawScope.cloud(at: Offset, u: Float, color: Color) {
    for ((x, y, r) in Puffs) {
        val c = at + Offset(x * u, y * u)
        drawCircle(Brush.radialGradient(0f to color.copy(alpha = 0.55f), 0.55f to color.copy(alpha = 0.32f), 1f to color.copy(alpha = 0f), center = c, radius = r * u), r * u, c)
    }
}

private val Puffs = listOf(Triple(-1.5f, 0.2f, 1f), Triple(-0.5f, -0.2f, 1.3f), Triple(0.6f, -0.1f, 1.2f), Triple(1.6f, 0.25f, 0.95f), Triple(0f, 0.35f, 1.3f))

/** Mist over the road, behind the car. */
@Composable
fun Mist(strip: Boolean) {
    val kind = skyNow() ?: return
    if (kind != SkyKind.FOG && kind.rain < 80) return
    val night = dark
    val end = if (strip) 0.4f else END
    Canvas(Modifier.fillMaxSize()) {
        val mist = if (night) Color(0xFF8D959E) else Color(0xFFF2F4F6)
        val most = if (kind == SkyKind.FOG) (if (night) 0.42f else 0.85f) else 0.16f
        drawRect(Brush.verticalGradient(end - 0.2f to mist.copy(alpha = 0f), end to mist.copy(alpha = most), end + 0.14f to mist.copy(alpha = most * 0.6f), end + 0.4f to mist.copy(alpha = 0f)))
    }
}

/** Rain and far lightning, over the road and the car but under everything that is read. */
@Composable
fun BoxScope.WeatherInFront(strip: Boolean) {
    val kind = skyNow() ?: return
    val night = dark
    val end = if (strip) 0.4f else END
    if (kind.rain == 0) return
    val ms by ticking(if (strip) 45 else 33)
    Canvas(Modifier.fillMaxSize()) {
        // Only a faint light low in the clouds, and seldom: nothing here may draw the eye off the road
        if (kind == SkyKind.STORM) {
            val t = ms.mod(13_000f)
            val flash = if (t < 500) sin(t / 500 * Math.PI.toFloat()) * 0.22f else 0f
            if (flash > 0) drawRect(Brush.radialGradient(listOf(Color(0xFFD5DCFF).copy(alpha = flash), Color(0x00D5DCFF)), Offset(size.width * 0.6f, end * size.height), size.width * 0.5f), size = Size(size.width, end * size.height * 1.5f))
        }
        val color = if (night) Color(0xFFBFD0E6) else Color(0xFF4F6478)
        val count = if (strip) kind.rain * 2 / 3 else kind.rain
        repeat(count) { n ->
            // Those that seem nearer fall faster and are longer
            val near = 0.5f + 0.5f * spread(n, 0.43f)
            val long = 30 * near * density
            val y = (spread(n, 0.7549f) * size.height + ms * 0.95f * near * density).mod(size.height + long) - long
            val x = spread(n, 0.6180f) * size.width * 1.1f - y * 0.12f
            drawLine(color.copy(alpha = 0.5f * near), Offset(x, y), Offset(x - long * 0.12f, y + long), 1.6f * near * density)
        }
    }
}

/** Milliseconds since it came on screen, no finer than every [every]. */
@Composable
private fun ticking(every: Long): State<Float> = produceState(0f, every) {
    val from = withFrameNanos { it }
    while (true) {
        delay(every)
        withFrameNanos { value = (it - from) / 1e6f }
    }
}

/** Places that look thrown at random but are the same each time. */
private fun spread(n: Int, step: Float) = ((n + 1) * step + n * n * 0.137f).mod(1f)

/** How far down the first page the road, and with it the ground, ends. */
private const val END = 0.29f
