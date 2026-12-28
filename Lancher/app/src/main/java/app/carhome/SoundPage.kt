package app.carhome

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

private fun hertz(hz: Int) = if (hz < 1000) "$hz" else if (hz % 1000 == 0) "${hz / 1000}k" else "${hz / 1000}k${hz % 1000 / 100}"
private fun decibel(db: Float) = if (abs(db) < 0.05f) "0" else "%+.1f".format(db)
private fun tenth(v: Float) = (v * 10).roundToInt() / 10f

/** Frequencies the curve is drawn at: evenly spread in octaves, so that every band lies in the middle of its slider. */
private val CurveHz = List(151) { 25.0 * 2.0.pow((it / 10.0 - 0.5) * 2 / 3) }.map { it.coerceAtMost(23_000.0) }

@Composable
fun SoundPage(back: () -> Unit) = Box(Modifier.fillMaxSize()) {
    val eq by Sound.eq.collectAsState()
    var band by remember { mutableIntStateOf(8) }
    var keeping by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(20.dp), Arrangement.spacedBy(12.dp)) {
        Header("ปรับเสียงเพลง", back) {
            Box(Modifier.height(72.dp).tile(colors.card) { keeping = true }.padding(horizontal = 24.dp), Alignment.Center) { T("บันทึกเป็น", 24, weight = 600) }
            Box(Modifier.width(150.dp).height(72.dp).tile(if (eq.on) colors.accent else colors.card) { Sound.edit { it.copy(on = !it.on) } }, Alignment.Center) {
                T(if (eq.on) "EQ เปิด" else "EQ ปิด", 24, color = if (eq.on) colors.onAccent else colors.ink, weight = 700)
            }
        }
        LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(EqPresets.map { it.first } + EqOwn) { name ->
                val on = name == eq.name
                Box(Modifier.height(58.dp).tile(if (on) colors.accent else colors.card, 29.dp) { Sound.pick(name) }.padding(horizontal = 24.dp), Alignment.Center) {
                    T(name, 21, color = if (on) colors.onAccent else colors.ink, weight = 500)
                }
            }
        }
        Bands(eq, band, { band = it }, Modifier.fillMaxWidth().weight(1f))
        Row(Modifier.fillMaxWidth().height(62.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            fun nudge(by: Float) = Sound.turn { e -> e.copy(bands = e.bands.mapIndexed { i, v -> if (i == band) tenth(v + by).coerceIn(-EQ_RANGE, EQ_RANGE) else v }) }
            T("${hertz(EqBands[band])} Hz", 26, Modifier.width(130.dp), weight = 600)
            Box(Modifier.size(90.dp, 62.dp).tile(colors.card) { nudge(-0.1f) }, Alignment.Center) { T("−0.1", 23, weight = 600) }
            Box(Modifier.width(130.dp), Alignment.Center) { T("${decibel(eq.bands[band])} dB", 26, color = colors.accent, weight = 700) }
            Box(Modifier.size(90.dp, 62.dp).tile(colors.card) { nudge(0.1f) }, Alignment.Center) { T("+0.1", 23, weight = 600) }
            T("แตะแท่งสองครั้งเพื่อกลับเป็น 0 มีผลกับเพลงจาก Android Auto", 18, Modifier.weight(1f), colors.sub, maxLines = 2)
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(28.dp)) {
            Slide("ความดังรวม", eq.preamp, EQ_RANGE, "${decibel(eq.preamp)} dB", Modifier.weight(1f)) { v -> Sound.turn { it.copy(preamp = v) } }
            Slide("เบส", eq.bass, EQ_RANGE, "${decibel(eq.bass)} dB", Modifier.weight(1f)) { v -> Sound.turn { it.copy(bass = v) } }
            Slide("แหลม", eq.treble, EQ_RANGE, "${decibel(eq.treble)} dB", Modifier.weight(1f)) { v -> Sound.turn { it.copy(treble = v) } }
            val side = (eq.balance * 100).roundToInt()
            Slide("ซ้าย ขวา", eq.balance, 1f, if (side == 0) "กลาง" else if (side < 0) "ซ้าย ${-side}%" else "ขวา $side%", Modifier.weight(1f)) { v -> Sound.turn { it.copy(balance = v) } }
        }
    }
    if (keeping) Sheet("บันทึกเสียงนี้เป็น", EqOwn.map { name -> Choice(name, R.drawable.ic_equalizer, name == eq.name) { Sound.keep(name) } }, { keeping = false })
}

