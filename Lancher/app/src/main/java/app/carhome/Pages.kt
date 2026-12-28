package app.carhome

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val GAUGE_AFTER_KM = 30

fun hoursMinutes(ms: Long) = "%d:%02d".format(ms / 3_600_000, ms / 60_000 % 60)
private fun one(v: Double) = "%.1f".format(v)
private fun signed(v: Double) = one(v).let { if (it == "0.0" || it == "-0.0") "0.0" else if (v > 0) "+$it" else it }

@Composable
fun TripPage(onTab: (Tab) -> Unit) = Box(Modifier.fillMaxSize()) {
    val c = LocalContext.current
    val drive by Car.drive.collectAsState()
    val totals by Car.totals.collectAsState()
    val trip = drive.trip
    var limitOpen by remember { mutableStateOf(false) }
    var fuelOpen by remember { mutableStateOf(false) }
    var resetOpen by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(20.dp, 20.dp, 20.dp, 18.dp), Arrangement.spacedBy(18.dp)) {
        Row(Modifier.fillMaxWidth().height(68.dp), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
            val camera = drive.camera
            if (camera == null) T(if (drive.roadLimit?.watched == true) WATCHED_ROAD else "ทริปนี้", 32, Modifier.weight(1f), weight = 600)
            else Row(
                Modifier.weight(1f).fillMaxHeight().tile(colors.accent).padding(horizontal = 24.dp),
                Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
            ) {
                Icon(camera.icon, 36, colors.onAccent)
                T(camera.text(), 30, color = colors.onAccent, weight = 600)
            }
            T(clock().hhmm(), 32, weight = 600)
            Box(
                Modifier.size(68.dp).tile(colors.card) { Car.edit { it.copy(theme = ThemeMode.entries[(it.theme.ordinal + 1) % 3]) } },
                Alignment.Center,
            ) {
                when (Car.config.collectAsState().value.theme) {
                    ThemeMode.AUTO -> T("ออโต้", 19, weight = 500)
                    ThemeMode.DAY -> Icon(R.drawable.ic_sun, 34, colors.ink, "กลางวัน")
                    ThemeMode.NIGHT -> Icon(R.drawable.ic_moon, 34, colors.ink, "กลางคืน")
                }
            }
            Mic(Modifier.width(84.dp).fillMaxHeight()) { Launch.assistant(c) }
        }
        Row(Modifier.fillMaxWidth().weight(1f), Arrangement.spacedBy(18.dp)) {
            Column(Modifier.width(420.dp).fillMaxHeight().tile(colors.card, 22.dp).padding(28.dp, 18.dp), Arrangement.SpaceBetween) {
                SpeedRow(140, Modifier.fillMaxWidth()) { limitOpen = true }
                AccelBar(drive.accel, trip)
            }
            Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.spacedBy(18.dp)) {
                Row(Modifier.weight(1f), Arrangement.spacedBy(18.dp)) {
                    Stat(R.drawable.ic_route, "ระยะทาง", one(trip.distanceM / 1000), "กม.", "สะสมเดือนนี้ ${"%,d".format(totals.monthKm.roundToInt())} กม.")
                    Stat(R.drawable.ic_clock, "เวลาเดินทาง", hoursMinutes(trip.elapsedMs), "ชม.", "รถวิ่งจริง ${trip.movingMs / 60_000} นาที")
                    Stat(R.drawable.ic_player_pause, "จอดนิ่ง", "${trip.stoppedMs / 60_000}", "นาที", "${trip.stops} ครั้ง")
                }
                Row(Modifier.weight(1f), Arrangement.spacedBy(18.dp)) {
                    val tank = Car.config.collectAsState().value.tankLitres
                    val left = totals.fillOdoKm?.let { litresLeft(tank, totals.odoKm - it, totals.kmPerLitre) }
                    Stat(
                        R.drawable.ic_gas_station, "สิ้นเปลือง", one(totals.kmPerLitre ?: MyCar.KM_PER_LITRE), "กม./ลิตร",
                        if (left != null) "เหลือราว ${left.roundToInt()} ลิตร ${(left * totals.kmPerLitre!!).roundToInt()} กม."
                        else if (totals.fillOdoKm == null) "ค่าโรงงาน แตะเมื่อเติมเต็ม"
                        else if (totals.odoKm - totals.fillOdoKm!! < GAUGE_AFTER_KM) "ค่าโรงงาน ขับอีกหน่อย" else "ค่าโรงงาน แตะอ่านจากเข็ม",
                    ) { fuelOpen = true }
                    Stat(R.drawable.ic_gauge, "ความเร็วเฉลี่ย", "${trip.averageKmh.roundToInt()}", "กม./ชม.", "สูงสุด ${trip.maxKmh.roundToInt()}")
                    Stat(R.drawable.ic_mountain, "ความสูง", drive.altitude?.roundToInt()?.toString() ?: "–", "ม.", "ค่าประมาณจาก GPS")
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(160.dp), Arrangement.spacedBy(18.dp)) {
            Timeline(trip, Modifier.weight(1f).fillMaxHeight())
            Column(Modifier.width(352.dp), Arrangement.spacedBy(12.dp)) {
                Row(
                    Modifier.fillMaxWidth().weight(1f).tile(colors.card) { resetOpen = true },
                    Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
                ) {
                    Icon(R.drawable.ic_flag, 28)
                    T("เริ่มทริปใหม่", 20, weight = 500)
                }
                Tabs(Tab.TRIP, Modifier.fillMaxWidth(), onTab)
            }
        }
    }
    if (limitOpen) LimitSheet(4) { limitOpen = false }
    if (fuelOpen) FuelSheet { fuelOpen = false }
    if (resetOpen) Sheet(
        "ล้างค่าทริปนี้แล้วเริ่มใหม่?",
        listOf(
            Choice("เริ่มทริปใหม่", R.drawable.ic_flag, false) { DriveService.newTrip() },
            Choice("ไม่เปลี่ยน", R.drawable.ic_arrow_left, false) {},
        ),
        { resetOpen = false }, 2,
    )
}

