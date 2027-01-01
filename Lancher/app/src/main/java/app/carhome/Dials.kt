package app.carhome

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** One gauge as the driver set it up: what it shows, where its scale ends and from where on it warns, null for never. */
data class GaugeSpec(val reading: Reading, val max: Float = reading.max, val warn: Float? = reading.warn) {
    fun text() = "${reading.name}:$max:${warn ?: ""}"

    companion object {
        fun parse(s: String): GaugeSpec? {
            val p = s.split(":")
            val r = Reading.entries.find { it.name == p[0] } ?: return null
            return GaugeSpec(r, p.getOrNull(1)?.toFloatOrNull()?.takeIf { it > r.min } ?: r.max, p.getOrNull(2)?.toFloatOrNull())
        }
    }
}

val FirstGauges = listOf(Reading.MAP, Reading.WATER, Reading.INTAKE, Reading.RPM, Reading.THROTTLE, Reading.VOLTS).map { GaugeSpec(it) }

fun gaugesText(pages: List<List<GaugeSpec>>) = pages.joinToString("|") { page -> page.joinToString(",") { it.text() } }

fun readGauges(s: String) = s.split("|").map { page -> page.split(",").mapNotNull { GaugeSpec.parse(it) } }.filter { it.isNotEmpty() }.ifEmpty { listOf(FirstGauges) }

/** [page] with [n] gauges: the last ones go, or new ones come that it does not have yet. */
fun resized(page: List<GaugeSpec>, n: Int) = (page + Reading.entries.filter { r -> page.none { it.reading == r } }.map { GaugeSpec(it) }).take(n)

/** The next round number of 1, 2 or 5 and noughts that is not below [raw]. */
fun niceStep(raw: Float): Float {
    val ten = 10f.pow(floor(log10(raw)))
    return listOf(1f, 2f, 5f, 10f).first { raw <= it * ten * 1.001f } * ten
}

/** From one figure on the scale to the next. */
fun GaugeSpec.step() = niceStep((max - reading.min) / 10)

/** With the next longer or shorter scale that ends on a figure; a shorter one takes the warning along, which would otherwise never come. */
fun GaugeSpec.stretched(up: Boolean): GaugeSpec {
    var end = max
    repeat(12) {
        end += if (up) step() else -step()
        if (end > reading.max * 2 || end - reading.min < step()) return this
        val new = copy(max = end, warn = warn?.let { minOf(it, end) })
        val parts = (end - reading.min) / new.step()
        if (abs(parts - parts.roundToInt()) < 0.01f) return new
    }
    return this
}

enum class GaugeFace(val label: String, val lit: Color, val edge: Color, val ink: Color, val small: Color, val series: Color, val hand: Color, val night: Boolean = false) {
    NIGHT_WHITE("เรืองแสง ขาว", Color(0xFF0B0B0E), Color(0xFF020203), Color(0xFFF4F6FA), Color(0xFFC9CED6), Color(0xFFFFC23C), Color(0xFFFF1E1E), night = true),
    NIGHT_RED("เรืองแสง แดง", Color(0xFF0E0707), Color(0xFF030101), Color(0xFFFF2A2E), Color(0xFFE0282B), Color(0xFFFFC23C), Color(0xFFFF1E1E), night = true),
    NIGHT_BLUE("เรืองแสง ฟ้า", Color(0xFF070B10), Color(0xFF010203), Color(0xFF45B4FF), Color(0xFF3C9DDF), Color(0xFFFFC23C), Color(0xFFFF1E1E), night = true),
    WHITE("ขาว เข็มแดง", Color(0xFFFFFFFF), Color(0xFFCBD3E4), Color(0xFF15181F), Color(0xFF3A404C), Color(0xFF2E63C4), Color(0xFFE8301C)),
    BLACK("ดำ เข็มแดง", Color(0xFF1C2028), Color(0xFF0A0C10), Color(0xFFF2F5FA), Color(0xFFB4BCC8), Color(0xFF6F9BFF), Color(0xFFFF3B25)),
    AMBER("ดำ ตัวเลขส้ม", Color(0xFF1A1612), Color(0xFF0B0907), Color(0xFFFFA02E), Color(0xFFD98A2A), Color(0xFFFFC98A), Color(0xFFFFF3E0)),
}

private val Lens = Color(0xFF14161C)
private val Mark = Color(0xFFFF4A26)
private const val START = 98f
private const val SWEEP = 262f

