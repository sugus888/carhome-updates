package app.carhome

import android.content.Context
import android.graphics.Rect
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
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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

private enum class Open { MENU, LOOK, MAP, LIMIT, CAMERA, FAVOURITE, REFUSED }

/** Height of what always stands at the bottom: the favourites, the keys, the bar of the acceleration and the line above them. */
private const val KEYS_HIGH = 206f + DOCK_HIGH + 9

/** The strip beside the map or video, drawn 560 units wide: time, speed, the car and the keys. */
@Composable
fun Panel(side: Side) = BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
    val c = LocalContext.current
    var dockAt by remember { mutableStateOf<Rect?>(null) }
    var app by remember { mutableStateOf("") }
    val covered = Beside.open.collectAsState().value != null
    // Around a free window the system keeps 30 dp for itself to catch resizing fingers: no key may stand there
    val rim = (34 * c.resources.displayMetrics.density).roundToInt()
    var open by remember { mutableStateOf<Open?>(null) }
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
    val shown by remember { derivedStateOf { speed.value.roundToInt() } }
    // The road keeps to the limit; the figures and scales have the colour of the speed itself
    val (steady, flashing) = speedTone(if (drive.gps) shown else 0)
    val turn by Phone.turn.collectAsState()
    val song = MediaAccess.nowPlaying()

    // A wide strip is a low one: there the trip makes way for the turn or the song, so that the car keeps some room
    val high = maxHeight.value
    val low = high < 860
    val squeezed = low && (turn != null || song != null)
    val top = if (turn != null || !low) 316f else 222f
    val bottom = high - (KEYS_HIGH + (if (squeezed) 0f else 81f) + (if (song != null) 65f else 0f))
    val zoom = ((bottom - top) / 215).coerceIn(0.4f, 1.15f)
    // The car itself sits a little below the middle of its picture
    Stage(tone, speed, drive.accel, pace == Pace.OVER, middle = (top + bottom) / 2 - 34 * zoom - (high - 720) / 2, zoom = zoom)

    val now = clock()
    Column(Modifier.padding(26.dp, 24.dp)) {
        Big(now.hhmm(), 84, 200)
        T("วัน${Weekdays[now.dayOfWeek.value - 1]} ${now.dayOfMonth} ${Months[now.monthValue - 1]}", 21, Modifier.padding(top = 6.dp), colors.sub)
        ProvinceNames[provinceHere()]?.let { T(it, 21, color = colors.ink, weight = 600) }
    }
    if (driving || limit != null) Box(Modifier.padding(start = 26.dp, top = 200.dp)) { LimitSign(limit) { open = Open.LIMIT } }
    CameraSign(drive, pace == Pace.AT || pace == Pace.OVER, Modifier.padding(start = 26.dp, top = 330.dp)) { open = Open.CAMERA }
    turn?.let { TurnCard(it, Modifier.align(Alignment.TopEnd).padding(top = 218.dp, end = 18.dp).width(394.dp).height(88.dp)) }
    SpeedArc(drive, speed, limit, steady, flashing, Modifier.align(Alignment.TopEnd).padding(18.dp).size(222.dp))

    Column(Modifier.align(Alignment.BottomCenter).padding(18.dp).fillMaxWidth(), Arrangement.spacedBy(9.dp)) {
        Row(Modifier.fillMaxWidth().height(56.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            @Composable fun key(icon: Int, label: String, color: Color = colors.ink, onClick: () -> Unit) =
                Box(Modifier.size(60.dp).tile(Color.Transparent, onClick = onClick), Alignment.Center) { Icon(icon, 32, color, label) }
            Spacer(Modifier.size(60.dp))
            TooFast(drive, limit, pace, Modifier.weight(1f).wrapContentWidth())
            key(R.drawable.ic_volume, "ระดับเสียง") { showVolume(c) }
        }
        if (!squeezed) TripFacts(drive) { Launch.page(c, Page.TRIP) }
        Row(Modifier.fillMaxWidth().height(22.dp).padding(horizontal = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            T("Dcc −", 18, color = if (drive.accel < -0.2) colors.danger else colors.sub, weight = 700)
            AccelStrip(drive, steady, Modifier.weight(1f).height(12.dp))
            T("+ Acc", 18, color = if (drive.accel > 0.2) steady else colors.sub, weight = 700)
        }
        if (song != null) SongLine(song)
        Row(Modifier.fillMaxWidth().height(92.dp), Arrangement.spacedBy(9.dp)) {
            MediaKeys(side, song, Modifier.weight(1f).fillMaxHeight())
            PanelKey(R.drawable.car_ic_home, "หน้าแรก", colors.accent) { Launch.page(c, Page.HOME) }
            PanelKey(R.drawable.ic_layout_grid, "แอป") { Launch.page(c, Page.APPS) }
            PanelKey(R.drawable.ic_adjustments, "เมนู") { open = Open.MENU }
        }
        Dock(
            { dockAt }, { app = it; open = Open.FAVOURITE }, { app = it; open = Open.REFUSED },
            Modifier.fillMaxWidth().height(DOCK_HIGH.dp).onGloballyPositioned {
                val strip = it.parentLayoutCoordinates?.parentLayoutCoordinates?.boundsInWindow() ?: return@onGloballyPositioned
                dockAt = Rect(strip.left.roundToInt(), strip.top.roundToInt(), strip.right.roundToInt(), it.boundsInWindow().top.roundToInt() - rim)
            },
        )
    }
    if (covered) Glance(
        drive, limit, steady,
        with(LocalDensity.current) { rim.toDp() }, Modifier.fillMaxSize().padding(bottom = (18 + DOCK_HIGH).dp),
    )
    when (open) {
        // Some of its choices open the next sheet, so it must not close that one
        Open.MENU -> MenuSheet(c, { open = it }) { if (open == Open.MENU) open = null }
        Open.LOOK -> LookSheet({ Launch.page(c, Page.SETTINGS) }) { open = null }
        Open.MAP -> MapSheet(c) { open = null }
        Open.LIMIT -> LimitSheet(2) { open = null }
        Open.CAMERA -> CameraSheet { open = null }
        Open.FAVOURITE -> Sheet(
            appLabel(c, app) ?: "แอปโปรด",
            listOf(
                Choice("เอาออกจากแอปโปรด", R.drawable.ic_x, false) { Car.edit { it.copy(favourites = it.favourites - app) } },
                Choice("เปิดเต็มจอ", R.drawable.ic_layout_grid, false) { Launch.app(c, app) },
            ),
            { open = null },
        )
        Open.REFUSED -> FreeWindowsHelp(app) { open = null }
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
        Choice("ปรับเสียง EQ", R.drawable.ic_equalizer, false) { Launch.page(c, Page.SOUND) },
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
private fun SpeedArc(drive: Drive, speed: State<Float>, limit: Limit?, steady: Color, tone: Color, modifier: Modifier) = Box(modifier, Alignment.Center) {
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
        CompositionLocalProvider(LocalPalette provides colors.copy(ink = steady)) { SpeedNumber(speed, drive.gps, 80, 500) }
        T(if (drive.gps) "กม./ชม." else "กำลังหา GPS", 18, color = colors.sub)
    }
}

internal val Modifier.glass @Composable get() = clip(RoundedCornerShape(26.dp))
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
private fun TripFacts(drive: Drive, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().height(72.dp).clip(RoundedCornerShape(26.dp)).clickable(onClick = onClick), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
    val trip = drive.trip
    @Composable fun fact(value: String, name: String, color: Color = colors.ink) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
        T(value, 27, color = color, weight = 700)
        T(name, 16, color = colors.sub, weight = 500)
    }
    fact("%.1f".format(trip.distanceM / 1000), "เดินทาง กม.")
    fact("${trip.stoppedMs / 60_000}", "จอด นาที")
    fact(if (trip.movingMs < 1000) "–" else "${trip.averageKmh.toInt()}", "เฉลี่ย กม./ชม.")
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

/** How much too fast the car is; empty when it is not. */
@Composable
private fun TooFast(drive: Drive, limit: Limit?, pace: Pace, modifier: Modifier) {
    if (pace != Pace.OVER || limit == null) return Spacer(modifier)
    Row(modifier.height(56.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Icon(R.drawable.ic_gauge, 30, colors.danger)
        T("เกิน ${(drive.speedKmh - limit.kmh).toInt()} กม./ชม.", 24, color = colors.danger, weight = 600)
    }
}

/** The camera or checkpoint ahead as a round sign below the speed limit; not there when there is nothing to warn of. */
@Composable
private fun CameraSign(drive: Drive, fast: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val camera = drive.camera
    val flash = cameraFlash(camera)
    if (camera == null && drive.roadLimit?.watched != true) return
    val (back, ink) = if (camera == null) colors.card to colors.ink else cameraColors(camera, fast, flash)
    Column(modifier.width(104.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.size(104.dp).tile(back, 52.dp, onClick), Arrangement.Center, Alignment.CenterHorizontally) {
            Icon(camera?.icon ?: R.drawable.ic_device_cctv, 38, ink)
            T(camera?.away ?: "หลายจุด", 22, color = ink, weight = 700)
        }
        T(if (camera == null) "ถนนนี้" else if (camera.camera.mobile) "ด่านลอย" else if (camera.camera.confirmed) "กล้อง" else "อาจมีกล้อง", 17, color = colors.sub)
    }
}

/** What the driver still has to see while another app covers the strip: speed, limit and the camera ahead. */
@Composable
private fun Glance(drive: Drive, limit: Limit?, tone: Color, high: Dp, modifier: Modifier) = Row(
    // The strip behind the app must not peep out around it
    modifier.background(colors.bg).wrapContentHeight(Alignment.Bottom).height(high).padding(horizontal = 28.dp), Arrangement.SpaceBetween, Alignment.CenterVertically,
) {
    T(if (drive.gps) "${drive.speedKmh.roundToInt()} กม./ชม." else "กำลังหา GPS", 32, color = if (drive.gps) tone else colors.sub, weight = 700)
    val camera = drive.camera
    val flash = cameraFlash(camera)
    if (camera != null) {
        val (back, ink) = cameraColors(camera, limit != null && drive.speedKmh >= limit.kmh, flash)
        Row(Modifier.tile(back, 12.dp).padding(horizontal = 12.dp, vertical = 2.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Icon(camera.icon, 28, ink)
            T(camera.away, 26, color = ink, weight = 700)
        }
    }
    if (limit != null) T("จำกัด ${limit.kmh}", 28, color = colors.sub, weight = 600)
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