@Composable
private fun AccelBar(accel: Double, trip: Trip) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        T("เบรก", 18, color = colors.sub)
        T("${signed(accel)} ม./วิ²", 26, weight = 600)
        T("เร่ง", 18, color = colors.sub)
    }
    val at by animateFloatAsState((accel / 6).coerceIn(-1.0, 1.0).toFloat(), tween(700), label = "accel")
    val (track, fill, ink) = Triple(colors.track, colors.accent, colors.ink)
    Canvas(Modifier.fillMaxWidth().height(30.dp)) {
        val bar = 18.dp.toPx()
        val top = (size.height - bar) / 2
        drawRoundRect(track, Offset(0f, top), Size(size.width, bar), CornerRadius(bar / 2))
        val reach = size.width / 2 * at
        drawRoundRect(fill, Offset(size.width / 2 + minOf(reach, 0f), top), Size(kotlin.math.abs(reach), bar), CornerRadius(4f))
        drawRoundRect(ink, Offset(size.width / 2 - 2.dp.toPx(), 0f), Size(4.dp.toPx(), size.height), CornerRadius(4f))
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        T("เบรกแรง ${trip.hardBrakes} ครั้ง", 18, color = colors.sub)
        T("เร่งแรง ${trip.hardAccels} ครั้ง", 18, color = colors.sub)
    }
}

@Composable
private fun RowScope.Stat(icon: Int, label: String, value: String, unit: String, foot: String, onClick: (() -> Unit)? = null) = Column(
    Modifier.weight(1f).fillMaxHeight().tile(colors.card, 22.dp, onClick).padding(22.dp, 14.dp), Arrangement.SpaceBetween,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, 28)
        T(label, 20, color = colors.sub)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        T(value, 50, Modifier.alignByBaseline(), weight = 600)
        T(unit, 20, Modifier.alignByBaseline(), colors.sub)
    }
    T(foot, 18, color = colors.sub)
}