fun DrawScope.spot(degrees: Float, r: Float): Offset {
    val a = Math.toRadians(degrees.toDouble())
    return center + Offset(r * cos(a).toFloat(), r * sin(a).toFloat())
}

/** Slanted figures, as on the dials of a sports car. */
fun DrawScope.figure(m: TextMeasurer, text: String, middle: Offset, size: Float, color: Color, weight: Int = 500, slant: Float = -0.16f) {
    val t = m.measure(
        text,
        TextStyle(
            color = color, fontSize = size.toSp(), lineHeight = (size * 0.98f).toSp(), fontWeight = FontWeight(weight), fontFamily = Anuphan, fontFeatureSettings = "tnum",
            textAlign = TextAlign.Center, textGeometricTransform = TextGeometricTransform(1.12f, slant),
        ),
    )
    drawText(t, topLeft = middle - Offset(t.size.width / 2f, t.size.height / 2f))
}

fun number(v: Float, digits: Int) = "%.${digits}f".format(java.util.Locale.ROOT, v).let { if (it.toFloat() == 0f) it.removePrefix("-") else it.replace('-', '−') }

/** A round gauge with its scale from the bottom round to the right, and what else there is to know in the free quarter. */
@Composable
fun RaceDial(spec: GaugeSpec, face: GaugeFace, value: Float?, peak: Float?, modifier: Modifier) {
    if (face.night) return NightDial(spec, face, value, peak, modifier)
    val r = spec.reading
    val m = rememberTextMeasurer(48)
    val at = animateFloatAsState((value ?: r.min).coerceIn(r.min, spec.max), spring(dampingRatio = 1f, stiffness = 140f), label = "hand")
    val high = spec.warn != null && value != null && value >= spec.warn
    val lamp = blink(high, 350)
    fun angle(v: Float) = START + SWEEP * (v - r.min) / (spec.max - r.min)

    Box(modifier) {
        // The dial never changes while driving. In a layer of its own it is drawn once, however often the hand moves
        Canvas(Modifier.fillMaxSize().graphicsLayer {}) {
            val u = size.minDimension / 424
            drawCircle(Brush.verticalGradient(listOf(Color(0xFF2A2F3C), Color(0xFF0D0F16))), 208 * u)
            drawCircle(Color(0xFF161922), 204 * u)
            for (i in 0 until 12) {
                val a = i * 30f + 8
                drawArc(Color.Black.copy(alpha = 0.5f), a, 14f, false, center - Offset(193 * u, 193 * u), Size(386 * u, 386 * u), style = Stroke(3 * u, cap = StrokeCap.Round))
            }
            drawCircle(Brush.sweepGradient(listOf(0xFF8E97A6, 0xFFF4F7FB, 0xFF5C6472, 0xFFDDE3EC, 0xFF8E97A6).map { Color(it) }), 181 * u)
            drawCircle(Color.Black.copy(alpha = 0.75f), 177 * u)
            drawCircle(Brush.radialGradient(0.55f to face.lit, 1f to face.edge, center = center, radius = 175 * u), 175 * u)

            val step = spec.step()
            val marks = ((spec.max - r.min) / step + 0.01f).toInt()
            for (i in 0..marks * 5) {
                val v = r.min + i * step / 5
                val big = i % 5 == 0
                drawLine(face.ink, spot(angle(v), 170 * u), spot(angle(v), (if (big) 149 else 160) * u), (if (big) 4f else 1.7f) * u)
            }
            val shown = if (r.per > 1) step / r.per else step
            val digits = if (shown >= 1) 0 else if (shown >= 0.1f) 1 else 2
            for (i in 0..marks) (r.min + i * step).let { figure(m, number(it / r.per, digits), spot(angle(it), 123 * u), 27 * u, face.ink) }

            figure(m, "CITY TURBO", center + Offset(4 * u, -58 * u), 17 * u, face.small, 600, -0.3f)
            figure(m, r.face, center + Offset(72 * u, (if ('\n' in r.face) 50 else 54) * u), (if ('\n' in r.face) 21 else 23) * u, face.ink)
            figure(m, r.unit, center + Offset(-38 * u, 78 * u), 16 * u, face.small)

            // The smoked window with the warning lamp and the highest value
            val far = 138f
            val left = 24f
            val top = 82f
            fun rim(x: Float) = sqrt(far * far - x * x)
            val window = Path().apply {
                moveTo(center.x + (left + 8) * u, center.y + top * u)
                lineTo(center.x + (rim(top) - 5) * u, center.y + top * u)
                val from = Math.toDegrees(asin((top + 5) / far).toDouble()).toFloat()
                val to = 90 - Math.toDegrees(asin((left + 3) / far).toDouble()).toFloat()
                arcTo(Rect(center, far * u), from, to - from, false)
                quadraticTo(center.x + left * u, center.y + rim(left) * u, center.x + left * u, center.y + (rim(left) - 9) * u)
                lineTo(center.x + left * u, center.y + (top + 8) * u)
                quadraticTo(center.x + left * u, center.y + top * u, center.x + (left + 8) * u, center.y + top * u)
                close()
            }
            drawPath(window, Lens)
            drawPath(window, Brush.verticalGradient(listOf(Color(0x38FFFFFF), Color.Transparent), center.y + top * u, center.y + (top + 22) * u))
            drawPath(window, Color(0xFF6B7280), style = Stroke(1.4f * u))
            figure(m, "PEAK", center + Offset(74 * u, 92 * u), 10 * u, Color(0xFF9AA4B2), 600, 0f)

            // Along the rim, letter by letter
            val series = "HATCHBACK RS"
            series.forEachIndexed { i, ch ->
                val a = 80f - i * 5f
                if (ch != ' ') rotate(a - 90, spot(a, 157 * u)) { figure(m, "$ch", spot(a, 157 * u), 13.5f * u, face.series, 600, 0f) }
            }

            // On the outer ring: where the warning starts. At rest at the top when there is none
            val here = spec.warn?.coerceIn(r.min, spec.max)?.let(::angle) ?: 270f
            rotate(here, center) {
                val tip = center.x + 179 * u
                drawPath(Path().apply { moveTo(tip, center.y); lineTo(tip + 25 * u, center.y - 13 * u); lineTo(tip + 25 * u, center.y + 13 * u); close() }, if (spec.warn != null) Mark else Color(0xFF59606E))
            }
        }
        Canvas(Modifier.fillMaxSize().graphicsLayer {}) {
            val u = size.minDimension / 424
            if (high) {
                drawCircle(Mark.copy(alpha = 0.9f * lamp), 194 * u, style = Stroke(20 * u))
                drawCircle(Brush.radialGradient(listOf(Mark.copy(alpha = lamp), Color.Transparent), center + Offset(38 * u, 103 * u), 22 * u), 22 * u, center + Offset(38 * u, 103 * u))
            }
            drawCircle(if (high) Mark.copy(alpha = lamp) else Color(0xFF3A4150), 7.5f * u, center + Offset(38 * u, 103 * u))
            if (peak != null) number(peak, r.digits).let { figure(m, it, center + Offset(67 * u, 108 * u), (if (it.length > 3) 14 else 17) * u, Color.White, 600, 0f) }
            figure(m, value?.let { number(it, r.digits) } ?: "–", center + Offset(-38 * u, 54 * u), 29 * u, face.ink, 600)

            fun hand(shift: Offset, main: Color, tail: Color) = rotate(angle(at.value), center + shift) {
                val o = center + shift
                drawLine(tail, o - Offset(40 * u, 0f), o, 11 * u, StrokeCap.Round)
                drawPath(Path().apply { moveTo(o.x, o.y - 5 * u); lineTo(o.x + 162 * u, o.y - 1.6f * u); lineTo(o.x + 162 * u, o.y + 1.6f * u); lineTo(o.x, o.y + 5 * u); close() }, main)
            }
            hand(Offset(3 * u, 5 * u), Color.Black.copy(alpha = 0.22f), Color.Black.copy(alpha = 0.16f))
            hand(Offset.Zero, face.hand, Color(0xFFE9EDF4))
            drawCircle(Color.Black.copy(alpha = 0.18f), 30 * u, center + Offset(1.5f * u, 3 * u))
            drawCircle(Brush.verticalGradient(if (face == GaugeFace.WHITE) listOf(Color.White, Color(0xFFC9D0DD)) else listOf(Color(0xFF3B424F), Color(0xFF161A21)), center.y - 28 * u, center.y + 28 * u), 28 * u)
        }
    }
}

