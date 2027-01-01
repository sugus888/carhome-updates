package app.carhome

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/** A trip that is over. Times are those of the satellites, in ms since 1970: the box's own clock is wrong until it has been online. */
data class PastTrip(
    val start: Long, val end: Long, val distanceM: Double, val elapsedMs: Long, val stoppedMs: Long, val stops: Int,
    val maxKmh: Double, val hardAccels: Int, val hardBrakes: Int, val from: Int?, val to: Int?,
) {
    val movingMs get() = elapsedMs - stoppedMs
    val averageKmh get() = if (movingMs < 1000) 0.0 else distanceM / movingMs * 3600

    fun toCsv() = listOf(start, end, distanceM.roundToInt(), elapsedMs, stoppedMs, stops, maxKmh.roundToInt(), hardAccels, hardBrakes, from ?: "", to ?: "").joinToString(",")

    companion object {
        fun parse(line: String): PastTrip? = runCatching {
            val p = line.split(',')
            PastTrip(p[0].toLong(), p[1].toLong(), p[2].toDouble(), p[3].toLong(), p[4].toLong(), p[5].toInt(), p[6].toDouble(), p[7].toInt(), p[8].toInt(), p[9].toIntOrNull(), p[10].toIntOrNull())
        }.getOrNull()
    }
}

/** Where and when the present trip began and was last seen. */
data class TripEnds(val start: Long = 0, val end: Long = 0, val from: Int? = null, val to: Int? = null)

/** Whether the car stood so long between two satellite times that what follows is another trip. */
fun isNewTrip(end: Long, now: Long) = end > 0 && now - end > NEW_TRIP_AFTER_MS

const val NEW_TRIP_AFTER_MS = 5 * 3_600_000L

/** The trips that are over, the oldest first, in a file on the box. They never leave it: [Report] does not send them. */
object TripLog {
    private const val LEAST_M = 500
    private const val MOST = 400
    private fun file(c: Context) = File(c.filesDir, "trips.csv")

    @Synchronized
    fun add(c: Context, trip: Trip, ends: TripEnds) {
        if (trip.distanceM < LEAST_M || ends.start == 0L) return
        val past = PastTrip(ends.start, ends.end, trip.distanceM, trip.elapsedMs, trip.stoppedMs, trip.stops, trip.maxKmh, trip.hardAccels, trip.hardBrakes, ends.from, ends.to)
        runCatching {
            val f = file(c)
            val lines = if (f.exists()) f.readLines() else emptyList()
            f.writeText((lines + past.toCsv()).takeLast(MOST).joinToString("\n", postfix = "\n"))
        }.onFailure { Diary.add("trip log: $it") }
    }

    @Synchronized
    fun all(c: Context): List<PastTrip> = runCatching { file(c).readLines().mapNotNull(PastTrip::parse) }.getOrDefault(emptyList())
}

private fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDateTime()

/** From one province to another, or within one. */
fun wayText(from: String?, to: String?) = when {
    from == null && to == null -> ""
    from == to || to == null -> from ?: ""
    from == null -> to
    else -> "$from → $to"
}

/** Every trip that is over, the latest first, by month. */
@Composable
fun PastTripsPage(close: () -> Unit) = Column(Modifier.fillMaxSize().background(colors.bg).clickable(enabled = false) {}.padding(20.dp), Arrangement.spacedBy(14.dp)) {
    val c = LocalContext.current
    BackHandler(onBack = close)
    val trips by produceState<List<PastTrip>?>(null) { value = withContext(Dispatchers.IO) { TripLog.all(c).reversed() } }
    Header("ทริปที่ผ่านมา", close)
    val all = trips ?: return
    if (all.isEmpty()) return Column(Modifier.fillMaxSize(), Arrangement.spacedBy(10.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Icon(R.drawable.ic_route, 70)
        T("ยังไม่มีทริปที่จบแล้ว", 30, weight = 600)
        T("จอดเกิน 5 ชั่วโมง หรือกดเริ่มทริปใหม่ ทริปก่อนหน้าจะมาอยู่ตรงนี้", 22, color = colors.sub)
    }
    val months = remember(all) { all.groupBy { day(it.start).run { year to monthValue } } }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        months.forEach { (month, list) ->
            item {
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween) {
                    T("${Months[month.second - 1]} ${month.first + 543}", 23, color = colors.accent, weight = 600)
                    T("${list.size} ทริป รวม ${"%,d".format((list.sumOf { it.distanceM } / 1000).roundToInt())} กม.", 21, color = colors.sub)
                }
            }
            items(list) { TripRow(it) }
        }
    }
}

@Composable
private fun TripRow(trip: PastTrip) = Row(Modifier.fillMaxWidth().height(104.dp).tile(colors.card).padding(horizontal = 24.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
    val start = day(trip.start)
    val end = day(trip.end)
    Column(Modifier.weight(1f)) {
        T("${Weekdays[start.dayOfWeek.value - 1]} ${start.dayOfMonth} ${Months[start.monthValue - 1]}  ${start.hhmm()}–${end.hhmm()}", 25, weight = 600)
        T(wayText(trip.from?.let { ProvinceNames[it] }, trip.to?.let { ProvinceNames[it] }).ifEmpty { "ไม่ทราบจังหวัด" }, 21, color = colors.sub)
    }
    @Composable fun fact(value: String, name: String, wide: Int) = Column(Modifier.width(wide.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        T(value, 30, weight = 600)
        T(name, 17, color = colors.sub)
    }
    fact("%.1f".format(trip.distanceM / 1000), "กม.", 120)
    fact(hoursMinutes(trip.elapsedMs), "ชม.", 100)
    fact("${trip.stoppedMs / 60_000}", "จอด นาที", 100)
    fact("${trip.averageKmh.roundToInt()}", "เฉลี่ย กม./ชม.", 130)
    fact("${trip.maxKmh.roundToInt()}", "สูงสุด", 90)
}
