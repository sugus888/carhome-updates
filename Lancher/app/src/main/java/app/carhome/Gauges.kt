package app.carhome

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.animateFloatAsState
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val Directions = listOf("เหนือ", "ตะวันออกเฉียงเหนือ", "ตะวันออก", "ตะวันออกเฉียงใต้", "ใต้", "ตะวันตกเฉียงใต้", "ตะวันตก", "ตะวันตกเฉียงเหนือ")

/** The name of the direction that [bearing] degrees is closest to. */
fun directionName(bearing: Float) = Directions[(bearing / 45).roundToInt().mod(8)]

@Composable
fun GaugePage(onTab: (Tab) -> Unit) {
    val c = LocalContext.current
    val drive by Car.drive.collectAsState()
    val limit = limitNow(Car.config.collectAsState().value, drive)
    val trip = drive.trip
    val p = colors
    var limitOpen by remember { mutableStateOf(false) }
    val (steady, tone) = speedTone(if (drive.gps) drive.speedKmh.roundToInt() else 0)

    Box(
        Modifier.fillMaxSize().background(Brush.verticalGradient(if (dark) listOf(Color(0xFF151A22), Color(0xFF07090C)) else listOf(Color(0xFFF1F4F7), Color(0xFFC9D2DB))))
            .drawBehind {
                // Light from the main dial, as in a dark cabin
                val middle = Offset(size.width / 2, size.height * 0.38f)
                drawCircle(Brush.radialGradient(listOf(steady.copy(alpha = 0.22f), Color.Transparent), middle, size.height * 0.75f), size.height * 0.75f, middle)
            },
    ) {
        Dial(Modifier.align(Alignment.TopStart).padding(start = 26.dp, top = 146.dp).size(372.dp), -6f, 6f, 2f, drive.accel.toFloat(), signed(drive.accel), "ม./วิ²", "− Dcc  |  Acc +", if (drive.accel < -0.2) p.danger else p.accent)
        Compass(Modifier.align(Alignment.TopEnd).padding(end = 26.dp, top = 146.dp).size(372.dp), drive.bearing)
        Dial(
            Modifier.align(Alignment.TopCenter).padding(top = 14.dp).size(506.dp).tile(Color.Transparent, 253.dp) { limitOpen = true }, 0f, 180f, 20f,
            speedTarget(drive), if (drive.gps) "${drive.speedKmh.roundToInt()}" else "–", "กม./ชม.",
            limit?.takeIf { it.kmh > 0 }?.let { if (it.estimated) "จำกัดราว ${it.kmh}" else "จำกัด ${it.kmh}" } ?: "ความเร็ว", tone, limit?.kmh?.toFloat()?.takeIf { it > 0 },
        )
        T(clock().hhmm(), 52, Modifier.padding(30.dp, 18.dp), weight = 300)
        Mic(Modifier.align(Alignment.TopEnd).padding(24.dp).size(84.dp, 68.dp)) { Launch.assistant(c) }

        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(24.dp, 20.dp).height(148.dp), Arrangement.spacedBy(18.dp)) {
            val shape = RoundedCornerShape(26.dp)
            val panel = if (dark) listOf(Color(0xFF1D232D), Color(0xFF11151B)) else listOf(Color.White, Color(0xFFE6EBF0))
            Row(
                Modifier.weight(1f).fillMaxHeight().background(Brush.verticalGradient(panel), shape).border(1.dp, p.ink.copy(alpha = 0.12f), shape),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Stat(R.drawable.ic_gauge, "เฉลี่ย", trip.averageKmh, "กม./ชม.", p.ink)
                Rule()
                Stat(R.drawable.ic_flag, "สูงสุด", trip.maxKmh, "กม./ชม.", p.near)
                Rule()
                Stat(R.drawable.ic_satellite, "ความสูง", drive.altitude, "ม.", p.ink)
            }
            Column(Modifier.width(420.dp), Arrangement.spacedBy(10.dp)) {
                val camera = drive.camera
                val watched = drive.roadLimit?.watched == true
                Row(
                    Modifier.fillMaxWidth().weight(1f).background(if (camera != null) p.accent else p.ink.copy(alpha = 0.07f), RoundedCornerShape(18.dp)),
                    Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
                ) {
                    Icon(camera?.icon ?: if (watched) R.drawable.ic_device_cctv else R.drawable.ic_satellite, 26, if (camera != null) p.onAccent else p.accent)
                    if (camera != null) T(camera.text(), 20, color = p.onAccent, weight = 600)
                    else if (watched) T(WATCHED_ROAD, 20, weight = 500)
                    else T(if (drive.gps) "GPS ±${drive.accuracyM?.toInt() ?: "–"} ม." else "กำลังหา GPS", 20, weight = 500)
                }
                Tabs(Tab.GAUGE, Modifier.fillMaxWidth(), onTab)
            }
        }
        if (limitOpen) LimitSheet(4) { limitOpen = false }
    }
}