/** A black dial in a silver ring where only the figures, the marks and the hand are lit, as on the gauges people fit to a race car. */
@Composable
private fun NightDial(spec: GaugeSpec, face: GaugeFace, value: Float?, peak: Float?, modifier: Modifier) {
    val r = spec.reading
    val m = rememberTextMeasurer(48)
    val at = animateFloatAsState((value ?: r.min).coerceIn(r.min, spec.max), spring(dampingRatio = 1f, stiffness = 140f), label = "hand")
    val high = spec.warn != null && value != null && value >= spec.warn
    val lamp = blink(high, 350)
    fun angle(v: Float) = START + SWEEP * (v - r.min) / (spec.max - r.min)

    Box(modifier) {
        Canvas(Modifier.fillMaxSize().graphicsLayer {}) {
            val u = size.minDimension / 424
            drawCircle(Brush.linearGradient(listOf(0xFFF4F2EE, 0xFFA9A6A1, 0xFFD9D6D1, 0xFF77746F).map { Color(it) }, center - Offset(150 * u, 150 * u), center + Offset(150 * u, 150 * u)), 210 * u)
            drawCircle(Color(0xFF55524E), 192 * u)
            drawCircle(Color(0xFF050507), 188 * u)
            drawCircle(Brush.radialGradient(0f to face.lit, 1f to face.edge, center = center, radius = 186 * u), 186 * u)

            val step = spec.step()
            val marks = ((spec.max - r.min) / step + 0.01f).toInt()
            spec.warn?.coerceIn(r.min, spec.max)?.let { w ->
                drawArc(Mark, angle(w), angle(spec.max) - angle(w), false, center - Offset(182 * u, 182 * u), Size(364 * u, 364 * u), style = Stroke(5 * u))
            }
            for (i in 0..marks * 10) {
                val a = angle(r.min + i * step / 10)
                val (length, width) = if (i % 10 == 0) 24 to 5f else if (i % 5 == 0) 16 to 3.4f else 9 to 2f
                drawLine(face.ink, spot(a, 175 * u), spot(a, (175 - length) * u), width * u)
            }
            val shown = if (r.per > 1) step / r.per else step
            val digits = if (shown >= 1) 0 else if (shown >= 0.1f) 1 else 2
            for (i in 0..marks) (r.min + i * step).let { figure(m, number(it / r.per, digits), spot(angle(it), (if (it / r.per >= 100) 115 else 122) * u), 30 * u, face.ink, 600, -0.2f) }

            figure(m, "CITY TURBO", center + Offset(2 * u, -44 * u), 17 * u, face.ink, 700, -0.3f)
            figure(m, r.face, center + Offset(78 * u, 44 * u), (if ('\n' in r.face) 20 else 23) * u, face.ink, 700, -0.2f)
            figure(m, r.unit, center + Offset(52 * u, 124 * u), 17 * u, face.small, 600)
        }
        Canvas(Modifier.fillMaxSize().graphicsLayer {}) {
            val u = size.minDimension / 424
            if (high) drawCircle(Mark.copy(alpha = 0.95f * lamp), 200 * u, style = Stroke(18 * u))
            if (peak != null && peak in r.min..spec.max) drawCircle(face.series, 5 * u, spot(angle(peak), 182 * u))
            figure(m, value?.let { number(it, r.digits) } ?: "–", center + Offset(66 * u, 90 * u), 38 * u, if (high) Mark else face.ink, 700)
            rotate(angle(at.value), center) {
                fun hand(half: Float, color: Color) = drawPath(Path().apply {
                    moveTo(center.x, center.y - half * u); lineTo(center.x + 158 * u, center.y - half * 0.6f * u)
                    lineTo(center.x + 158 * u, center.y + half * 0.6f * u); lineTo(center.x, center.y + half * u); close()
                }, color)
                hand(10f, face.hand.copy(alpha = 0.22f))
                hand(4.6f, face.hand)
            }
        }
    }
}

