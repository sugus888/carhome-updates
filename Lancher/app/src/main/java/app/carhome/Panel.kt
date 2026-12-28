package app.carhome

import android.content.Context
import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withStarted
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

private val KnownMaps = listOf(
    "com.google.android.apps.maps" to "Google Maps",
    "com.autonavi.minimap" to "Amap",
    "com.autonavi.amapauto" to "Amap Auto",
    "com.waze" to "Waze",
)

private enum class Open { MENU, LOOK, MAP, LIMIT, CAMERA }

/** The strip beside the map or video, drawn 560 units wide: time, speed, the car and the keys. */
@Composable
fun Panel(side: Side) = Box(Modifier.fillMaxSize().clipToBounds()) {
    val c = LocalContext.current
    var open by remember { mutableStateOf<Open?>(null) }
    BackToMapWhenMoving(c, side)
    val config by Car.config.collectAsState()
    val drive by Car.drive.collectAsState()
    val limit = limitNow(config, drive)
    val pace = if (drive.gps) pace(drive.speedKmh, limit?.kmh) else Pace.OK
    val tone = when (pace) {
        Pace.OK -> colors.accent
        Pace.NEAR -> colors.near
        Pace.AT, Pace.OVER -> colors.danger
    }
    val was = remember { booleanArrayOf(false) }
    val driving = isDriving(was[0], drive).also { was[0] = it }

    val speed = smoothSpeed(drive)
    val turn by Phone.turn.collectAsState()
    val song = MediaAccess.nowPlaying()

    Stage(tone, driving, drive.bearing, middle = 318f, zoom = 0.5f, sky = 1.14f)

    val now = clock()
    Column(Modifier.padding(26.dp, 24.dp)) {
        Big(now.hhmm(), 84, 200)
        T("วัน${Weekdays[now.dayOfWeek.value - 1]} ${now.dayOfMonth} ${Months[now.monthValue - 1]}", 21, Modifier.padding(top = 6.dp), colors.sub)
    }
    if (driving || limit != null) Box(Modifier.padding(26.dp, 164.dp)) { LimitSign(limit) { open = Open.LIMIT } }
    SpeedArc(drive, speed, limit, tone, Modifier.align(Alignment.TopEnd).padding(18.dp).size(222.dp))

    Column(Modifier.align(Alignment.BottomCenter).padding(18.dp).fillMaxWidth(), Arrangement.spacedBy(9.dp)) {
        Row(Modifier.fillMaxWidth().height(56.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            @Composable fun key(icon: Int, label: String, color: Color = colors.ink, onClick: () -> Unit) =
                Box(Modifier.size(60.dp).tile(Color.Transparent, onClick = onClick), Alignment.Center) { Icon(icon, 32, color, label) }
            if (driving) Spacer(Modifier.size(60.dp)) else key(R.drawable.ic_rotate, "หมุนรถ", if (spinning) colors.accent else colors.ink) { spinning = !spinning }
            Note(drive, limit, pace, Modifier.weight(1f).wrapContentWidth()) { open = Open.CAMERA }
            key(R.drawable.ic_volume, "ระดับเสียง") { showVolume(c) }
        }
        // What helps most right now: the next turn, otherwise how this drive is going
        turn?.let { TurnCard(it, Modifier.fillMaxWidth().height(92.dp)) } ?: TripFacts(drive) { Launch.page(c, Page.TRIP) }
        AccelStrip(drive, tone, Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 5.dp).height(12.dp))
        if (song != null) SongLine(song)
        Row(Modifier.fillMaxWidth().height(92.dp), Arrangement.spacedBy(9.dp)) {
            MediaKeys(side, song, Modifier.weight(1f).fillMaxHeight())
            PanelKey(R.drawable.car_ic_home, "หน้าแรก", colors.accent) { Launch.page(c, Page.HOME) }
            PanelKey(R.drawable.ic_layout_grid, "แอป") { Launch.page(c, Page.APPS) }
            PanelKey(R.drawable.ic_adjustments, "เมนู") { open = Open.MENU }
        }
    }
    when (open) {
        // Some of its choices open the next sheet, so it must not close that one
        Open.MENU -> MenuSheet(c, { open = it }) { if (open == Open.MENU) open = null }
        Open.LOOK -> LookSheet({ Launch.page(c, Page.SETTINGS) }) { open = null }
        Open.MAP -> MapSheet(c) { open = null }
        Open.LIMIT -> LimitSheet(2) { open = null }
        Open.CAMERA -> CameraSheet { open = null }
        null -> {}
    }
}