@Composable
private fun Timeline(trip: Trip, modifier: Modifier) = Column(modifier.tile(colors.card, 22.dp).padding(24.dp, 14.dp), Arrangement.SpaceBetween) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        T("จังหวะการขับ", 21, Modifier.weight(1f), weight = 600)
        Box(Modifier.size(16.dp).tile(colors.accent, 5.dp)); T("วิ่ง", 18)
        Box(Modifier.size(16.dp).tile(colors.stop, 5.dp)); T("จอดนิ่งเกิน 10 วินาที", 18)
    }
    val (track, drive, stop) = Triple(colors.track, colors.accent, colors.stop)
    Canvas(Modifier.fillMaxWidth().height(34.dp)) {
        val total = trip.segments.sumOf { it.ms }.toFloat()
        if (total == 0f) drawRoundRect(track, cornerRadius = CornerRadius(5.dp.toPx()))
        var x = 0f
        trip.segments.forEach {
            val w = size.width * it.ms / total
            // Leave a hairline between blocks, but never let a short stop disappear
            drawRoundRect(if (it.stopped) stop else drive, Offset(x, 0f), Size((w - 3.dp.toPx()).coerceAtLeast(1.dp.toPx()), size.height), CornerRadius(minOf(5.dp.toPx(), w / 3)))
            x += w
        }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        T("เริ่มทริป", 18, color = colors.sub)
        T("ตอนนี้", 18, color = colors.sub)
    }
}

/** After a first full tank, the fuel gauge gives a figure straight away; a refill gives a better one. */
@Composable
private fun FuelSheet(close: () -> Unit) {
    val totals by Car.totals.collectAsState()
    val tank = Car.config.collectAsState().value.tankLitres
    val since = totals.fillOdoKm?.let { totals.odoKm - it }
    var gauge by remember { mutableStateOf(false) }
    if (gauge) {
        Sheet(
            "ตอนนี้เข็มน้ำมันเหลือเท่าไร",
            listOf(7 to "7/8", 6 to "3/4", 5 to "5/8", 4 to "1/2", 3 to "3/8", 2 to "1/4", 1 to "1/8").map { (n, text) ->
                Choice("$text ถัง (ใช้ไป ${one(tank * (8 - n) / 8.0)} ลิตร)", null, false) { Car.readGauge(n / 8.0) }
            },
            close, 2,
        )
        return
    }
    Stepper(
        "เติมเต็มถังไปกี่ลิตร", minOf(300, tank * 10), 10..tank * 10,
        "ถังนี้จุ $tank ลิตร เปลี่ยนได้ในหน้าตั้งค่า", close,
        // Too short a drive barely moves the needle, so the reading would be nonsense
        if (since != null && since >= GAUGE_AFTER_KM) "อ่านจากเข็มน้ำมันแทน" to { gauge = true } else null,
    ) { Car.refuel(it / 10.0) }
}

/** Picks a number of tenths with large buttons. */
@Composable
fun Stepper(
    title: String, start: Int, range: IntRange, hint: String, close: () -> Unit,
    other: Pair<String, () -> Unit>? = null, whole: Boolean = false, save: (Int) -> Unit,
) {
    var tenths by remember { mutableIntStateOf(start) }
    Column(Modifier.fillMaxSize().background(colors.bg).clickable(enabled = false) {}.padding(20.dp), Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            T(title, 28, weight = 600)
            Box(Modifier.size(68.dp).tile(colors.card, onClick = close), Alignment.Center) { Icon(R.drawable.ic_x, 34, colors.ink, "ปิด") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
            @Composable fun step(label: String, by: Int) =
                Box(Modifier.size(120.dp).tile(colors.card, 22.dp) { tenths = (tenths + by).coerceIn(range) }, Alignment.Center) { T(label, 32, weight = 600) }
            val small = if (whole) 10 else 1
            val big = if (whole) 50 else 10
            step("−${big / 10}", -big); step(if (whole) "−1" else "−0.1", -small)
            Box(Modifier.width(320.dp), Alignment.Center) { T(if (whole) "${tenths / 10}" else one(tenths / 10.0), 110, weight = 600) }
            step(if (whole) "+1" else "+0.1", small); step("+${big / 10}", big)
        }
        T(hint, 21, color = colors.sub)
        Row(Modifier.fillMaxWidth().height(90.dp), Arrangement.spacedBy(18.dp)) {
            if (other != null) Box(Modifier.weight(1f).fillMaxHeight().tile(colors.card, onClick = other.second), Alignment.Center) { T(other.first, 26, weight = 500) }
            Box(Modifier.weight(1f).fillMaxHeight().tile(colors.accent) { save(tenths); close() }, Alignment.Center) {
                T("บันทึก", 28, color = colors.onAccent, weight = 600)
            }
        }
    }
}