/** What a gauge has to show right now, from the car or from this box. */
private fun now(r: Reading, car: Map<Reading, Float>, drive: Drive): Float? = when (r) {
    Reading.GPS_SPEED -> drive.speedKmh.toFloat().takeIf { drive.gps }
    Reading.PUSH -> drive.accel.toFloat().takeIf { drive.gps }
    Reading.HEIGHT -> drive.altitude?.toFloat()
    else -> car[r]
}

@Composable
private fun LiveDial(spec: GaugeSpec, face: GaugeFace, modifier: Modifier) {
    val car by Obd.values.collectAsState()
    val peaks by Obd.peaks.collectAsState()
    val drive by Car.drive.collectAsState()
    // Every answer of the car changes the map, but only this gauge's own value need draw it again
    val value by remember(spec.reading) { derivedStateOf { now(spec.reading, car, drive) } }
    val peak by remember(spec.reading) { derivedStateOf { if (spec.reading == Reading.GPS_SPEED) drive.topKmh.toFloat() else peaks[spec.reading] } }
    RaceDial(spec, face, value, peak, modifier)
}

private enum class Ask { MENU, OBD, COUNT }

private var lastPage = 0

/** Pages of gauges of one's own, then [GtrPage], then the one with this box's own values. */
@Composable
fun GaugePage() {
    val c = LocalContext.current
    val config by Car.config.collectAsState()
    val pages = config.gauges
    val pager = rememberPagerState(lastPage.coerceIn(0, pages.size + 1)) { pages.size + 2 }
    val scope = rememberCoroutineScope()
    var ask by remember { mutableStateOf<Ask?>(null) }
    var editing by remember { mutableStateOf<Int?>(null) }
    val here = pager.currentPage
    LaunchedEffect(here) { lastPage = here }
    val page = pages.getOrNull(here)
    val gtr = here == pages.size
    fun change(to: (List<GaugeSpec>) -> List<GaugeSpec>) = Car.edit { it.copy(gauges = it.gauges.mapIndexed { i, p -> if (i == here) to(p) else p }) }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // While a gauge is being chosen its neighbours in the list want no values
    LaunchedEffect(config.obd, page, gtr, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            Obd.need(c, config.obd, if (gtr) GtrReadings else page.orEmpty().map { it.reading })
            try { awaitCancellation() } finally { Obd.leave() }
        }
    }

    var menuOpen by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF11142A), Color(0xFF05060F))))) {
        val bar = Modifier.align(Alignment.BottomStart).padding(start = BAR_AWAY, bottom = BAR_AWAY)
        HorizontalPager(pager, Modifier.fillMaxSize()) { i ->
            val specs = pages.getOrNull(i)
            if (i == pages.size) GtrPage() else if (specs == null) BoxGauges() else DialGrid(specs, config.gaugeFace) { editing = it }
        }
        if (page != null || gtr) {
            Column(Modifier.padding(16.dp, 12.dp), Arrangement.spacedBy(12.dp)) {
                BackKey(Modifier.size(64.dp), Color(0x1FFFFFFF), Color.White)
            }
            val state by Obd.state.collectAsState()
            Row(Modifier.align(Alignment.BottomEnd).clip(RoundedCornerShape(14.dp)).clickable { ask = Ask.OBD }.padding(18.dp, 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                if (state == ObdState.GUESS) return@Row T(state.text, 15, color = Color(0xFF8A93A1))
                val lamp = when (state) { ObdState.LIVE -> Color(0xFF3BE07A); ObdState.OFF -> Color(0xFF6A7282); else -> Color(0xFFFFC23C) }
                Box(Modifier.size(12.dp).background(lamp, CircleShape))
                T(state.text, 18, color = Color(0xFFC3CAD6))
            }
            if (gtr) StatusLine(Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 24.dp), Color(0xFFF3F5F8), Color(0xFF8A93A1))
            else Box(
                Modifier.align(Alignment.TopEnd).padding(16.dp, 12.dp).size(124.dp, 56.dp).border(2.5.dp, Color(0xFFFF8A1F), RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp)).clickable { ask = Ask.MENU },
                Alignment.Center,
            ) { T("ปรับเกจ", 24, color = Color(0xFFFF9A3A), weight = 600) }
            Row(Modifier.align(Alignment.BottomStart).padding(start = BAR_AWAY + BAR_WIDE + 50.dp, bottom = 14.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
                for (i in 0..pages.size + 1) Box(Modifier.size(if (i == here) 26.dp else 9.dp, 9.dp).background(if (i == here) Color(0xFFFFA928) else Color(0x80FFFFFF), CircleShape))
            }
        }
        if (page != null || gtr) PageBar(Tab.GAUGE, bar, ink = Color(0xFFF3F5F8), accent = Color(0xFFFFA928)) { menuOpen = true }
        else PageBar(Tab.GAUGE, bar) { menuOpen = true }
        if (menuOpen) MainMenu(4) { menuOpen = false }
        val at = editing
        if (at != null && page != null && at in page.indices) GaugeEditor(page[at], config.gaugeFace, { new -> change { p -> p.mapIndexed { i, s -> if (i == at) new else s } } }) { editing = null }
        when (ask) {
            Ask.MENU -> Sheet(
                "เกจ หน้า ${here + 1}",
                listOfNotNull(
                    Choice("ต่อ OBD", R.drawable.ic_switch_horizontal, false) { ask = Ask.OBD },
                    Choice("X mode: ${if (config.obd == Obd.GUESS) "เปิด" else "ปิด"}", R.drawable.ic_gauge, config.obd == Obd.GUESS) { Car.edit { it.copy(obd = if (it.obd == Obd.GUESS) null else Obd.GUESS) } },
                    Choice("สีหน้าปัด: ${config.gaugeFace.label}", R.drawable.ic_sun, false) { Car.edit { it.copy(gaugeFace = GaugeFace.entries[(it.gaugeFace.ordinal + 1) % GaugeFace.entries.size]) } },
                    Choice("จำนวนเกจ: ${page?.size ?: 0}", R.drawable.ic_layout_grid, false) { ask = Ask.COUNT },
                    Choice("ล้างค่าสูงสุด (PEAK)", R.drawable.ic_rotate, false) { Obd.forgetPeaks() },
                    if (pages.size < MOST_PAGES) Choice("เพิ่มหน้าเกจ", R.drawable.ic_plus, false) {
                        val used = pages.flatten().map { it.reading }
                        val new = Reading.entries.filter { it !in used }.ifEmpty { Reading.entries }.map { GaugeSpec(it) }.take(6)
                        Car.edit { it.copy(gauges = it.gauges + listOf(new)) }
                        scope.launch { pager.scrollToPage(pages.size) }
                    } else null,
                    if (pages.size > 1) Choice("ลบหน้านี้", R.drawable.ic_x, false) { Car.edit { it.copy(gauges = it.gauges.filterIndexed { i, _ -> i != here }) } } else null,
                    Choice("คืนหน้านี้เป็นแบบแรก", R.drawable.ic_arrow_left, false) { change { FirstGauges } },
                ),
                { if (ask == Ask.MENU) ask = null }, columns = 2,
            )
            Ask.COUNT -> Sheet("หน้านี้มีกี่เกจ", listOf(1, 2, 3, 4, 6, 8).map { n -> Choice("$n", null, n == page?.size) { change { p -> resized(p, n) } } }, { ask = null }, columns = 3)
            Ask.OBD -> ObdSheet(config.obd) { ask = null }
            null -> {}
        }
    }
}