fun nextTheme() = Car.edit { it.copy(theme = ThemeMode.entries[(it.theme.ordinal + 1) % 3]) }

@Composable
private fun MenuSheet(c: Context, go: (Open) -> Unit, close: () -> Unit) = Sheet(
    "เมนู",
    listOf(
        Choice("พักจอ", R.drawable.ic_moon, false) { Launch.page(c, Page.REST) },
        Choice("แสงหน้าจอ", R.drawable.ic_sun, false) { nextTheme() },
        Choice("ผู้ช่วยเสียง", R.drawable.ic_microphone, false) { Launch.assistant(c) },
        Choice("โทรศัพท์", R.drawable.car_ic_phone, false) { Launch.phone(c) },
        Choice("กล้อง ด่าน", R.drawable.ic_device_cctv, false) { go(Open.CAMERA) },
        Choice("ทริป", R.drawable.ic_route, false) { Launch.page(c, Page.TRIP) },
        Choice("เกจ", R.drawable.ic_gauge, false) { Launch.page(c, Page.GAUGE) },
        Choice("แอปนำทาง", R.drawable.ic_switch_horizontal, false) { go(Open.MAP) },
        Choice("เชื่อมต่อมือถือ", R.drawable.ic_device_mobile, false) { Launch.page(c, Page.LINK) },
        Choice("ปรับแต่ง", R.drawable.ic_adjustments, false) { go(Open.LOOK) },
        Choice("ตั้งค่า", R.drawable.ic_settings, false) { Launch.page(c, Page.SETTINGS) },
    ),
    close, columns = 2,
)

/** The speed inside an arc of marks from 0 to 170 km/h; the marks lean in around the hand. */
@Composable
private fun SpeedArc(drive: Drive, speed: State<Float>, limit: Limit?, tone: Color, modifier: Modifier) = Box(modifier, Alignment.Center) {
    val best = drive.trip.maxKmh.toFloat().coerceAtMost(170f)
    val p = colors
    Canvas(Modifier.fillMaxSize()) {
        val r = size.minDimension / 2
        val at = speed.value.coerceIn(0f, 170f)
        fun mark(v: Float, from: Float, to: Float, color: Color, width: Float) {
            val a = Math.toRadians(135.0 + v / 170 * 270)
            val way = Offset(cos(a).toFloat(), sin(a).toFloat()) * r
            drawLine(color, center + way * from, center + way * to, width * density, StrokeCap.Round)
        }
        for (v in 0..170 step 2) {
            val lean = 0.13f * exp(-((v - at) / 6) * ((v - at) / 6))
            mark(v.toFloat(), 0.98f, 0.91f - lean, if (drive.gps && v < at) tone else p.ink.copy(alpha = 0.6f), 3.2f)
        }
        if (best >= 5) mark(best, 1f, 0.82f, p.near, 5f)
        if (limit != null) mark(limit.kmh.toFloat(), 1f, 0.82f, SignRed, 6f)
        mark(at, 1f, 0.7f, tone, 6f)
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        CompositionLocalProvider(LocalPalette provides colors.copy(ink = tone)) { SpeedNumber(speed, drive.gps, 80, 500) }
        T(if (drive.gps) "กม./ชม." else "กำลังหา GPS", 18, color = colors.sub)
    }
}

