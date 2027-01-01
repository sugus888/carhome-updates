package app.carhome

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.LocalTime
import kotlin.math.roundToInt

/** The next turn of the navigation running on the phone. [bend] is degrees to the right, null for a roundabout. */
data class Turn(
    val metres: Int?, val road: String, val action: String, val bend: Int?,
    val leftM: Int? = null, val leftS: Long? = null,
)

/** What the connected phone tells about itself; empty without a phone. */
object Phone {
    val song = MutableStateFlow<Song?>(null)
    val turn = MutableStateFlow<Turn?>(null)
    private var demo: Job? = null

    /** Plays the signs of a short drive that is not there. False while the phone itself is guiding. */
    fun demo(): Boolean {
        if (demo?.isActive != true && turn.value != null) return false
        demo?.cancel()
        demo = CoroutineScope(Dispatchers.Main).launch {
            var shown: Turn? = null
            for (next in DemoDrive) {
                // A real sign has come in between: that one stays
                if (shown != null && turn.value != shown) return@launch
                turn.value = next
                shown = next
                delay(DEMO_STEP_MS)
            }
            turn.compareAndSet(shown, null)
        }
        return true
    }
}

private const val DEMO_STEP_MS = 3000L

private val DemoDrive = listOf(
    Triple(Turn(null, "ถนนมิตรภาพ", "เลี้ยวขวา", 90), listOf(800, 400, 150, 20), 12_400),
    Triple(Turn(null, "ถนนศรีจันทร์", "เบี่ยงซ้าย", -40), listOf(1200, 500, 100), 8_300),
    Triple(Turn(null, "ถนนหน้าเมือง", "เข้าวงเวียน ออกทางที่ 2", null), listOf(600, 200, 20), 3_100),
    Triple(Turn(null, "ถนนกลางเมือง", "กลับรถ", 180), listOf(300, 100), 900),
).flatMap { (sign, metres, left) -> metres.map { m -> sign.copy(metres = m, leftM = left + m, leftS = (left + m) / 12L) } }

fun distance(m: Int) = when {
    m < 50 -> "ข้างหน้านี้"
    m < 1000 -> "${(m / 50.0).roundToInt() * 50} ม."
    m < 10_000 -> "%.1f กม.".format(m / 1000.0)
    else -> "${(m / 1000.0).roundToInt()} กม."
}

/** The next turn: distance, road and, where there is room, when the drive ends. [large] is for the first page, above the road. */
@Composable
fun TurnTop(turn: Turn, ends: Boolean, modifier: Modifier, large: Boolean = false) = Row(
    modifier.tile(Color(0xFF0B6B45), 24.dp).padding(horizontal = if (large) 20.dp else 14.dp), Arrangement.spacedBy(if (large) 16.dp else 10.dp), Alignment.CenterVertically,
) {
    TurnArrow(turn.bend, Modifier.size(if (large) 88.dp else 56.dp))
    Column(Modifier.weight(1f)) {
        T(turn.metres?.let { distance(it) } ?: turn.action, if (large) 50 else 36, color = Color.White, weight = 700)
        T(turn.road.ifEmpty { turn.action }, if (large) 25 else 20, color = Color(0xE6FFFFFF), weight = 500)
        val end = listOfNotNull(turn.leftS?.let { "ถึง " + LocalTime.now().plusSeconds(it).let { t -> "%02d:%02d".format(t.hour, t.minute) } }, turn.leftM?.let { "อีก ${distance(it)}" })
        if (ends && end.isNotEmpty()) T(end.joinToString(" · "), if (large) 21 else 19, color = Color(0xE6FFFFFF))
    }
}