@Composable
private fun Rule() = Box(Modifier.size(1.dp, 84.dp).background(colors.ink.copy(alpha = 0.14f)))

@Composable
private fun RowScope.Stat(icon: Int, name: String, value: Double?, unit: String, tone: Color) = Column(
    Modifier.weight(1f), Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, 22, colors.sub)
        T(name, 19, color = colors.sub)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        T(value?.roundToInt()?.toString() ?: "–", 50, Modifier.alignByBaseline(), tone, 500)
        T(unit, 18, Modifier.alignByBaseline(), colors.sub)
    }
}

private fun DrawScope.at(degrees: Float, radius: Float): Offset {
    val a = Math.toRadians(degrees.toDouble())
    return Offset(center.x + radius * cos(a).toFloat(), center.y + radius * sin(a).toFloat())
}

/** The metal rim and the face that every dial shares. */
private fun DrawScope.face(u: Float, night: Boolean) {
    drawCircle(Brush.radialGradient(0.9f to Color.Black.copy(alpha = if (night) 0.6f else 0.22f), 1f to Color.Transparent, center = center, radius = 212 * u), 212 * u)
    val metal = if (night) listOf(0xFF3A424E, 0xFF97A3B2, 0xFF2A313B, 0xFF59636F, 0xFF20262E, 0xFF7C8896, 0xFF3A424E) else listOf(0xFFB9C3CD, 0xFFFFFFFF, 0xFF98A4B0, 0xFFE8EDF2, 0xFF8C98A5, 0xFFFFFFFF, 0xFFB9C3CD)
    drawCircle(Brush.sweepGradient(metal.map { Color(it) }), 198 * u)
    val glass = if (night) listOf(Color(0xFF232A35), Color(0xFF10141A), Color(0xFF07090C)) else listOf(Color.White, Color(0xFFF1F4F7), Color(0xFFD9E0E7))
    drawCircle(Brush.radialGradient(glass, center, 193 * u), 193 * u)
}

/** The raised disc in the middle that carries the figure, so that the hand never crosses it. */
private fun DrawScope.hub(u: Float, night: Boolean, tone: Color) {
    drawCircle(Brush.radialGradient(0.8f to tone.copy(alpha = 0.3f * tone.alpha), 1f to Color.Transparent, center = center, radius = 112 * u), 112 * u)
    drawCircle(Brush.verticalGradient(if (night) listOf(Color(0xFF2C3440), Color(0xFF0D1015)) else listOf(Color.White, Color(0xFFDDE4EA)), center.y - 90 * u, center.y + 90 * u), 90 * u)
    drawCircle(tone.copy(alpha = 0.55f * tone.alpha), 90 * u, style = Stroke(1.5f * u))
}

