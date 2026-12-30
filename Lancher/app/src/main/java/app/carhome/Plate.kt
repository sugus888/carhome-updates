package app.carhome

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The number plate as typed on the box. It lives only in the settings there: never put a real one in the source. */
data class Plate(val number: String = "", val province: String = "")

/** The plate in a private build: number and province, a line each. Never part of the public one, see tools/publish.py. */
fun ownPlate(c: android.content.Context): Plate? = runCatching { c.assets.open("plate.txt").bufferedReader().use { readPlate(it.readText()) } }.getOrNull()

fun readPlate(text: String): Plate? = text.lines().map { it.trim() }.let { l -> l[0].takeIf { it.isNotEmpty() }?.let { Plate(it, l.getOrElse(1) { "" }) } }

// A plate is 340 by 150 mm
private const val WIDE = 340f
private const val HIGH = 150f
private val Ink = Color(0xFF15171A)

private fun DrawScope.plateText(measurer: TextMeasurer, plate: Plate) {
    fun line(text: String, size: Int, middle: Float) {
        if (text.isEmpty()) return
        val laid = measurer.measure(text, TextStyle(Ink, size.sp, FontWeight(700), fontFamily = Anuphan), maxLines = 1, softWrap = false, density = Density(1f))
        val narrow = (WIDE * 0.92f / laid.size.width).coerceAtMost(1f)
        scale(narrow, 1f, Offset(WIDE / 2, middle)) { drawText(laid, topLeft = Offset(WIDE / 2 - laid.size.width / 2f, middle - laid.size.height / 2f)) }
    }
    line(plate.number, if (plate.province.isEmpty()) 104 else 86, if (plate.province.isEmpty()) HIGH / 2 else 53f)
    line(plate.province, 36, 116f)
}

/** The plate at the back of the car; nothing without a number. */
@Composable
fun PlateOnCar(plate: Plate, modifier: Modifier) {
    if (plate.number.isEmpty()) return
    val measurer = rememberTextMeasurer(4)
    Canvas(modifier) {
        scale(size.width / WIDE, size.height / HIGH, Offset.Zero) {
            // Less than white: it is lit only by the small lamps above it
            drawRoundRect(Color(0xFFD5D7DA), Offset.Zero, Size(WIDE, HIGH), CornerRadius(14f))
            plateText(measurer, plate)
        }
    }
}

/** Where the plate is typed in, with the finished plate above the fields. */
@Composable
fun PlatePage(close: () -> Unit) = Column(
    Modifier.fillMaxSize().background(colors.bg).clickable(enabled = false) {}.imePadding().padding(20.dp),
    Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally,
) {
    val old = remember { Car.config.value.plate }
    var number by remember { mutableStateOf(old.number) }
    var province by remember { mutableStateOf(old.province) }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        T("ป้ายทะเบียนรถ", 28, weight = 600)
        Box(Modifier.size(68.dp).tile(colors.card, onClick = close), Alignment.Center) { Icon(R.drawable.ic_x, 34, colors.ink, "ปิด") }
    }
    val measurer = rememberTextMeasurer(4)
    Canvas(Modifier.size(272.dp, 120.dp).background(Color(0xFFF2F3F4), RoundedCornerShape(10.dp)).border(3.dp, Ink, RoundedCornerShape(10.dp))) {
        scale(size.width / WIDE, size.height / HIGH, Offset.Zero) { plateText(measurer, Plate(number.trim(), province.trim())) }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(18.dp)) {
        Field("เลขทะเบียน", number, Modifier.weight(1f)) { number = it.take(10) }
        Field("จังหวัด", province, Modifier.weight(1f)) { province = it.take(20) }
    }
    Box(Modifier.fillMaxWidth().height(84.dp).tile(colors.accent) { Car.edit { it.copy(plate = Plate(number.trim(), province.trim())) }; close() }, Alignment.Center) {
        T("บันทึก", 28, color = colors.onAccent, weight = 600)
    }
    T("เก็บไว้ในกล่องนี้เท่านั้น ลบให้ว่างแล้วบันทึกเพื่อเอาออก", 20, color = colors.sub)
}

@Composable
fun Field(name: String, text: String, modifier: Modifier, change: (String) -> Unit) = Column(modifier, Arrangement.spacedBy(6.dp)) {
    T(name, 20, color = colors.sub)
    BasicTextField(
        text, change, Modifier.fillMaxWidth().height(76.dp).tile(colors.card).padding(horizontal = 20.dp), singleLine = true,
        textStyle = TextStyle(colors.ink, 30.sp, FontWeight(600), fontFamily = Anuphan), cursorBrush = SolidColor(colors.accent),
        decorationBox = { field -> Box(Modifier.fillMaxHeight(), Alignment.CenterStart) { field() } },
    )
}
