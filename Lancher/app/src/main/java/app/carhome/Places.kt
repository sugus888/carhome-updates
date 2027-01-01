package app.carhome

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import java.time.LocalTime
import kotlin.math.cos

/** Home and work, one tap away; while on the way to one of them, how far it still is. Holding one changes where it is. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlaceCards(modifier: Modifier, change: (Goal) -> Unit) {
    val now by Guide.now.collectAsState()
    now?.let { return GuideCard(it, modifier) }
    val places by Guide.places.collectAsState()
    val previews by Guide.previews.collectAsState()
    Row(modifier, Arrangement.spacedBy(8.dp)) {
        for (goal in Goal.entries) {
            val set = goal in places
            Column(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(20.dp)).background(colors.card.copy(alpha = 0.92f))
                    .combinedClickable(onClick = { if (set) Guide.start(goal) else change(goal) }, onLongClick = { change(goal) }).padding(horizontal = 16.dp),
                Arrangement.Center,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(goal.icon, 26, colors.accent)
                    T(goal.title, 21, weight = 500)
                }
                val far = previews[goal]
                T(if (!set) "ตั้งจุด" else if (far != null && far.second < 200) "อยู่ที่นี่" else far?.let { timeText(it.first) } ?: "นำทาง", 30, Modifier.padding(top = 2.dp), if (set) colors.ink else colors.sub, 700)
                if (set && far != null && far.second >= 200) T("ประมาณ · ${distance(far.second)}", 17, color = colors.sub)
            }
        }
    }
}

@Composable
private fun GuideCard(g: Guidance, modifier: Modifier) = Column(
    modifier.clip(RoundedCornerShape(20.dp)).background(colors.card.copy(alpha = 0.92f)).padding(start = 18.dp, end = 8.dp), Arrangement.Center,
) {
    val gps = Car.drive.collectAsState().value.gps
    Row(Modifier.height(60.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Icon(g.goal.icon, 30, colors.accent)
        if (g.state == Guiding.ON_WAY) {
            T(timeText(g.leftS), 32, weight = 700)
            T(distance(g.leftM), 22, Modifier.weight(1f), colors.sub, 500)
        } else T(
            when (g.state) { Guiding.ARRIVED -> "ถึง${g.goal.title}แล้ว"; Guiding.NO_WAY -> "ไม่พบเส้นทาง"; else -> if (gps) "กำลังหาทาง" else "รอ GPS" }, 28, Modifier.weight(1f), weight = 700,
        )
        Box(Modifier.size(60.dp).tile(Color.Transparent) { Guide.stop() }, Alignment.Center) { Icon(R.drawable.ic_x, 32, colors.ink, "หยุดนำทาง") }
    }
    Box(Modifier.padding(end = 10.dp).fillMaxWidth().height(8.dp).background(colors.ink.copy(alpha = 0.16f), RoundedCornerShape(4.dp))) {
        val share = if (g.state == Guiding.ARRIVED) 1f else g.share
        Box(Modifier.fillMaxWidth(share.coerceAtLeast(0.02f)).fillMaxHeight().background(colors.accent, RoundedCornerShape(4.dp)))
    }
    val end = LocalTime.now().plusSeconds(g.leftS)
    T(
        when (g.state) {
            Guiding.ON_WAY -> "ถึง %02d:%02d".format(end.hour, end.minute) + if (g.route?.toll == true) " · ผ่านด่านเก็บเงิน" else " โดยประมาณ ไม่รวมรถติด"
            Guiding.NO_WAY -> "จะลองใหม่ให้เอง"
            Guiding.ARRIVED -> "จบการนำทาง"
            else -> "ไม่ต้องใช้เน็ต"
        },
        19, Modifier.padding(top = 5.dp), colors.sub,
    )
}

/** Asks which of the two places is meant, then where it is. */
@Composable
fun PlacesSheet(close: () -> Unit) {
    var goal by remember { mutableStateOf<Goal?>(null) }
    val places by Guide.places.collectAsState()
    goal?.let { return PlaceSheet(it, close) }
    Sheet("บ้านและที่ทำงาน", Goal.entries.map { Choice(it.title + if (it in places) " (ตั้งแล้ว)" else " (ยังไม่ตั้ง)", it.icon, false) { goal = it } }, { if (goal == null) close() })
}

private enum class How { MAP, TYPE }