/** Fifteen upright sliders with the resulting curve behind them. A slider moves by as much as the finger does, so that a touch never jumps. */
@Composable
private fun Bands(eq: Eq, chosen: Int, choose: (Int) -> Unit, modifier: Modifier) = Column(modifier) {
    val p = colors
    val curve = remember(eq.copy(on = false, name = "", balance = 0f)) { eq.curve(CurveHz) }
    Row(Modifier.fillMaxWidth()) { eq.bands.forEachIndexed { i, v -> Box(Modifier.weight(1f), Alignment.Center) { T(decibel(v), 19, color = if (i == chosen) p.accent else p.ink, weight = 600) } } }
    Canvas(
        Modifier.fillMaxWidth().weight(1f).padding(vertical = 6.dp)
            .pointerInput(Unit) {
                fun at(x: Float) = (x / size.width * EqBands.size).toInt().coerceIn(EqBands.indices)
                detectTapGestures(
                    onDoubleTap = { spot -> Sound.turn { e -> e.copy(bands = e.bands.mapIndexed { i, v -> if (i == at(spot.x)) 0f else v }) } },
                    onPress = { choose(at(it.x)) },
                )
            }
            .pointerInput(Unit) {
                var at = 0
                var value = 0f
                detectDragGestures(
                    onDragStart = { spot ->
                        at = (spot.x / size.width * EqBands.size).toInt().coerceIn(EqBands.indices)
                        value = Sound.eq.value.bands[at]
                        choose(at)
                    },
                ) { change, by ->
                    change.consume()
                    value = (value - by.y / size.height * 2 * EQ_RANGE).coerceIn(-EQ_RANGE, EQ_RANGE)
                    Sound.turn { e -> e.copy(bands = e.bands.mapIndexed { i, v -> if (i == at) tenth(value) else v }) }
                }
            },
    ) {
        val wide = size.width / EqBands.size
        fun y(db: Float) = size.height * (0.5f - db.coerceIn(-EQ_RANGE, EQ_RANGE) / EQ_RANGE / 2)
        for (db in listOf(-12f, -6f, 0f, 6f, 12f)) drawLine(p.ink.copy(alpha = if (db == 0f) 0.35f else 0.12f), Offset(0f, y(db)), Offset(size.width, y(db)), 1.5.dp.toPx())
        val tone = if (eq.on) p.accent else p.sub
        eq.bands.forEachIndexed { i, v ->
            val x = (i + 0.5f) * wide
            drawLine(p.ink.copy(alpha = 0.16f), Offset(x, 0f), Offset(x, size.height), 6.dp.toPx(), StrokeCap.Round)
            drawLine(tone.copy(alpha = 0.7f), Offset(x, y(0f)), Offset(x, y(v)), 6.dp.toPx(), StrokeCap.Round)
        }
        val line = Path()
        curve.forEachIndexed { i, db -> val x = size.width * i / (curve.size - 1); if (i == 0) line.moveTo(x, y(db)) else line.lineTo(x, y(db)) }
        drawPath(line, p.near.copy(alpha = if (eq.on) 0.9f else 0.35f), style = Stroke(3.dp.toPx()))
        eq.bands.forEachIndexed { i, v ->
            val knob = Size(44.dp.toPx(), 24.dp.toPx())
            val middle = Offset((i + 0.5f) * wide, y(v).coerceIn(knob.height / 2, size.height - knob.height / 2))
            drawRoundRect(if (i == chosen) p.ink else tone, middle - Offset(knob.width / 2, knob.height / 2), knob, CornerRadius(knob.height / 2))
        }
    }
    Row(Modifier.fillMaxWidth()) { EqBands.forEachIndexed { i, hz -> Box(Modifier.weight(1f), Alignment.Center) { T(hertz(hz), 18, color = if (i == chosen) p.accent else p.sub) } } }
}

/** A level slider with zero in the middle; a double tap puts it back there. */
@Composable
private fun Slide(name: String, value: Float, range: Float, text: String, modifier: Modifier, change: (Float) -> Unit) = Column(modifier) {
    val p = colors
    val now by rememberUpdatedState(value)
    val set by rememberUpdatedState(change)
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        T(name, 20, color = p.sub)
        T(text, 20, weight = 600)
    }
    Canvas(
        Modifier.fillMaxWidth().height(46.dp)
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { set(0f) }) }
            .pointerInput(Unit) {
                var at = 0f
                detectDragGestures(onDragStart = { at = now }) { touch, by ->
                    touch.consume()
                    at = (at + by.x / size.width * 2 * range).coerceIn(-range, range)
                    set(if (range == 1f) (at * 100).roundToInt() / 100f else tenth(at))
                }
            },
    ) {
        val knob = 26.dp.toPx()
        val y = size.height / 2
        val x = knob / 2 + (size.width - knob) * (value / range + 1) / 2
        drawLine(p.ink.copy(alpha = 0.18f), Offset(knob / 2, y), Offset(size.width - knob / 2, y), 7.dp.toPx(), StrokeCap.Round)
        drawLine(p.accent, Offset(size.width / 2, y), Offset(x, y), 7.dp.toPx(), StrokeCap.Round)
        drawCircle(p.accent, knob / 2, Offset(x, y))
    }
}
