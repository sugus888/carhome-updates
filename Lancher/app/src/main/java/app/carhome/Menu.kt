package app.carhome

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.composed
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** The size of [PageBar], and how far it stands from the corner. */
val BAR_WIDE = 640.dp
val BAR_HIGH = 88.dp
val BAR_AWAY = 18.dp

/** The pages [PageBar] leads to, in the order a finger swipes through them. */
val BarTabs = listOf(Tab.HOME, Tab.MAP, Tab.TRIP, Tab.GAUGE, Tab.APPS, Tab.AUTO)

/** The page that lies [step] further in [BarTabs], or null past either end. The video stands in the place of the map. */
fun tabBeside(on: Tab?, step: Int): Tab? = BarTabs.getOrNull(BarTabs.indexOf(on ?: Tab.MAP) + step)

/** A finger drawn to the left goes to the next page of [PageBar], to the right to the one before. */
fun Modifier.swipePages(on: Tab?): Modifier = composed {
    val c = LocalContext.current
    var way by remember { mutableFloatStateOf(0f) }
    val page by rememberUpdatedState(on)
    pointerInput(Unit) {
        detectHorizontalDragGestures(
            onDragCancel = { way = 0f },
            onDragEnd = {
                val step = if (way < -48.dp.toPx()) 1 else if (way > 48.dp.toPx()) -1 else 0
                way = 0f
                if (step != 0) tabBeside(page, step)?.let { go(c, it) }
            },
        ) { change, by ->
            change.consume()
            way += by
        }
        // Gives a little under the finger, so that one sees it is being drawn
    }.graphicsLayer { translationX = (way * 0.25f).coerceIn(-40.dp.toPx(), 40.dp.toPx()) }
}

/**
 * The one way between the pages: the same keys at the same spot, bottom left, on every page, so that a finger
 * finds them without looking; in the narrow strip it is smaller. A tap on the page one is on already calls [again].
 */
@Composable
fun PageBar(on: Tab?, modifier: Modifier, ink: Color = colors.ink, accent: Color = colors.accent, wide: Dp = BAR_WIDE, again: () -> Unit = {}, menu: () -> Unit) {
    val c = LocalContext.current
    val tight = wide < BAR_WIDE
    // The first page and the strip have more around their bar, all of which swipes as one
    Row(modifier.size(wide, BAR_HIGH).then(if (on == Tab.HOME || tight) Modifier else Modifier.swipePages(on))) {
        @Composable fun key(icon: Int, label: String, here: Boolean, share: Float, tap: () -> Unit) = Column(
            Modifier.weight(share).fillMaxHeight().clip(RoundedCornerShape(20.dp)).clickable(onClick = tap),
            Arrangement.Center, Alignment.CenterHorizontally,
        ) {
            val color = if (here) accent else ink
            Icon(icon, 42, color)
            T(label, if (tight) 17 else 20, Modifier.padding(top = 1.dp), color, if (here) 700 else 500)
            Box(Modifier.padding(top = 3.dp).size(40.dp, 4.dp).background(if (here) accent else Color.Transparent, RoundedCornerShape(3.dp)))
        }
        for (tab in BarTabs) key(tab.icon, tab.label, tab == on, if (tab == Tab.AUTO) 1.45f else 1f) { if (tab != on) go(c, tab) else again() }
        key(R.drawable.ic_menu_2, "เมนู", false, 0.8f, menu)
    }
}

private enum class Under { LOOK, CAMERA, MAP, RIGHT, PLACES }

/** Everything that is not a page of [PageBar], the same list wherever it is opened. [favourites] only where they can be shown. */
@Composable
fun MainMenu(columns: Int, favourites: (() -> Unit)? = null, close: () -> Unit) {
    val c = LocalContext.current
    var under by remember { mutableStateOf<Under?>(null) }
    val theme = Car.config.collectAsState().value.theme
    fun page(label: String, icon: Int, page: Page) = Choice(label, icon, false) { Launch.page(c, page) }
    val groups = listOf(
        "แอป" to listOfNotNull(
            page("แอปทั้งหมด", R.drawable.ic_layout_grid, Page.APPS),
            favourites?.let { Choice("แอปโปรด", R.drawable.ic_plus, false, it) },
            page("YouTube", R.drawable.ic_brand_youtube, Page.VIDEO),
            Choice("เพลงบลูทูธ", R.drawable.ic_device_mobile, false) {
                if (BlueModule.now.value != null) return@Choice Launch.page(c, Page.LINK)
                Toast.makeText(c, "ต่อมือถือกับกล่อง แล้วเปิดเพลงในมือถือ", Toast.LENGTH_LONG).show()
                Launch.start(c, Intent(Settings.ACTION_BLUETOOTH_SETTINGS), "กล่องนี้ไม่มีหน้าตั้งค่าบลูทูธ")
            },
            Choice("แอปฝั่งขวา", R.drawable.ic_map_2, false) { under = Under.RIGHT },
            Choice("แอปนำทาง", R.drawable.ic_switch_horizontal, false) { under = Under.MAP },
        ),
        "ระหว่างขับ" to listOf(
            Choice("บ้าน ที่ทำงาน", R.drawable.car_ic_home, false) { under = Under.PLACES },
            Choice("กล้อง ด่าน", R.drawable.ic_device_cctv, false) { under = Under.CAMERA },
            Choice("ผู้ช่วยเสียง", R.drawable.ic_microphone, false) { Launch.assistant(c) },
            Choice("โทรศัพท์", R.drawable.car_ic_phone, false) { Launch.phone(c) },
            page("ปรับเสียง EQ", R.drawable.ic_equalizer, Page.SOUND),
        ),
        "หน้าจอ" to listOf(
            Choice("ปรับแต่งหน้าจอ", R.drawable.ic_adjustments, false) { under = Under.LOOK },
            Choice("แสง: ${theme.label}", R.drawable.ic_sun, false, ::nextTheme),
            page("ฝากน้องไว้ในรถ", R.drawable.ic_paw, Page.PET),
            page("พักจอ", R.drawable.ic_moon, Page.REST),
        ),
        "กล่องและรถ" to listOf(
            page("เชื่อมต่อมือถือ", R.drawable.ic_device_mobile, Page.LINK),
            page("ข้อมูลรถ", R.drawable.ic_car, Page.CAR),
            page("ตั้งค่า", R.drawable.ic_settings, Page.SETTINGS),
        ),
    )
    BackHandler(onBack = close)
    Column(Modifier.fillMaxSize().background(colors.bg).clickable(enabled = false) {}.padding(20.dp), Arrangement.spacedBy(8.dp)) {
        SheetTitle("เมนู", close)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
            for ((name, choices) in groups) {
                T(name, 20, Modifier.padding(top = 6.dp), colors.sub, 600)
                // What opens a sheet of its own keeps the menu, which that sheet covers and then closes
                choices.chunked(columns).forEach { row -> ChoiceRow(row, columns) { if (under == null) close() } }
            }
        }
    }
    when (under) {
        Under.LOOK -> LookSheet({ Launch.page(c, Page.SETTINGS); close() }, close)
        Under.CAMERA -> CameraSheet(close)
        Under.MAP -> MapSheet(c, close)
        Under.RIGHT -> RightSheet(close)
        Under.PLACES -> PlacesSheet(close)
        null -> {}
    }
}