@Composable
private fun TurnArrow(bend: Int?, modifier: Modifier) = Canvas(modifier) {
    val u = size.minDimension / 100
    val line = Stroke(12 * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun head(at: Offset, degrees: Float) = rotate(degrees, at) {
        drawPath(Path().apply { moveTo(at.x, at.y - 24 * u); lineTo(at.x + 21 * u, at.y + 8 * u); lineTo(at.x - 21 * u, at.y + 8 * u); close() }, Color.White)
    }
    if (bend == null) {
        drawArc(Color.White, 100f, 300f, false, Offset(24 * u, 24 * u), Size(52 * u, 52 * u), style = line)
        return@Canvas head(Offset(78 * u, 40 * u), 0f)
    }
    val side = if (bend < 0) -1 else 1
    if (kotlin.math.abs(bend) > 150) {
        drawPath(Path().apply { moveTo((50 - 20 * side) * u, 92 * u); lineTo((50 - 20 * side) * u, 40 * u); cubicTo((50 - 20 * side) * u, 8 * u, (50 + 20 * side) * u, 8 * u, (50 + 20 * side) * u, 40 * u); lineTo((50 + 20 * side) * u, 56 * u) }, Color.White, style = line)
        return@Canvas head(Offset((50 + 20 * side) * u, 62 * u), 180f)
    }
    val foot = Offset((50 - (if (bend == 0) 0 else 18 * side)) * u, 92 * u)
    val knee = Offset(foot.x, 52 * u)
    val a = Math.toRadians(bend.toDouble())
    val tip = knee + Offset(kotlin.math.sin(a).toFloat(), -kotlin.math.cos(a).toFloat()) * (30 * u)
    drawPath(Path().apply { moveTo(foot.x, foot.y); lineTo(knee.x, knee.y); lineTo(tip.x, tip.y) }, Color.White, style = line)
    head(tip, bend.toFloat())
}

/** One thing the wireless connection needs. [fix] opens the place to put it right, of the app [of] where there is one; empty when only the phone can. */
data class Check(val name: String, val state: String, val ok: Boolean, val fix: String, val of: String? = null)

/** What the connection is doing, in the order it does it, so that nobody has to guess what to switch on. */
@Composable
fun LinkPage(back: () -> Unit) = Column(Modifier.fillMaxSize().padding(20.dp), Arrangement.spacedBy(14.dp)) {
    val c = LocalContext.current
    val receiver = Launch.receiver
    Header("เชื่อมต่อมือถือ", back)
    if (receiver == null) return@Column T("รุ่นนี้ไม่มีตัวรับ Android Auto", 22)
    val state by receiver.state.collectAsState()
    val step by receiver.step.collectAsState()
    val checks by produceState(emptyList<Check>(), state) { while (true) { value = receiver.checks(c); delay(2000) } }
    Row(Modifier.fillMaxWidth().height(96.dp).tile(if (state == LinkState.CONNECTED) Color(0xFF0B6B45) else colors.accent, 24.dp).padding(horizontal = 26.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
        val ink = if (state == LinkState.CONNECTED) Color.White else colors.onAccent
        Icon(R.drawable.ic_device_mobile, 42, ink)
        Column(Modifier.weight(1f)) {
            T("ตอนนี้", 17, color = ink)
            T(step, 28, color = ink, weight = 600)
        }
    }
    checks.forEachIndexed { i, check ->
        Row(
            Modifier.fillMaxWidth().height(82.dp).tile(colors.card) {
                if (check.fix.isNotEmpty()) Launch.start(c, if (check.of == null) Intent(check.fix) else Intent(check.fix, Uri.fromParts("package", check.of, null)), "กล่องนี้ไม่มีหน้าตั้งค่านี้")
            }.padding(horizontal = 24.dp),
            Arrangement.spacedBy(18.dp), Alignment.CenterVertically,
        ) {
            Box(Modifier.size(46.dp).tile(if (check.ok) Color(0xFF1E8E55) else colors.danger, 23.dp), Alignment.Center) {
                if (check.ok) Icon(R.drawable.car_ic_check, 28, Color.White) else T("${i + 1}", 24, color = Color.White, weight = 600)
            }
            T("${i + 1}. ${check.name}", 23, Modifier.weight(1f), weight = 500)
            T(check.state, 21, color = if (check.ok) colors.sub else colors.danger, weight = 500)
        }
    }
    val module by BlueModule.now.collectAsState()
    if (module != null) T("จับคู่จากในมือถือครั้งเดียวพอ แอปนี้กับแอปที่มากับกล่องใช้บลูทูธตัวเดียวกัน จึงไม่ต้องจับคู่แยก แต่ให้เปิดใช้ทีละแอป", 19, color = colors.sub, maxLines = 2)
    else T("ระบบทำเองตามลำดับ: หามือถือที่จับคู่ไว้ทางบลูทูธ แล้วส่ง Wi-Fi ของกล่องให้มือถือ จากนั้นเปิด Android Auto", 19, color = colors.sub, maxLines = 2)
    T("ในมือถือเปิดแค่บลูทูธกับ Wi-Fi ค้างไว้ ไม่ต้องเปิด server ถ้าต่อบลูทูธแล้วแต่แผนที่ไม่ขึ้นใน 1 นาที ให้ปิดแล้วเปิดบลูทูธในมือถือหนึ่งครั้ง", 19, color = colors.sub, maxLines = 2)
    Spacer(Modifier.weight(1f))
    // No room for the bar here, but the finger finds its way back all the same
    Row(Modifier.swipePages(Tab.AUTO), Arrangement.spacedBy(12.dp)) {
        @Composable fun key(icon: Int, text: String, onClick: () -> Unit) = Row(
            Modifier.weight(1f).height(76.dp).tile(colors.card, onClick = onClick), Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
        ) {
            Icon(icon, 30)
            T(text, 22, weight = 500)
        }
        if (state == LinkState.CONNECTED) key(R.drawable.ic_map_pin, "ไปที่แผนที่") { Launch.page(c, Page.MAP) }
        else key(R.drawable.ic_rotate, "เริ่มหาใหม่") { receiver.listen(c, again = true) }
        if (module == null) key(R.drawable.ic_device_mobile, "จับคู่บลูทูธ") { Launch.start(c, Intent(Settings.ACTION_BLUETOOTH_SETTINGS), "กล่องนี้ไม่มีหน้าตั้งค่านี้") }
        else key(R.drawable.ic_x, "หยุดแอปที่มากับกล่อง") {
            android.widget.Toast.makeText(c, "กด บังคับหยุด แล้วกลับมาหน้านี้", android.widget.Toast.LENGTH_LONG).show()
            Launch.start(c, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", BlueModule.RIVAL, null)), "กล่องนี้ไม่มีแอปนั้น")
        }
        key(R.drawable.ic_settings, "ตั้งค่าขั้นสูง") { receiver.settings(c) }
    }
}