@Composable
fun PlaceSheet(goal: Goal, close: () -> Unit) {
    val c = LocalContext.current
    val places by Guide.places.collectAsState()
    var how by remember { mutableStateOf<How?>(null) }
    fun save(p: Place) {
        Guide.set(goal, p)
        Toast.makeText(c, "ตั้ง${goal.title}แล้ว", Toast.LENGTH_SHORT).show()
        close()
    }
    BackHandler { if (how != null) how = null else close() }
    when (how) {
        How.MAP -> return PickOnMap(goal, places[goal], { how = null }, ::save)
        How.TYPE -> return TypePlace(goal, places[goal], { how = null }, ::save)
        null -> {}
    }
    val d = Car.drive.collectAsState().value
    Sheet(
        "${goal.title}อยู่ที่ไหน",
        listOfNotNull(
            if (d.gps && d.lat != null && d.lon != null) Choice("ตรงที่รถอยู่ตอนนี้", R.drawable.ic_car, false) { save(Place(d.lat, d.lon)) } else null,
            Choice("เลือกบนแผนที่", R.drawable.ic_map_2, false) { how = How.MAP },
            Choice("พิมพ์พิกัดจาก Google Maps", R.drawable.ic_map_pin, false) { how = How.TYPE },
            if (goal in places) Choice("ลบจุดนี้", R.drawable.ic_x, false) { Guide.set(goal, null) } else null,
        ),
        { if (how == null) close() },
    )
}

/** Metres to a dp, from near to far. */
private val Zooms = listOf(0.8f, 0.4f, 0.2f, 0.1f)

/** The map moves under a pin that stays in the middle. */
@Composable
private fun PickOnMap(goal: Goal, was: Place?, back: () -> Unit, save: (Place) -> Unit) = Box(Modifier.fillMaxSize().background(colors.bg).clipToBounds().clickable(enabled = false) {}) {
    var at by remember { mutableStateOf(was ?: Car.drive.value.run { if (lat != null && lon != null) Place(lat, lon) else Place(13.7563, 100.5018) }) }
    var zoom by remember { mutableIntStateOf(1) }
    val px = LocalDensity.current.density
    Box(Modifier.fillMaxSize().pointerInput(px) {
        detectDragGestures { change, by ->
            change.consume()
            val m = Zooms[zoom] * px * 111_195
            at = Place((at.lat + by.y / m).coerceIn(5.6, 20.5), (at.lon - by.x / m / cos(Math.toRadians(at.lat))).coerceIn(97.3, 105.7))
        }
    }) { RoadMap(Drive(lat = at.lat, lon = at.lon, bearing = 0f), Modifier.fillMaxSize(), whole = true, still = Zooms[zoom]) }
    Icon(R.drawable.ic_map_pin, 72, AlertRed, "จุดที่จะตั้ง", Modifier.align(Alignment.Center).offset(y = (-32).dp))
    Row(Modifier.fillMaxWidth().padding(20.dp).height(72.dp).tile(colors.card).padding(start = 22.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        T("ลากแผนที่ให้หมุดอยู่ตรง${goal.title}", 25, weight = 600)
        Box(Modifier.size(72.dp).tile(Color.Transparent, onClick = back), Alignment.Center) { Icon(R.drawable.ic_x, 34, colors.ink, "ปิด") }
    }
    Column(Modifier.align(Alignment.CenterEnd).padding(20.dp), Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(76.dp).tile(colors.card) { zoom = (zoom - 1).coerceAtLeast(0) }, Alignment.Center) { Icon(R.drawable.ic_plus, 36, colors.ink, "ขยาย") }
        Box(Modifier.size(76.dp).tile(colors.card) { zoom = (zoom + 1).coerceAtMost(Zooms.size - 1) }, Alignment.Center) { Icon(R.drawable.ic_minus, 36, colors.ink, "ย่อ") }
    }
    Box(Modifier.align(Alignment.BottomCenter).padding(24.dp).size(420.dp, 84.dp).tile(colors.accent) { save(at) }, Alignment.Center) {
        T("ใช้จุดนี้", 28, color = colors.onAccent, weight = 600)
    }
}

@Composable
private fun TypePlace(goal: Goal, was: Place?, back: () -> Unit, save: (Place) -> Unit) = Column(
    // A finger beside the field must not reach the page below
    Modifier.fillMaxSize().background(colors.bg).clickable(enabled = false) {}.padding(20.dp), Arrangement.spacedBy(16.dp),
) {
    var text by remember { mutableStateOf(was?.toText() ?: "") }
    val place = Place.parse(text)
    SheetTitle("พิกัดของ${goal.title}", back)
    Field("กดค้างที่จุดนั้นใน Google Maps แล้วนำเลขสองชุดมาใส่ เช่น 13.7563, 100.5018", text, Modifier.fillMaxWidth()) { text = it.take(60) }
    Box(Modifier.fillMaxWidth().height(84.dp).tile(if (place != null) colors.accent else colors.card) { place?.let(save) }, Alignment.Center) {
        T(if (place != null) "บันทึก" else "ยังไม่ใช่พิกัดในไทย", 28, color = if (place != null) colors.onAccent else colors.sub, weight = 600)
    }
    T("เก็บไว้ในกล่องนี้เท่านั้น", 20, color = colors.sub)
}