private val Modifier.glass @Composable get() = clip(RoundedCornerShape(26.dp))
    .background(if (dark) Color(0x26FFFFFF) else Color(0x66FFFFFF))
    .border(1.5.dp, if (dark) Color(0x33FFFFFF) else Color(0xCCFFFFFF), RoundedCornerShape(26.dp))

@Composable
private fun PanelKey(icon: Int, text: String, back: Color? = null, onClick: () -> Unit) = Column(
    Modifier.width(78.dp).fillMaxHeight().glass.clickable(onClick = onClick), Arrangement.Center, Alignment.CenterHorizontally,
) {
    Box(Modifier.size(46.dp).tile(back ?: if (dark) Color(0x26FFFFFF) else Color(0x22203040), 23.dp), Alignment.Center) { Icon(icon, 27, if (back != null) colors.onAccent else colors.ink) }
    T(text, 17, Modifier.padding(top = 2.dp))
}

@Composable
private fun TripFacts(drive: Drive, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().height(72.dp).glass.clickable(onClick = onClick), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
    val trip = drive.trip
    @Composable fun fact(value: String, name: String, color: Color = colors.ink) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
        T(value, 27, color = color, weight = 700)
        T(name, 16, color = colors.sub, weight = 500)
    }
    fact("%.1f".format(trip.distanceM / 1000), "กม.")
    fact(hoursMinutes(trip.movingMs), "ชม.ขับ")
    fact(if (trip.movingMs < 1000) "–" else "${trip.averageKmh.toInt()}", "เฉลี่ย")
    fact(if (trip.maxKmh < 5) "–" else "${trip.maxKmh.roundToInt()}", "สูงสุด", colors.near)
}

