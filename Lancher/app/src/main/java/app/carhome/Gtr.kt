package app.carhome

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.hypot
import kotlin.math.roundToInt

private val Red = Color(0xFFFF2A1C)
private val Ice = Color(0xFF9CC4FF)
private val Dim = Color(0xFF7F8896)
private val Chrome = listOf(0xFF717A88, 0xFFF1F4F8, 0xFF454C58, 0xFFC9D0DA, 0xFF2C323C, 0xFFE4E8EE, 0xFF717A88).map { Color(it) }
private const val FROM = 135f
private const val ROUND = 270f

/** Along the lower edge of the page. */
private val Tiles = listOf(Reading.WATER, Reading.OIL, Reading.INTAKE, Reading.THROTTLE, Reading.LOAD, Reading.VOLTS)

/** What [GtrPage] wants from the car. */
val GtrReadings = Tiles + Reading.RPM + Reading.BOOST

/** A page in the manner of a Japanese sports car: revs around the speed, boost on the left, the forces on the car on the right. */
@Composable
fun GtrPage() {
    val car by Obd.values.collectAsState()
    val peaks by Obd.peaks.collectAsState()
    val drive by Car.drive.collectAsState()
    val speed = smoothSpeed(drive)
    val kmh by remember { derivedStateOf { speed.value.roundToInt() } }
    Box(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF0C1017), Color(0xFF020305))))
            .background(Brush.radialGradient(listOf(Color(0x3D2F6BFF), Color.Transparent), radius = 700f)),
    ) {
        Row(Modifier.align(Alignment.TopCenter).padding(top = 34.dp), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
            GtrDial(Modifier.size(356.dp), Reading.BOOST, car[Reading.BOOST], peaks[Reading.BOOST], 0.5f, 1.5f) {
                T(car[Reading.BOOST]?.let { "%.2f".format(java.util.Locale.ROOT, it) } ?: "–", 50, color = Color.White, weight = 600)
                T("BOOST bar", 17, color = Ice, weight = 600)
            }
            GtrDial(Modifier.size(452.dp), Reading.RPM, car[Reading.RPM], peaks[Reading.RPM], 1000f, 6000f) {
                T(if (drive.gps) "$kmh" else "–", 112, color = Color.White, weight = 600)
                T("km/h", 20, color = Ice, weight = 600)
                T(car[Reading.RPM]?.let { "${(it / 10).roundToInt() * 10} rpm" } ?: "รอ OBD", 20, Modifier.padding(top = 2.dp), Dim, 500)
            }
            Force(drive, Modifier.size(356.dp))
        }
        Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 116.dp, start = 24.dp, end = 24.dp).fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
            for (r in Tiles) Tile(r, car[r], peaks[r], Modifier.weight(1f))
        }
    }
}

@Composable
private fun GtrDial(modifier: Modifier, r: Reading, value: Float?, peak: Float?, step: Float, red: Float, middle: @Composable ColumnScope.() -> Unit) = Box(modifier, Alignment.Center) {
    val m = rememberTextMeasurer(24)
    val at = animateFloatAsState((value ?: r.min).coerceIn(r.min, r.max), spring(dampingRatio = 1f, stiffness = 160f), label = "hand")
    fun angle(v: Float) = FROM + ROUND * (v - r.min) / (r.max - r.min)
    // Drawn once, whatever the hand does
    Canvas(Modifier.fillMaxSize().graphicsLayer {}) {
        val u = size.minDimension / 400
        drawCircle(Brush.sweepGradient(Chrome), 197 * u)
        drawCircle(Color.Black, 188 * u)
        drawCircle(Brush.radialGradient(0.45f to Color(0xFF05070B), 0.9f to Color(0xFF151B26), 1f to Color(0xFF07090D), center = center, radius = 186 * u), 186 * u)
        val rim = Size(348 * u, 348 * u)
        val corner = center - Offset(174 * u, 174 * u)
        drawArc(Color(0xFF39414F), FROM, ROUND, false, corner, rim, style = Stroke(3 * u))
        drawArc(Red, angle(red), FROM + ROUND - angle(red), false, corner, rim, style = Stroke(9 * u))
        val marks = ((r.max - r.min) / step).roundToInt()
        for (i in 0..marks * 5) {
            val v = r.min + i * step / 5
            val big = i % 5 == 0
            drawLine(if (v >= red - 0.001f) Red else Color.White, spot(angle(v), 168 * u), spot(angle(v), (if (big) 144 else 157) * u), (if (big) 5f else 2f) * u)
        }
        for (i in 0..marks) (r.min + i * step).let {
            figure(m, number(it / r.per, if (step < 1) 1 else 0), spot(angle(it), 121 * u), 30 * u, if (it >= red - 0.001f) Red else Color.White, 700)
        }
        figure(m, if (r == Reading.RPM) "x1000 r/min" else "TURBO", center + Offset(0f, 148 * u), 16 * u, Dim, 600)
    }
    Canvas(Modifier.fillMaxSize().graphicsLayer {}) {
        val u = size.minDimension / 400
        if (value != null) drawArc(
            Brush.radialGradient(0.7f to Color.Transparent, 1f to (if (at.value >= red) Red else Color(0xFF3F86FF)).copy(alpha = 0.55f), center = center, radius = 176 * u),
            FROM, angle(at.value) - FROM, true, center - Offset(176 * u, 176 * u), Size(352 * u, 352 * u),
        )
        if (peak != null) drawCircle(Color(0xFFFFB020), 5 * u, spot(angle(peak.coerceIn(r.min, r.max)), 180 * u))
        // Only the outer part of the hand: the figures have the middle
        rotate(angle(at.value), center) {
            val o = center
            drawLine(Red.copy(alpha = 0.35f), o + Offset(98 * u, 0f), o + Offset(170 * u, 0f), 14 * u, StrokeCap.Round)
            drawPath(Path().apply { moveTo(o.x + 92 * u, o.y - 5 * u); lineTo(o.x + 174 * u, o.y - 1.8f * u); lineTo(o.x + 174 * u, o.y + 1.8f * u); lineTo(o.x + 92 * u, o.y + 5 * u); close() }, Red)
        }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) { middle() }
}

