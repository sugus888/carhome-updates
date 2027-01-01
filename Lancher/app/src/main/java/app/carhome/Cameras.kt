package app.carhome

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private val Winds = listOf("เหนือ", "ตะวันออกเฉียงเหนือ", "ตะวันออก", "ตะวันออกเฉียงใต้", "ใต้", "ตะวันตกเฉียงใต้", "ตะวันตก", "ตะวันตกเฉียงเหนือ")

/** The way a heading points, in words. */
fun windText(heading: Int) = Winds[((heading.mod(360) + 22.5) / 45).toInt() % 8]

fun farText(metres: Double) = if (metres < 1000) "${(metres / 10).roundToInt() * 10} ม." else if (metres < 10_000) "%.1f กม.".format(metres / 1000) else "%,d กม.".format((metres / 1000).roundToInt())

/** All cameras and checkpoints, those the user saved apart from those that came with the app, the nearest first, and the chosen one on the map. */
@Composable
fun CamerasPage(back: () -> Unit) = Column(Modifier.fillMaxSize().padding(20.dp), Arrangement.spacedBy(14.dp)) {
    val c = LocalContext.current
    val cameras by Car.cameras.collectAsState()
    // Where the car was when the page opened: a list that sorts itself anew while driving cannot be read
    val here = remember { Car.drive.value }
    val lat = here.lat
    val lon = here.lon
    var mine by remember { mutableStateOf(cameras.any { it.mine }) }
    val sorted = remember(cameras, mine) {
        cameras.filter { it.mine == mine }.map { it to if (lat == null || lon == null) null else metres(lat, lon, it.lat, it.lon) }.sortedBy { it.second ?: 0.0 }
    }
    var chosen by remember(mine) { mutableStateOf(sorted.firstOrNull()?.first) }
    var sure by remember(chosen) { mutableStateOf(false) }
    Header("กล้องและด่านทั้งหมด", back)
    Row(Modifier.fillMaxSize(), Arrangement.spacedBy(18.dp)) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(10.dp)) {
            Row(Modifier.height(68.dp), Arrangement.spacedBy(10.dp)) {
                for (own in listOf(true, false)) Box(Modifier.weight(1f).fillMaxHeight().tile(if (mine == own) colors.accent else colors.card) { mine = own }, Alignment.Center) {
                    val n = cameras.count { it.mine == own }
                    T("${if (own) "เราเพิ่มเอง" else "มากับแอป"} (${"%,d".format(n)})", 24, color = if (mine == own) colors.onAccent else colors.ink, weight = 600)
                }
            }
            if (sorted.isEmpty()) T("ยังไม่มีจุดที่เพิ่มเอง กดบวกที่หน้าแรกตอนผ่านกล้องหรือด่าน", 22, Modifier.padding(10.dp), colors.sub, maxLines = 2)
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(sorted, { "${it.first.id} ${it.first.heading} ${it.first.mine} ${System.identityHashCode(it.first)}" }) { (camera, far) ->
                    val on = camera === chosen
                    val ink = if (on) colors.onAccent else colors.ink
                    val faint = if (on) colors.onAccent else colors.sub
                    val iso by produceState<Int?>(null, camera) { value = ProvinceArt.provinceAt(camera.lat, camera.lon) }
                    Row(Modifier.fillMaxWidth().height(82.dp).tile(if (on) colors.accent else colors.card) { chosen = camera }.padding(horizontal = 18.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                        Icon(if (camera.mobile) R.drawable.ic_barrier_block else R.drawable.ic_device_cctv, 34, if (on) ink else colors.accent)
                        Column(Modifier.weight(1f)) {
                            T((if (camera.mobile) "ด่านลอย" else "กล้อง") + (camera.limit?.let { " จำกัด $it" } ?: ""), 23, color = ink, weight = 600)
                            T(listOfNotNull(iso?.let { ProvinceNames[it] }, camera.heading?.let { "ขามุ่งทิศ${windText(it)}" }).joinToString(" · ").ifEmpty { "ไม่ทราบทิศ" }, 18, color = faint)
                        }
                        if (far != null) T(farText(far), 22, color = ink, weight = 600)
                    }
                }
            }
        }
        Column(Modifier.width(560.dp).fillMaxHeight(), Arrangement.spacedBy(10.dp)) {
            val at = chosen
            Box(Modifier.weight(1f).fillMaxWidth().tile(colors.card).clipToBounds(), Alignment.Center) {
                if (at == null) T("แตะจุดในรายการเพื่อดูบนแผนที่", 22, color = colors.sub)
                else key(at) { RoadMap(Drive(lat = at.lat, lon = at.lon, bearing = at.heading?.toFloat() ?: 0f), Modifier.fillMaxSize(), cameras, whole = true) }
            }
            if (at != null) Row(Modifier.fillMaxWidth().height(76.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                T("หัวลูกศรคือทิศที่รถวิ่งเข้าหา", 18, Modifier.weight(1f), colors.sub)
                Box(Modifier.width(250.dp).fillMaxHeight().tile(if (sure) colors.danger else colors.card) {
                    if (!sure) sure = true else {
                        Car.removeCamera(at)
                        chosen = null
                        Toast.makeText(c, "ลบแล้ว จุดนี้จะไม่เตือนอีก", Toast.LENGTH_LONG).show()
                    }
                }, Alignment.Center) { T(if (sure) "แตะอีกทีเพื่อลบ" else "ลบจุดนี้", 23, color = if (sure) colors.bg else colors.ink, weight = 600) }
            }
        }
    }
}