/** A scale from [min] to [max] that fills from zero up to [value] in [tone], with a red mark at [limit]. */
@Composable
private fun Dial(
    modifier: Modifier, min: Float, max: Float, step: Float, value: Float,
    text: String, unit: String, title: String, tone: Color, limit: Float? = null,
) {
    val m = rememberTextMeasurer(64)
    val at by animateFloatAsState(value.coerceIn(min, max), Glide, label = "needle")
    val p = colors
    val night = dark
    Canvas(modifier) {
        val u = size.width / 424
        fun angle(v: Float) = 135f + 270f * (v - min) / (max - min)
        fun arc(brush: Color, from: Float, to: Float, r: Float, wide: Float) =
            drawArc(brush, minOf(from, to), abs(to - from), false, center - Offset(r * u, r * u), Size(2 * r * u, 2 * r * u), style = Stroke(wide * u))
        face(u, night)
        arc(p.ink.copy(alpha = 0.1f), 135f, 405f, 180f, 12f)
        if (limit != null && limit < max) arc(SignRed.copy(alpha = 0.45f), angle(limit), 405f, 180f, 12f)
        val zero = angle(0f.coerceIn(min, max))
        if (abs(angle(at) - zero) > 0.5f) {
            for ((wide, alpha) in listOf(30f to 0.1f, 21f to 0.16f)) arc(tone.copy(alpha = alpha * tone.alpha), zero, angle(at), 180f, wide)
            arc(tone, zero, angle(at), 180f, 12f)
        }
        val marks = ((max - min) / step).roundToInt()
        for (i in 0..marks * 4) {
            val v = min + i * step / 4
            val big = i % 4 == 0
            val passed = if (v >= 0) v <= at + 0.01f else v >= at - 0.01f
            drawLine(if (passed) p.ink else p.sub.copy(alpha = 0.7f), at(angle(v), 168 * u), at(angle(v), (if (big) 154 else 161) * u), (if (big) 3.5f else 1.6f) * u, StrokeCap.Round)
            if (big) label(m, "${v.roundToInt()}".replace('-', '−'), at(angle(v), 131 * u), 23 * u, if (passed) p.ink else p.sub, 500)
        }
        if (limit != null && limit < max) drawLine(SignRed, at(angle(limit), 154 * u), at(angle(limit), 190 * u), 6 * u, StrokeCap.Round)
        // The hand runs from the disc to the scale and fades towards the disc, so that figures stay readable below it
        rotate(angle(at)) {
            val blade = Path().apply {
                moveTo(center.x + 176 * u, center.y - 1.4f * u); lineTo(center.x + 176 * u, center.y + 1.4f * u)
                lineTo(center.x + 88 * u, center.y + 5.5f * u); lineTo(center.x + 88 * u, center.y - 5.5f * u); close()
            }
            val reach = Brush.horizontalGradient(listOf(tone.copy(alpha = 0.3f * tone.alpha), if (night) lerp(tone, Color.White, 0.55f) else tone), center.x + 88 * u, center.x + 176 * u)
            drawPath(blade, tone.copy(alpha = 0.25f * tone.alpha), style = Stroke(7 * u))
            drawPath(blade, reach)
        }
        hub(u, night, tone)
        label(m, text, center + Offset(0f, -10 * u), (if (text.length > 3) 60 else 74) * u, p.ink, 500)
        label(m, unit, center + Offset(0f, 42 * u), 19 * u, p.sub, 400)
        label(m, title, center + Offset(0f, 158 * u), 20 * u, if (limit != null) p.ink else p.sub, 500)
    }
}

/** The card turns below a fixed mark at the top, as in a ship: the way ahead is always up. */
@Composable
private fun Compass(modifier: Modifier, bearing: Float?) {
    val m = rememberTextMeasurer(32)
    // Keep turning the short way round when passing north
    var turn by remember { mutableFloatStateOf(bearing ?: 0f) }
    LaunchedEffect(bearing) { if (bearing != null) turn += shortTurn(turn, bearing) }
    val at by animateFloatAsState(turn, Glide, label = "compass")
    val p = colors
    val night = dark
    Canvas(modifier) {
        val u = size.width / 424
        face(u, night)
        drawCircle(p.ink.copy(alpha = 0.1f), 180 * u, style = Stroke(12 * u))
        for (d in 0 until 360 step 6) {
            val big = d % 30 == 0
            val a = d - at - 90
            drawLine(if (big) p.ink else p.sub.copy(alpha = 0.7f), at(a, 168 * u), at(a, (if (big) 154 else 161) * u), (if (big) 3.5f else 1.6f) * u, StrokeCap.Round)
            if (big && d % 90 != 0) label(m, "$d", at(a, 133 * u), 17 * u, p.sub, 400)
        }
        listOf("N", "E", "S", "W").forEachIndexed { i, t -> label(m, t, at(i * 90f - at - 90, 128 * u), 34 * u, if (i == 0) SignRed else p.ink, 600) }
        hub(u, night, p.accent)
        val mark = Path().apply { moveTo(center.x, center.y - 164 * u); lineTo(center.x - 11 * u, center.y - 190 * u); lineTo(center.x + 11 * u, center.y - 190 * u); close() }
        drawPath(mark, p.accent)
        label(m, bearing?.let { "${it.roundToInt() % 360}°" } ?: "–", center + Offset(0f, -10 * u), 56 * u, p.ink, 500)
        if (bearing != null) label(m, directionName(bearing), center + Offset(0f, 36 * u), 17 * u, p.sub, 400)
    }
}