/** Where the people in the car are pushed to: forward on braking, outward in a curve. Up to 1 G. */
@Composable
private fun Force(drive: Drive, modifier: Modifier) = Box(modifier, Alignment.Center) {
    val m = rememberTextMeasurer(8)
    val along = if (drive.gps) (drive.accel / 9.81).toFloat() else 0f
    val side = if (drive.gps) drive.sideG else 0f
    val x = animateFloatAsState(-side, spring(dampingRatio = 1f, stiffness = 90f), label = "side")
    val y = animateFloatAsState(along, spring(dampingRatio = 1f, stiffness = 90f), label = "along")
    val trail = remember { mutableStateListOf<Offset>() }
    LaunchedEffect(Unit) {
        while (true) {
            trail += Offset(x.value, y.value)
            if (trail.size > 24) trail.removeAt(0)
            delay(120)
        }
    }
    Canvas(Modifier.fillMaxSize().graphicsLayer {}) {
        val u = size.minDimension / 400
        drawCircle(Brush.sweepGradient(Chrome), 197 * u)
        drawCircle(Color.Black, 188 * u)
        drawCircle(Brush.radialGradient(listOf(Color(0xFF16233B), Color(0xFF05070B)), center, 186 * u), 186 * u)
        for (ring in 1..4) drawCircle(if (ring % 2 == 0) Color(0xFF6A7C9C) else Color(0xFF2C3850), ring * 35 * u, style = Stroke((if (ring % 2 == 0) 2f else 1.4f) * u))
        drawLine(Color(0xFF3A4965), center - Offset(150 * u, 0f), center + Offset(150 * u, 0f), 1.6f * u)
        drawLine(Color(0xFF3A4965), center - Offset(0f, 150 * u), center + Offset(0f, 150 * u), 1.6f * u)
        figure(m, "0.5", center + Offset(52 * u, -53 * u), 15 * u, Dim, 600)
        figure(m, "1.0 G", center + Offset(112 * u, -105 * u), 15 * u, Dim, 600)
        figure(m, "เบรก", center + Offset(0f, -163 * u), 19 * u, Ice, 600, 0f)
        figure(m, "เร่ง", center + Offset(0f, 163 * u), 19 * u, Ice, 600, 0f)
    }
    Canvas(Modifier.fillMaxSize().graphicsLayer {}) {
        val u = size.minDimension / 400
        fun place(p: Offset) = p.getDistance().let { d -> center + (if (d > 1.15f) p * (1.15f / d) else p) * (140 * u) }
        trail.forEachIndexed { i, p -> drawCircle(Red.copy(alpha = 0.3f * i / trail.size), (3 + 6f * i / trail.size) * u, place(p)) }
        val dot = place(Offset(x.value, y.value))
        drawCircle(Brush.radialGradient(listOf(Red.copy(alpha = 0.7f), Color.Transparent), dot, 30 * u), 30 * u, dot)
        drawCircle(Color.White, 11 * u, dot)
        drawCircle(Red, 8 * u, dot)
    }
    T(if (drive.gps) "%.2f G".format(java.util.Locale.ROOT, hypot(along, side)) else "รอ GPS", 24, Modifier.align(Alignment.Center).padding(top = 212.dp), Color.White, 600)
}

@Composable
private fun Tile(r: Reading, value: Float?, peak: Float?, modifier: Modifier) = Column(
    modifier.background(Brush.verticalGradient(listOf(Color(0xFF1A212D), Color(0xFF0A0D13))), RoundedCornerShape(10.dp)).border(1.5.dp, Color(0xFF39424F), RoundedCornerShape(10.dp)).padding(12.dp, 7.dp),
) {
    val hot = value != null && r.warn != null && value >= r.warn
    T(r.face.replace('\n', ' '), 15, color = if (hot) Red else Ice, weight = 600)
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        T(value?.let { number(it, r.digits) } ?: "–", 32, color = if (hot) Red else Color.White, weight = 600)
        T(r.unit, 16, Modifier.padding(bottom = 5.dp), Dim)
    }
    Canvas(Modifier.padding(top = 3.dp).fillMaxWidth().height(12.dp)) {
        val n = 16
        val w = size.width / n
        fun part(v: Float) = ((v - r.min) / (r.max - r.min)).coerceIn(0f, 1f)
        for (i in 0 until n) {
            val from = i / n.toFloat()
            val warm = r.warn != null && from >= part(r.warn) - 0.001f
            val lit = value != null && from < part(value)
            drawRect((if (warm) Red else Color(0xFF4C93FF)).copy(alpha = if (lit) 1f else 0.16f), Offset(i * w, 0f), Size(w * 0.72f, size.height))
        }
        if (peak != null) drawRect(Color(0xFFFFB020), Offset((part(peak) * size.width - 2 * density).coerceAtLeast(0f), 0f), Size(2.5f * density, size.height))
    }
}