@Composable
fun GaugePage(onTab: (Tab) -> Unit) = Box(Modifier.fillMaxSize()) {
    val c = LocalContext.current
    val drive by Car.drive.collectAsState()
    val limit = limitNow(Car.config.collectAsState().value, drive)
    val trip = drive.trip
    var limitOpen by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            Row(Modifier.fillMaxSize().padding(horizontal = 20.dp), Arrangement.SpaceBetween, Alignment.Bottom) {
                Dial(Modifier.size(376.dp), -6f, 6f, 2f, drive.accel.toFloat(), signed(drive.accel), "ม./วิ²", "เร่ง / เบรก")
                Dial(
                    Modifier.size(492.dp).tile(Color.Transparent, 246.dp) { limitOpen = true }, 0f, 180f, 20f,
                    drive.speedKmh.toFloat(), if (drive.gps) "${drive.speedKmh.toInt()}" else "–", "กม./ชม.",
                    limit?.let { if (it.estimated) "ราว ${it.kmh}" else "จำกัด ${it.kmh}" } ?: "ความเร็ว", red = limit?.kmh?.toFloat(), textColor = paceColor(colors.ink),
                )
                Compass(Modifier.size(376.dp), drive.bearing)
            }
            T(clock().hhmm(), 44, Modifier.padding(24.dp, 14.dp), weight = 600)
            Mic(Modifier.align(Alignment.TopEnd).padding(20.dp).size(84.dp, 68.dp)) { Launch.assistant(c) }
        }
        Row(Modifier.fillMaxWidth().height(190.dp).padding(20.dp, 14.dp, 20.dp, 18.dp), Arrangement.spacedBy(18.dp)) {
            Small("เฉลี่ย", trip.averageKmh, "กม./ชม.", 180f)
            Small("สูงสุด", trip.maxKmh, "กม./ชม.", 180f)
            Small("ความสูง", drive.altitude, "ม.", 3000f)
            Column(Modifier.width(352.dp), Arrangement.spacedBy(12.dp)) {
                Row(
                    Modifier.fillMaxWidth().weight(1f).tile(if (drive.camera != null) colors.accent else colors.card),
                    Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
                ) {
                    val camera = drive.camera
                    val watched = drive.roadLimit?.watched == true
                    Icon(camera?.icon ?: if (watched) R.drawable.ic_device_cctv else R.drawable.ic_satellite, 28, if (camera != null) colors.onAccent else colors.accent)
                    if (camera != null) T(camera.text(), 20, color = colors.onAccent, weight = 600)
                    else if (watched) T(WATCHED_ROAD, 20, weight = 500)
                    else T(if (drive.gps) "GPS ±${drive.accuracyM?.toInt() ?: "–"} ม." else "กำลังหา GPS", 20, weight = 500)
                }
                Tabs(Tab.GAUGE, Modifier.fillMaxWidth(), onTab)
            }
        }
    }
    if (limitOpen) LimitSheet(4) { limitOpen = false }
}

@Composable
private fun RowScope.Small(label: String, value: Double?, unit: String, max: Float) = Row(
    Modifier.weight(1f).fillMaxHeight().tile(colors.card, 22.dp).padding(12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    val at by needle((value ?: 0.0).toFloat())
    val (track, hand, ink) = Triple(colors.track, colors.accent, colors.ink)
    Canvas(Modifier.size(120.dp)) {
        val w = 8.dp.toPx()
        drawArc(track, 135f, 270f, false, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), style = Stroke(w))
        hand(135f + 270f * (at / max).coerceIn(0f, 1f), size.width * 0.38f, 4.dp.toPx(), hand)
        drawCircle(ink, 8.dp.toPx())
    }
    Column {
        T(label, 18, color = colors.sub)
        T(value?.roundToInt()?.toString() ?: "–", 34, weight = 600)
        T(unit, 17, color = colors.sub)
    }
}

/** GPS speaks once a second; gliding for just under that keeps the needle moving smoothly. */
@Composable
private fun needle(value: Float) = animateFloatAsState(value, tween(900, easing = LinearEasing), label = "needle")

