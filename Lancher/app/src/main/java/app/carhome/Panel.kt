package app.carhome

import android.content.Context
import android.graphics.Rect
import android.view.KeyEvent
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.ui.graphics.graphicsLayer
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

internal val KnownMaps = listOf(
    "com.google.android.apps.maps" to "Google Maps",
    "com.autonavi.minimap" to "Amap",
    "com.autonavi.amapauto" to "Amap Auto",
    "com.waze" to "Waze",
)

private enum class Open { MENU, RIGHT, LIMIT, CAMERA, FAVOURITE, REFUSED }

/** Height of what always stands at the bottom: the keys and the line above them. */
private const val KEYS_HIGH = 175f

/** The strip beside the map or video, drawn 560 units wide: time, speed, the car and the keys. [tab] is the page it stands on. */
@Composable
fun Panel(side: Side, tab: Tab = Tab.MAP) = BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
    val c = LocalContext.current
    var dockAt by remember { mutableStateOf<Rect?>(null) }
    var app by remember { mutableStateOf("") }
    val covered = Beside.open.collectAsState().value != null
    // The favourites are out of the way until asked for in the menu; under an app they are the way back
    var asked by remember { mutableStateOf(false) }
    val dock = asked || covered
    var was by remember { mutableStateOf(covered) }
    LaunchedEffect(covered) {
        if (was && !covered) asked = false
        was = covered
    }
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
    val moved = remember { booleanArrayOf(false) }
    val driving = isDriving(moved[0], drive).also { moved[0] = it }

    KeepWeatherFresh(drive.gps)
    val speed = smoothSpeed(drive)
    val shown by remember { derivedStateOf { speed.value.roundToInt() } }
    // The road keeps to the limit; the figures and scales have the colour of the speed itself
    val (steady, flashing) = speedTone(if (drive.gps) shown else 0)
    val guide by Guide.now.collectAsState()
    val turn = Phone.turn.collectAsState().value ?: guide?.turn
    val song = MediaAccess.nowPlaying()

    // A wide strip is a low one: there the trip makes way for the turn or the song, so that the car keeps some room
    val high = maxHeight.value
    val low = high < 860
    val squeezed = low && song != null
    // The turn stands beside the clock and the gauge below it; without a turn the gauge moves up, but its figure stays clear of the clock
    val gaugeAt by animateFloatAsState(if (turn == null) 84f else if (low) 126f else 180f, label = "gauge")
    val wide = if (low) 258 else 300
    val top = gaugeAt + if (low) 205f else 262f
    val bottom = high - (KEYS_HIGH + (if (dock) DOCK_HIGH + 9f else 0f) + (if (squeezed) 0f else 81f) + (if (song != null) 65f else 0f))
    val zoom = ((bottom - top) / 215).coerceIn(0.4f, 1.15f)
    // The car itself sits a little below the middle of its picture
    // An app in a window of its own lies on top: there is nothing to fade into, and the picture simply runs up to it
    Box(Modifier.fillMaxSize().then(if (side == Side.NAV) Modifier else Modifier.fadeEdge()).background(colors.bg)) {
        Stage(tone, speed, drive.accel, pace == Pace.OVER, middle = (top + bottom) / 2 - 34 * zoom - (high - 720) / 2, zoom = zoom)
    }

    val now = clock()
    Box(Modifier.fillMaxSize().padding(end = PANEL_FADE.dp)) {
        Column(Modifier.padding(26.dp, 24.dp)) {
            Big(now.hhmm(), 84, 200)
            T("วัน${Weekdays[now.dayOfWeek.value - 1]} ${now.dayOfMonth} ${Months[now.monthValue - 1]}", 21, Modifier.padding(top = 6.dp), colors.sub)
            ProvinceNames[provinceHere()]?.let { T(it, 21, color = colors.ink, weight = 600) }
        }
        if (driving || limit != null) Box(Modifier.padding(start = 26.dp, top = 200.dp)) { LimitSign(limit) { open = Open.LIMIT } }
        CameraSign(drive, tooFastAtCamera(drive, limit), if (low) Modifier.padding(start = 142.dp, top = 200.dp) else Modifier.padding(start = 26.dp, top = 330.dp)) { open = Open.CAMERA }
        StatusLine(Modifier.align(Alignment.TopEnd).padding(top = 5.dp, end = 18.dp))
        turn?.let { TurnTop(it, !low, Modifier.align(Alignment.TopEnd).padding(top = 34.dp, end = 18.dp).size(284.dp, if (low) 92.dp else 146.dp)) }
        PanelSpeed(drive, speed, limit, steady, wide, Modifier.align(Alignment.TopEnd).padding(top = gaugeAt.dp, end = 10.dp))

        // The rows above the bar swipe along with it: it is low here, and Android may keep the lowest edge for its own gestures
        Column(Modifier.align(Alignment.BottomCenter).padding(18.dp).fillMaxWidth().swipePages(tab.takeIf { side != Side.VIDEO }), Arrangement.spacedBy(9.dp)) {
            TooFast(drive, limit, pace, Modifier.align(Alignment.CenterHorizontally))
            Row(Modifier.fillMaxWidth().height(60.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                @Composable fun key(icon: Int, label: String, color: Color = colors.ink, onClick: () -> Unit) =
                    Box(Modifier.size(60.dp).tile(Color.Transparent, onClick = onClick), Alignment.Center) { Icon(icon, 32, color, label) }
                key(R.drawable.ic_arrow_left, "กลับหน้าก่อน") { Launch.back(c) }
                key(R.drawable.ic_plus, "บันทึกกล้องหรือด่านตรงนี้", colors.accent) { open = Open.CAMERA }
                MediaKeys(side, song, Modifier.weight(1f).fillMaxHeight())
                key(R.drawable.ic_volume, "ระดับเสียง") { showVolume(c) }
            }
            if (!squeezed) TripFacts(drive) { Launch.page(c, Page.TRIP) }
            if (song != null) SongLine(song)
            PageBar(tab.takeIf { side != Side.VIDEO }, Modifier.align(Alignment.Start), wide = (PANEL_WIDTH - 36).dp, again = { open = Open.RIGHT }) { open = Open.MENU }
            if (dock) Dock(
                { dockAt }, { asked = false }, { app = it; open = Open.FAVOURITE }, { app = it; open = Open.REFUSED },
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
    }
    TooFastGlow(tooFastAtCamera(drive, limit))
    when (open) {
        Open.MENU -> MainMenu(2, { asked = true }) { open = null }
        Open.RIGHT -> RightSheet { open = null }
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

/** The gauge of the first page, [wide] units across, with the speed as a figure in the middle of its arc. */
@Composable
private fun PanelSpeed(drive: Drive, speed: State<Float>, limit: Limit?, steady: Color, wide: Int, modifier: Modifier) = Box(modifier) {
    val c = LocalContext.current
    SpeedGauge(drive, speed, limit, Modifier.size(wide.dp, (wide * 0.97f).dp), small = true) { Launch.page(c, Page.TRIP) }
    // The middle of the arc lies at 152, 178 of the 335 units that the gauge is drawn in
    Column(Modifier.size((wide * 304 / 335).dp, (wide * 356 / 335).dp), Arrangement.Center, Alignment.CenterHorizontally) {
        CompositionLocalProvider(LocalPalette provides colors.copy(ink = steady)) { SpeedNumber(speed, drive.gps, wide * 76 / 258, 500) }
        T(if (drive.gps) "กม./ชม." else "กำลังหา GPS", 18, color = colors.ink, weight = 500)
    }
}

internal val Modifier.glass @Composable get() = clip(RoundedCornerShape(26.dp))
    .background(if (dark) Color(0x26FFFFFF) else Color(0x66FFFFFF))
    .border(1.5.dp, if (dark) Color(0x33FFFFFF) else Color(0xCCFFFFFF), RoundedCornerShape(26.dp))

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
    Row(modifier.padding(horizontal = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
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
fun MapSheet(c: Context, close: () -> Unit) {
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
    val lower = drive.lower
    if ((pace != Pace.OVER || limit == null) && lower != null) return Row(modifier.height(56.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Icon(R.drawable.ic_gauge, 30, colors.near)
        T("อีก ${lower.metres} ม. จำกัด ${lower.kmh}", 24, color = colors.near, weight = 600)
    }
    if (pace != Pace.OVER || limit == null) return
    Row(modifier.height(56.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Icon(R.drawable.ic_gauge, 30, colors.danger)
        T("เกิน ${(drive.speedKmh - limit.kmh).toInt()} กม./ชม.", 24, color = colors.danger, weight = 600)
    }
}

/** The camera or checkpoint ahead as a round sign below the speed limit; not there when there is nothing to warn of. */
@Composable
internal fun CameraSign(drive: Drive, fast: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val camera = drive.camera
    val strong = cameraBlink(camera)
    if (camera == null) return
    val (back, ink) = cameraColors(camera, fast)
    Column(modifier.width(104.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.size(104.dp).graphicsLayer { alpha = strong }.tile(back, 52.dp, onClick), Arrangement.Center, Alignment.CenterHorizontally) {
            Icon(camera.icon, 38, ink)
            T(camera.away, 22, color = ink, weight = 700)
        }
        // Empties while the camera comes nearer
        if (camera.left < 1) CountDown(camera, Modifier.padding(top = 6.dp).size(104.dp, 8.dp))
        T(if (camera.camera.mobile) "ด่านลอย" else "กล้อง", 17, color = colors.sub)
    }
}

@Composable
fun CountDown(camera: CameraAhead, modifier: Modifier) {
    val back = colors.track
    val fill = colors.ink
    Canvas(modifier) {
        val round = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
        drawRoundRect(back, cornerRadius = round)
        drawRoundRect(fill, size = androidx.compose.ui.geometry.Size(size.width * camera.left, size.height), cornerRadius = round)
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
    val strong = cameraBlink(camera)
    if (camera != null) {
        val (back, ink) = cameraColors(camera, tooFastAtCamera(drive, limit))
        Row(Modifier.graphicsLayer { alpha = strong }.tile(back, 12.dp).padding(horizontal = 12.dp, vertical = 2.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Icon(camera.icon, 28, ink)
            T(camera.away, 26, color = ink, weight = 700)
        }
    }
    if (limit != null) T("จำกัด ${limit.kmh}", 28, color = colors.sub, weight = 600)
}

@Composable
internal fun CameraSheet(close: () -> Unit) {
    // Frozen when the sheet opens: the car keeps moving while the driver reaches for the button
    val here = remember { Car.drive.value }
    val lat = here.lat
    val lon = here.lon
    val cameras by Car.cameras.collectAsState()
    val nearest = remember { if (lat == null || lon == null) null else nearestCamera(cameras, lat, lon, here.bearing?.toDouble()) }
    val c = LocalContext.current
    fun add(label: String, icon: Int, mobile: Boolean) = if (lat == null || lon == null) null else Choice(label, icon, false) {
        Car.addCamera(Camera(lat, lon, here.bearing?.toInt(), limitNow(Car.config.value, here)?.kmh, mine = true, mobile = mobile, motorway = here.roadLimit?.watched))
        android.widget.Toast.makeText(c, "บันทึกแล้ว ครั้งหน้าจะเตือนก่อนถึงจุดนี้", android.widget.Toast.LENGTH_LONG).show()
    }
    Sheet(
        if (lat == null) "ยังไม่ได้ตำแหน่ง GPS" else "เพิ่มจุดตรงที่กดบวก",
        listOfNotNull(
            add("บันทึกกล้องฟิกตรงนี้", R.drawable.ic_device_cctv, false),
            add("บันทึกด่านลอยตรงนี้", R.drawable.ic_barrier_block, true),
            // The places from lists of kilometres can be some hundred metres off
            nearest?.let { Choice("ย้าย${if (it.mobile) "ด่านลอย" else "กล้อง"}ใกล้สุดมาตรงนี้ (${metres(lat!!, lon!!, it.lat, it.lon).toInt()} ม.)", R.drawable.ic_map_pin, false) {
                Car.removeCamera(it)
                Car.addCamera(it.movedTo(lat, lon))
                android.widget.Toast.makeText(c, "ย้ายแล้ว ครั้งหน้าจะเตือนตามจุดนี้", android.widget.Toast.LENGTH_LONG).show()
            } },
            nearest?.let { Choice("ลบ${if (it.mobile) "ด่านลอย" else "กล้อง"}ใกล้สุด (${metres(lat!!, lon!!, it.lat, it.lon).toInt()} ม.)", R.drawable.ic_x, false) { Car.removeCamera(it) } },
            Choice("ดูกล้องและด่านทั้งหมด", R.drawable.ic_map_2, false) { Launch.page(c, Page.CAMERAS) },
        ),
        close,
    )
}

fun shortTime(ms: Long) = if (ms < 60_000) "${ms / 1000} วินาที" else "${ms / 60_000} นาที"