private const val MOST_PAGES = 8

@Composable
private fun DialGrid(specs: List<GaugeSpec>, face: GaugeFace, tap: (Int) -> Unit) = Column(
    Modifier.fillMaxSize().padding(horizontal = 96.dp).padding(top = 12.dp, bottom = 108.dp), Arrangement.spacedBy(6.dp),
) {
    val across = when (specs.size) { in 1..3 -> specs.size; 4 -> 2; 5, 6 -> 3; else -> 4 }
    specs.indices.chunked(across).forEach { row ->
        Row(Modifier.weight(1f).fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
            row.forEach { i ->
                Box(Modifier.weight(1f).fillMaxHeight(), Alignment.Center) {
                    LiveDial(specs[i], face, Modifier.aspectRatio(1f, matchHeightConstraintsFirst = across < 4 && specs.size > 2).clip(CircleShape).clickable { tap(i) })
                }
            }
        }
    }
}

@Composable
private fun GaugeEditor(spec: GaugeSpec, face: GaugeFace, set: (GaugeSpec) -> Unit, close: () -> Unit) = Column(
    Modifier.fillMaxSize().background(colors.bg).clickable(enabled = false) {}.padding(20.dp), Arrangement.spacedBy(14.dp),
) {
    val offers by Obd.offers.collectAsState()
    Row(Modifier.fillMaxWidth().height(68.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        T("เกจนี้แสดงอะไร", 28, Modifier.weight(1f), weight = 600)
        Box(Modifier.size(68.dp).tile(colors.accent, onClick = close), Alignment.Center) { Icon(R.drawable.car_ic_check, 34, colors.onAccent, "เสร็จ") }
    }
    Row(Modifier.fillMaxSize(), Arrangement.spacedBy(20.dp)) {
        LazyVerticalGrid(GridCells.Fixed(3), Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(Reading.entries) { r ->
                val on = r == spec.reading
                val missing = offers?.let { o -> r.pids.any { it.pid !in o && it != Reading.VOLTS } } == true
                Column(Modifier.height(84.dp).tile(if (on) colors.accent else colors.card) { if (!on) set(GaugeSpec(r)) }.padding(horizontal = 16.dp), Arrangement.Center) {
                    T(r.title, 21, color = if (on) colors.onAccent else if (missing) colors.sub else colors.ink, weight = 500)
                    T(if (missing) "รถไม่ส่งค่านี้" else if (r.own) "${r.unit} จากกล่อง" else "${r.unit} จาก OBD", 16, color = if (on) colors.onAccent else colors.sub)
                }
            }
        }
        Column(Modifier.width(400.dp).fillMaxHeight(), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
            LiveDial(spec, face, Modifier.size(350.dp))
            val r = spec.reading
            val step = spec.step()
            val fine = niceStep(step / 5)
            val digits = if (fine >= 1) 0 else 1
            Adjust("สเกลสุดที่", number(spec.max, digits), { set(spec.stretched(false)) }, { set(spec.stretched(true)) })
            Adjust(
                "เตือนตั้งแต่", spec.warn?.let { number(it, digits) } ?: "ปิด",
                { spec.warn?.let { w -> set(spec.copy(warn = (w - fine).takeIf { it > r.min })) } },
                // From "off" it starts in the last quarter of the scale
                { set(spec.copy(warn = spec.warn?.let { minOf(it + fine, spec.max) } ?: (r.min + (spec.max - r.min) * 0.8f).let { (it / fine).roundToInt() * fine })) },
            )
        }
    }
}

@Composable
private fun Adjust(name: String, value: String, less: () -> Unit, more: () -> Unit) = Row(Modifier.fillMaxWidth().height(76.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    T(name, 21, Modifier.weight(1f), weight = 500)
    Box(Modifier.size(76.dp).tile(colors.card, onClick = less), Alignment.Center) { Icon(R.drawable.ic_minus, 32, colors.ink, "ลด$name") }
    Box(Modifier.width(92.dp), Alignment.Center) { T(value, 26, weight = 600) }
    Box(Modifier.size(76.dp).tile(colors.card, onClick = more), Alignment.Center) { Icon(R.drawable.ic_plus, 32, colors.ink, "เพิ่ม$name") }
}

@Composable
private fun ObdSheet(now: String?, close: () -> Unit) {
    val c = LocalContext.current
    val paired = remember { Obd.paired(c) }
    fun use(link: String?) = Car.edit { it.copy(obd = link) }
    Sheet(
        if (paired == null) "ต้องอนุญาต Bluetooth ก่อน" else "เสียบ OBD ที่รถ จับคู่ Bluetooth แล้วเลือกชื่อ",
        listOfNotNull(if (paired == null) Choice("อนุญาต Bluetooth", R.drawable.ic_settings, false) {
            Launch.start(c, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${c.packageName}")), "เปิดหน้าตั้งค่าไม่ได้")
        } else null) +
            paired.orEmpty().map { (name, at) -> Choice(name, R.drawable.ic_gauge, now == "bt:$at") { use("bt:$at") } } +
            listOf(
                Choice("จับคู่ Bluetooth ใหม่", R.drawable.ic_plus, false) { Launch.start(c, Intent(Settings.ACTION_BLUETOOTH_SETTINGS), "กล่องนี้ไม่มีหน้าตั้งค่า Bluetooth") },
                Choice("OBD แบบ Wi-Fi", R.drawable.ic_switch_horizontal, now?.startsWith("tcp:") == true) { use(Obd.WIFI) },
                Choice("X mode เดาจาก GPS", R.drawable.ic_gauge, now == Obd.GUESS) { use(Obd.GUESS) },
                Choice("สาธิต ดูเข็มขยับ", R.drawable.ic_play_solid, now == Obd.DEMO) { use(Obd.DEMO) },
                Choice("ไม่ต่อ OBD", R.drawable.ic_x, now == null) { use(null) },
            ),
        close, columns = 2,
    )
}