private fun DrawScope.at(degrees: Float, radius: Float): Offset {
    val a = Math.toRadians(degrees.toDouble())
    return Offset(center.x + radius * cos(a).toFloat(), center.y + radius * sin(a).toFloat())
}

private fun DrawScope.hand(degrees: Float, length: Float, halfWidth: Float, color: Color) = rotate(degrees) {
    drawPath(
        Path().apply {
            moveTo(center.x + length, center.y)
            lineTo(center.x, center.y - halfWidth)
            lineTo(center.x, center.y + halfWidth)
            close()
        },
        color,
    )
}

fun DrawScope.label(m: TextMeasurer, text: String, middle: Offset, size: Float, color: Color, weight: Int) {
    // sizes are given in the dial's own 400-unit space, so convert from pixels
    val t = m.measure(text, TextStyle(color = color, fontSize = size.toSp(), fontWeight = FontWeight(weight), fontFamily = Anuphan, fontFeatureSettings = "tnum"))
    drawText(t, topLeft = Offset(middle.x - t.size.width / 2f, middle.y - t.size.height / 2f))
}

@Composable
private fun Dial(
    modifier: Modifier, min: Float, max: Float, step: Float, value: Float,
    text: String, unit: String, title: String, red: Float? = null, textColor: Color = colors.ink,
) {
    val m = rememberTextMeasurer(64)
    val at by needle(value.coerceIn(min, max))
    val p = colors
    Canvas(modifier) {
        val u = size.width / 400
        fun angle(v: Float) = 135f + 270f * (v - min) / (max - min)
        val ring = Offset(center.x - 184 * u, center.y - 184 * u)
        val ringSize = Size(368 * u, 368 * u)
        drawCircle(p.card, 198 * u)
        drawArc(p.track, 135f, 270f, false, ring, ringSize, style = Stroke(8 * u))
        if (red != null && red < max) drawArc(SignRed, angle(red), 405f - angle(red), false, ring, ringSize, style = Stroke(8 * u))
        val marks = ((max - min) / step).roundToInt()
        for (i in 0..marks * 4) {
            val v = min + i * step / 4
            val big = i % 4 == 0
            drawLine(if (big) p.ink else p.sub, at(angle(v), 176 * u), at(angle(v), (if (big) 156 else 166) * u), (if (big) 5 else 2) * u)
            if (big) label(m, "${v.roundToInt()}", at(angle(v), 128 * u), 26 * u, p.ink, 500)
        }
        hand(angle(at), 158 * u, 8 * u, p.accent)
        drawCircle(p.ink, 17 * u)
        label(m, text, center + Offset(0f, 68 * u), 56 * u, textColor, 600)
        label(m, unit, center + Offset(0f, 108 * u), 20 * u, p.sub, 400)
        label(m, title, center + Offset(0f, 146 * u), 24 * u, p.ink, 500)
    }
}

@Composable
private fun Compass(modifier: Modifier, bearing: Float?) {
    val m = rememberTextMeasurer()
    // Keep turning the short way round when passing north
    var turn by remember { mutableFloatStateOf(bearing ?: 0f) }
    LaunchedEffect(bearing) { if (bearing != null) turn += shortTurn(turn, bearing) }
    val at by needle(turn)
    val p = colors
    Canvas(modifier) {
        val u = size.width / 400
        drawCircle(p.card, 198 * u)
        drawCircle(p.track, 184 * u, style = Stroke(8 * u))
        for (d in 0 until 360 step 15) {
            val big = d % 45 == 0
            drawLine(if (big) p.ink else p.sub, at(d.toFloat(), 176 * u), at(d.toFloat(), (if (big) 156 else 166) * u), (if (big) 5 else 2) * u)
        }
        listOf("N", "E", "S", "W").forEachIndexed { i, t -> label(m, t, at(i * 90f - 90, 128 * u), 38 * u, if (i == 0) p.accent else p.ink, 600) }
        if (bearing != null) hand(at - 90, 152 * u, 9 * u, p.accent)
        drawCircle(p.ink, 17 * u)
        label(m, bearing?.let { "${it.roundToInt() % 360}°" } ?: "–", center + Offset(0f, 68 * u), 42 * u, p.ink, 600)
    }
}
