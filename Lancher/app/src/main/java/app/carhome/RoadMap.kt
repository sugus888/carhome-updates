package app.carhome

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.rememberTextMeasurer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

/** A road or river inside one cell; x and y take turns, in 1e-5 degrees from the middle of the cell. */
class MapLine(val kind: Int, val name: String, val points: ShortArray)

/** Reads map.bin; tools/build_map.py describes the format. */
class MapFile(buffer: ByteBuffer) {
    private val b = buffer.order(ByteOrder.LITTLE_ENDIAN)
    private val cells = b.getInt(0)

    fun lines(key: Int): List<MapLine> {
        var low = 0
        var high = cells - 1
        while (low < high) {
            val mid = (low + high) / 2
            if (b.getInt(4 + mid * 8) < key) low = mid + 1 else high = mid
        }
        if (cells == 0 || b.getInt(4 + low * 8) != key) return emptyList()
        var at = b.getInt(8 + low * 8)
        // After the last cell comes the end of the file, where a next key would be
        val end = b.getInt(if (low == cells - 1) 4 + cells * 8 else 16 + low * 8)
        return buildList {
            while (at < end) {
                val kind = b.get(at).toInt()
                val count = b.get(at + 1).toInt() and 255
                val length = b.get(at + 2).toInt() and 255
                val name = ByteArray(length) { b.get(at + 3 + it) }.decodeToString()
                at += 3 + length
                add(MapLine(kind, name, ShortArray(count * 2) { b.getShort(at + it * 2) }))
                at += count * 4
            }
        }
    }

    companion object {
        const val CELL = 0.02
        const val LAT0 = 5.0
        const val LON0 = 97.0
        const val KINDS = 6

        @Volatile private var opened: MapFile? = null

        /** Mapped, not read: only the cells on screen are ever loaded. Null when the file is missing. */
        fun open(c: Context): MapFile? = opened ?: runCatching {
            c.applicationContext.assets.openFd("map.bin").use { f ->
                f.createInputStream().use { MapFile(it.channel.map(FileChannel.MapMode.READ_ONLY, f.startOffset, f.length)) }
            }
        }.getOrNull()?.also { opened = it }
    }
}

private const val METRES_PER_DEGREE = 111_195.0

/** One cell ready to draw, in metres from its own middle with south down. */
private class MapCell(val lat: Double, val lon: Double, val roads: List<Path>, val names: List<Pair<String, Offset>>)

private fun loadCell(file: MapFile, cy: Int, cx: Int): MapCell {
    val lat = MapFile.LAT0 + (cy + 0.5) * MapFile.CELL
    val lon = MapFile.LON0 + (cx + 0.5) * MapFile.CELL
    val my = (METRES_PER_DEGREE / 1e5).toFloat()
    val mx = my * cos(Math.toRadians(lat)).toFloat()
    val roads = List(MapFile.KINDS) { Path() }
    val names = mutableListOf<Pair<String, Offset>>()
    file.lines(cy * 4096 + cx).forEach { line ->
        val p = line.points
        roads[line.kind].run {
            moveTo(p[0] * mx, -p[1] * my)
            for (i in 2 until p.size step 2) lineTo(p[i] * mx, -p[i + 1] * my)
        }
        if (line.name.isNotEmpty()) p.size.let { val m = it / 4 * 2; names += line.name to Offset(p[m] * mx, -p[m + 1] * my) }
    }
    return MapCell(lat, lon, roads, names)
}

/**
 * The roads around the car without any connection, heading up, fading into whatever is behind, with the [cameras] on them.
 * [whole] for a picture of its own, which fades nowhere. [still] is a fixed zoom for a map that a finger moves: no gliding, no arrow.
 * The way of [guide] shines on it.
 */