@Composable
private fun SongLine(song: Song) = Row(Modifier.fillMaxWidth().height(56.dp).glass.padding(horizontal = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    song.art?.let { Image(it.asImageBitmap(), null, Modifier.size(42.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop) } ?: Icon(R.drawable.ic_play_solid, 24)
    T(song.title.ifEmpty { "กำลังเล่นเพลง" }, 21, Modifier.weight(1f, fill = false), weight = 600)
    if (song.artist.isNotEmpty()) T(song.artist, 18, Modifier.widthIn(max = 170.dp), colors.sub)
}

/** YouTube, or the way back to the map while it is open, and the keys for whatever is playing. */
@Composable
private fun MediaKeys(side: Side, song: Song?, modifier: Modifier) {
    val c = LocalContext.current
    fun press(key: Int) = MediaAccess.press(c, key)
    Row(modifier.glass.padding(horizontal = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        if (side == Side.VIDEO) Box(Modifier.size(52.dp).tile(colors.accent, 15.dp) { go(c, Tab.MAP) }, Alignment.Center) { Icon(R.drawable.ic_map_pin, 32, colors.onAccent, "แผนที่") }
        else Box(Modifier.size(52.dp).tile(Color(0xFFFF0000), 15.dp) { go(c, Tab.VIDEO) }, Alignment.Center) { Icon(R.drawable.ic_play_solid, 28, Color.White, "YouTube") }
        Icon(R.drawable.ic_back_solid, 28, colors.ink, "เพลงก่อนหน้า", Modifier.clickable { press(KeyEvent.KEYCODE_MEDIA_PREVIOUS) }.padding(10.dp))
        Box(Modifier.size(62.dp).tile(colors.accent, 17.dp) { press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }, Alignment.Center) {
            Icon(if (song?.playing == true) R.drawable.ic_pause_solid else R.drawable.ic_play_solid, 34, colors.onAccent, "เล่นหรือหยุด")
        }
        Icon(R.drawable.ic_next_solid, 28, colors.ink, "เพลงถัดไป", Modifier.clickable { press(KeyEvent.KEYCODE_MEDIA_NEXT) }.padding(10.dp))
    }
}

@Composable
private fun MapSheet(c: Context, close: () -> Unit) {
    val current = Car.config.collectAsState().value.mapPkg
    val found = remember { KnownMaps.filter { c.packageManager.getLaunchIntentForPackage(it.first) != null } }
    val own = remember(current) { if (found.any { it.first == current }) null else appLabel(c, current)?.let { current to it } }
    Sheet(
        "เปิดแอปนำทางเต็มจอ",
        (found + listOfNotNull(own)).map { (pkg, name) ->
            Choice(name, R.drawable.ic_map_pin, pkg == current) {
                Car.edit { it.copy(mapPkg = pkg) }
                Launch.app(c, pkg)
            }
        } + Choice("แอปอื่น", R.drawable.ic_plus, false) { Launch.page(c, Page.PICK, Slot.MAP) },
        close,
    )
}

/** The camera ahead, overspeed or a watched road; empty when there is nothing to say. */
@Composable
private fun Note(drive: Drive, limit: Limit?, pace: Pace, modifier: Modifier, onClick: () -> Unit) {
    val over = pace == Pace.OVER
    val camera = drive.camera
    val (icon, text) = when {
        camera != null -> camera.icon to camera.text()
        over && limit != null -> R.drawable.ic_gauge to "เกิน ${(drive.speedKmh - limit.kmh).toInt()} กม./ชม."
        drive.roadLimit?.watched == true -> R.drawable.ic_device_cctv to WATCHED_ROAD
        else -> return Spacer(modifier)
    }
    val back = if (over) AlertRed else if (camera != null) colors.accent else colors.card
    val ink = if (over) Color.White else if (camera != null) colors.onAccent else colors.ink
    Row(modifier.height(56.dp).tile(back, 28.dp, onClick).padding(horizontal = 18.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Icon(icon, 28, ink)
        T(text, 20, color = ink, weight = 500)
    }
}

@Composable
private fun CameraSheet(close: () -> Unit) {
    // Frozen when the sheet opens: the car keeps moving while the driver reaches for the button
    val here = remember { Car.drive.value }
    val lat = here.lat
    val lon = here.lon
    val cameras by Car.cameras.collectAsState()
    val nearest = remember { if (lat == null || lon == null) null else cameras.minByOrNull { metres(lat, lon, it.lat, it.lon) }?.takeIf { metres(lat, lon, it.lat, it.lon) < 1000 } }
    fun add(label: String, icon: Int, mobile: Boolean) = if (lat == null || lon == null) null else Choice(label, icon, false) {
        Car.addCamera(Camera(lat, lon, here.bearing?.toInt(), limitNow(Car.config.value, here)?.kmh, mine = true, mobile = mobile))
    }
    Sheet(
        if (lat == null) "ยังไม่ได้ตำแหน่ง GPS" else "กล้องและด่าน",
        listOfNotNull(
            add("บันทึกกล้องฟิกตรงนี้", R.drawable.ic_device_cctv, false),
            add("บันทึกด่านลอยตรงนี้", R.drawable.ic_barrier_block, true),
            nearest?.let { Choice("ลบ${if (it.mobile) "ด่านลอย" else "กล้อง"}ใกล้สุด (${metres(lat!!, lon!!, it.lat, it.lon).toInt()} ม.)", R.drawable.ic_x, false) { Car.removeCamera(it) } },
        ),
        close,
    )
}

fun shortTime(ms: Long) = if (ms < 60_000) "${ms / 1000} วินาที" else "${ms / 60_000} นาที"

/** Swaps the video for the map once the car is really moving. */
@Composable
private fun BackToMapWhenMoving(c: Context, side: Side) {
    val moving = Car.drive.collectAsState().value.let { it.gps && it.speedKmh > 10 }
    val enabled = Car.config.collectAsState().value.mapWhenMoving
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(moving, side, enabled) {
        // A hidden panel keeps composing; it must not pull the map over the trip or gauge page
        if (moving && enabled && side == Side.VIDEO) lifecycle.withStarted { Launch.page(c, Page.MAP) }
    }
}