@Composable
fun RoadMap(drive: Drive, modifier: Modifier, cameras: List<Camera> = emptyList(), whole: Boolean = false, still: Float? = null, guide: Guidance? = null) {
    val lat = drive.lat ?: return
    val lon = drive.lon ?: return
    val c = LocalContext.current
    val cy = floor((lat - MapFile.LAT0) / MapFile.CELL).toInt()
    val cx = floor((lon - MapFile.LON0) / MapFile.CELL).toInt()
    val around = if (still != null && still < 0.15f) 3 else if (still != null && still < 0.3f) 2 else 1
    val cells by produceState(emptyList<MapCell>(), cy, cx, around) {
        val old = value
        value = withContext(Dispatchers.IO) {
            val file = MapFile.open(c) ?: return@withContext emptyList()
            (-around..around).flatMap { y -> (-around..around).map { x -> cy + y to cx + x } }.map { (y, x) ->
                old.find { floor((it.lat - MapFile.LAT0) / MapFile.CELL).toInt() == y && floor((it.lon - MapFile.LON0) / MapFile.CELL).toInt() == x }
                    ?: loadCell(file, y, x)
            }
        }
    }
    // Metres from a fixed point nearby, so that floats stay exact; a new point only after a jump or a long way
    var from by remember { mutableStateOf(lat to lon) }
    if (metres(from.first, from.second, lat, lon) > 20_000) from = lat to lon
    val squeeze = cos(Math.toRadians(from.first))
    fun east(v: Double) = ((v - from.second) * METRES_PER_DEGREE * squeeze).toFloat()
    fun south(v: Double) = ((from.first - v) * METRES_PER_DEGREE).toFloat()
    // Aim at where the car will be when the spring has caught up, so the arrow is not behind the car
    val lead = drive.speedKmh / 3.6 * GLIDE_LAG_S
    val way = Math.toRadians((drive.bearing ?: 0f).toDouble())
    val glideX by key(from) { animateFloatAsState(east(lon) + (lead * sin(way)).toFloat(), Glide, label = "x") }
    val glideY by key(from) { animateFloatAsState(south(lat) - (lead * cos(way)).toFloat(), Glide, label = "y") }
    var turn by remember { mutableFloatStateOf(drive.bearing ?: 0f) }
    LaunchedEffect(drive.bearing) { drive.bearing?.let { turn += shortTurn(turn, it) } }
    val heading by animateFloatAsState(turn, Glide, label = "heading")
    // Faster looks further ahead
    val glideZoom by animateFloatAsState(if (drive.speedKmh > 80) 0.20f else if (drive.speedKmh > 45) 0.28f else 0.38f, tween(2500), label = "zoom")

    // Only the next kilometres: a long way has thousands of points
    val route = guide?.route
    val piece = guide?.let { (it.at / 400).toInt() }
    val shine = remember(route, piece, from) {
        if (route == null || piece == null) null else Path().apply {
            var i = route.metres.binarySearch(piece * 400.0 - 50).let { if (it >= 0) it else -it - 2 }.coerceAtLeast(0)
            moveTo(east(route.x[i] / 1e5), south(route.y[i] / 1e5))
            while (++i < route.x.size) {
                lineTo(east(route.x[i] / 1e5), south(route.y[i] / 1e5))
                if (route.metres[i] > piece * 400.0 + 4500) break
            }
        }
    }

    val p = colors
    val night = dark
    // Strong enough to read at a glance in sunlight: every bigger road has a dark edge, motorways their own colour
    val land = if (night) Color(0xFF10141B) else Color(0xFFDFE5EA)
    val edge = if (night) Color(0xFF05070A) else Color(0xFF7C8896)
    val motorway = if (night) Color(0xFFFFB84D) else Color(0xFFF59A23)
    val main = if (night) Color(0xFFF2F5F9) else Color.White
    val minor = if (night) Color(0xFF9AA6B5) else Color(0xFF93A0AF)
    val water = if (night) Color(0xFF2F6FB5) else Color(0xFF6FA8DC)
    val measurer = rememberTextMeasurer(48)
    val spots = remember(cameras, cy, cx) { cameras.filter { abs(it.lat - lat) < 0.04 && abs(it.lon - lon) < 0.04 } }
    Canvas(
        if (whole) modifier else modifier.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
            drawContent()
            drawRect(Brush.verticalGradient(0.12f to Color.Transparent, 0.32f to Color.Black, 0.86f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
            drawRect(Brush.horizontalGradient(0f to Color.Black, 0.6f to Color.Black, 0.86f to Color.Transparent), blendMode = BlendMode.DstIn)
        }.graphicsLayer(rotationX = 34f, cameraDistance = 14f, transformOrigin = TransformOrigin(0.44f, 0.7f)),
    ) {
        val x = if (still == null) glideX else east(lon)
        val y = if (still == null) glideY else south(lat)
        val zoom = still ?: glideZoom
        val car = if (whole) center else Offset(size.width * 0.44f, size.height * 0.66f)
        val s = zoom * density
        val reach = size.height / s
        val near = cells.filter { abs(east(it.lon) - x) < reach + 1100 && abs(south(it.lat) - y) < reach + 1100 }
        fun roads(kind: Int, color: Color, width: Float) = near.forEach { cell ->
            withTransform({
                translate(car.x, car.y); rotate(-heading, Offset.Zero); scale(s, s, Offset.Zero); translate(east(cell.lon) - x, south(cell.lat) - y)
            }) { drawPath(cell.roads[kind], color, style = Stroke(width * density / s, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
        }
        drawRect(land, Offset(-size.width, -size.height), size * 3f)
        roads(5, water, 9f)
        roads(4, minor.copy(alpha = 0.75f), 2.6f)
        roads(3, minor, 4.5f)
        roads(2, edge, 10f)
        roads(1, edge, 12.5f)
        roads(0, edge, 15f)
        roads(2, main.copy(alpha = 0.85f), 6.5f)
        roads(1, main, 9f)
        roads(0, motorway, 11f)
        if (shine != null) withTransform({ translate(car.x, car.y); rotate(-heading, Offset.Zero); scale(s, s, Offset.Zero); translate(-x, -y) }) {
            fun line(color: Color, width: Float) = drawPath(shine, color, style = Stroke(width * density / s, cap = StrokeCap.Round, join = StrokeJoin.Round))
            line(p.accent.copy(alpha = 0.28f), 30f)
            line(edge, 17f)
            line(p.accent, 12f)
        }

        val a = Math.toRadians(-heading.toDouble())
        val placed = mutableListOf<Offset>()
        val seen = HashSet<String>()
        near.forEach { cell ->
            cell.names.forEach { (name, at) ->
                val dx = (east(cell.lon) - x + at.x) * s
                val dy = (south(cell.lat) - y + at.y) * s
                val spot = car + Offset((dx * cos(a) - dy * sin(a)).toFloat(), (dx * sin(a) + dy * cos(a)).toFloat())
                val inside = spot.x > size.width * 0.12f && spot.x < size.width * 0.66f && spot.y > size.height * 0.2f && spot.y < size.height * 0.92f
                if (!inside || placed.size >= 6 || name in seen) return@forEach
                if ((placed + car).any { abs(it.x - spot.x) < 150 * density && abs(it.y - spot.y) < 44 * density }) return@forEach
                seen += name
                placed += spot
                label(measurer, name, spot, 21 * density, p.ink, 700)
            }
        }

        // The user's own in the colour of the arrow, those of the app in red; a checkpoint is a square
        spots.forEach { spot ->
            val dx = (east(spot.lon) - x) * s
            val dy = (south(spot.lat) - y) * s
            val at = car + Offset((dx * cos(a) - dy * sin(a)).toFloat(), (dx * sin(a) + dy * cos(a)).toFloat())
            if (at.x < 0 || at.y < 0 || at.x > size.width || at.y > size.height) return@forEach
            val color = if (spot.mine) p.accent else AlertRed
            val r = 9 * density
            if (spot.mobile) {
                drawRect(Color.White, at - Offset(r + 2.5f * density, r + 2.5f * density), Size(2 * r + 5 * density, 2 * r + 5 * density))
                drawRect(color, at - Offset(r, r), Size(2 * r, 2 * r))
            } else {
                drawCircle(Color.White, r + 2.5f * density, at)
                drawCircle(color, r, at)
            }
        }

        if (still != null) return@Canvas
        val u = density * 1.5f
        val arrow = Path().apply { moveTo(car.x, car.y - 20 * u); lineTo(car.x + 14 * u, car.y + 15 * u); lineTo(car.x, car.y + 8 * u); lineTo(car.x - 14 * u, car.y + 15 * u); close() }
        drawCircle(Brush.radialGradient(listOf(p.accent.copy(alpha = 0.45f), Color.Transparent), car, 46 * u), 46 * u, car)
        drawPath(arrow, p.accent)
        drawPath(arrow, Color.White, style = Stroke(2 * u, join = StrokeJoin.Round))
    }
}
