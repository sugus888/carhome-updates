package app.carhome

import android.content.Context
import android.graphics.Rect
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val Amaps = listOf("com.autonavi.minimap", "com.autonavi.amapauto", "com.autonavi.amapautolite")

/** The app for the page with the strip: the chosen one, or Amap where it is installed. */
fun navApp(c: Context): String? =
    (listOfNotNull(Car.config.value.navPkg) + Amaps).firstOrNull { c.packageManager.getLaunchIntentForPackage(it) != null }

/**
 * The strip with a navigation app of the box beside it, for a drive with the phone's internet but without Android Auto.
 * The app floats over the right side as a free window, because Android lets nobody draw another app inside a page.
 */
@Composable
fun NavPage(pick: () -> Unit) = Box(Modifier.fillMaxSize().background(colors.bg)) {
    val c = LocalContext.current
    val a = remember(c) { c.activity() }
    val config by Car.config.collectAsState()
    val pkg = remember(config.navPkg) { navApp(c) }
    val px = LocalDensity.current.density
    var place by remember { mutableStateOf<Rect?>(null) }
    // What is behind a narrower window stays wholly behind it
    val narrow = remember(pkg) { pkg != null && onlyPortrait(c, pkg) }
    val spare = place?.takeIf { narrow }?.let { (it.right - upright(it).right) / px } ?: 0f
    val shown = Beside.nav.collectAsState().value.let { it != null && it == pkg }
    val beside by Beside.open.collectAsState()
    val coming by Beside.wanted.collectAsState()
    val allowed = remember { Beside.allowed(c) }
    val dismissed by Beside.dismissed.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var tries by remember(pkg) { mutableIntStateOf(0) }

    fun show() {
        val at = place ?: return
        if (a != null && pkg != null) Beside.showNav(a, pkg, at)
    }
    // Comes back by itself after a favourite or a menu, but does not fight someone who keeps closing it
    LaunchedEffect(pkg, shown, beside, coming, place, lifecycle, dismissed) {
        if (allowed && !dismissed && !shown && beside == null && coming == null) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(500)
            if (Beside.nav.value != pkg && tries < 3) {
                tries++
                show()
            }
        }
    }
    LaunchedEffect(shown) {
        if (shown) {
            delay(20_000)
            tries = 0
        }
    }
    DisposableEffect(a) {
        Beside.dismissed.value = false
        onDispose { a?.let(Beside::leave) }
    }

    Row(Modifier.fillMaxSize()) {
        // The system keeps the first 30 dp beside a window for resizing it, which the end of the strip's picture fills
        // Measured on the whole screen: with the window come the system bars, which make this page smaller but leave the window where it is
        val screen = remember(a) { a?.windowManager?.currentWindowMetrics?.bounds?.height() }
        Box(Modifier.width(((STRIP_WIDE + STRIP_FADE) * (screen?.let { it / 720f / px } ?: 1f)).dp).fillMaxHeight()) {
            CompositionLocalProvider(LocalDensity provides Density(px * STRIP_WIDE / PANEL_WIDTH, 1f)) { Panel(Side.NAV) }
        }
        Column(
            Modifier.weight(1f).fillMaxHeight().onGloballyPositioned {
                place = it.boundsInWindow().run { Rect(left.roundToInt(), top.roundToInt(), right.roundToInt(), bottom.roundToInt()) }
            }.padding(40.dp).padding(end = spare.dp),
            Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
        ) {
            val name = pkg?.let { appLabel(c, it) }
            Icon(R.drawable.ic_map_2, 80, colors.accent)
            T(name ?: "ยังไม่มี Amap ในกล่อง", 34, weight = 700)
            when {
                pkg == null -> T("ติดตั้ง Amap ก่อน หรือเลือกแอปนำทางอื่น", 23, color = colors.sub)
                !allowed -> T("กล่องยังไม่เปิดให้ซ้อนแอป ทำครั้งเดียวจบ", 23, color = colors.sub)
            }
            if (pkg != null && !allowed) {
                T("1. ตัวเลือกนักพัฒนา  2. เปิดหน้าต่างรูปแบบอิสระ  3. ปิดเปิดกล่องใหม่", 21, color = colors.sub)
                Wide("เปิดตัวเลือกนักพัฒนา", true) {
                    Launch.developer(c, "enable_freeform_support")
                }
                Wide("เปิดเต็มจอไปก่อน", false) { Launch.app(c, pkg) }
            }
            if (pkg != null && allowed) Wide("เปิด $name", true) { show() }
            Wide(if (pkg == null) "เลือกแอป" else "เปลี่ยนแอป", pkg == null, pick)
            // Seen only when the app is gone, or has come back as a small window
            if (pkg != null && allowed) Wide("แก้แอปย่อเป็นจอเล็ก", false) { Launch.noShrinking(c, pkg) }
        }
    }
}

@Composable
private fun Wide(text: String, main: Boolean, onClick: () -> Unit) = Box(
    Modifier.widthIn(max = 460.dp).fillMaxWidth().height(80.dp).tile(if (main) colors.accent else colors.card, onClick = onClick), Alignment.Center,
) { T(text, 25, color = if (main) colors.onAccent else colors.ink, weight = 600) }

/** Nothing but the way to the split screen, which is a screen of its own; see [SplitActivity]. */
@Composable
fun SplitStart(wanted: () -> Boolean) {
    val c = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
        // Another page was asked for while this screen was covered, and is only not drawn yet
        if (!wanted()) return@repeatOnLifecycle
        if (SplitActivity.shown) Launch.page(c, Page.HOME) else SplitActivity.shown = SplitActivity.open(c)
    } }
    Box(Modifier.fillMaxSize().background(colors.bg))
}

/** Names under which boxes ship their own CarPlay and Android Auto app. */
private val LinkNames = Regex("car ?play|car ?link|car ?kit|auto ?kit|[zt]-?link|carbit|easy ?conn", RegexOption.IGNORE_CASE)

/** The apps of this box worth a place beside the strip: for navigation, and its own ones for the phone. Always in the same order. */
fun besideApps(c: Context): List<Pair<String, String>> {
    val pm = c.packageManager
    val maps = KnownMaps.filter { pm.getLaunchIntentForPackage(it.first) != null }
    val launcher = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
    val links = pm.queryIntentActivities(launcher, 0).map { it.activityInfo.packageName to it.loadLabel(pm).toString() }.distinctBy { it.first }
        .filter { (pkg, name) -> pkg != c.packageName && (pkg == Car.config.value.linkPkg || isLinkApp(pkg, name)) }
    return (maps + links.sortedBy { it.first }).distinctBy { it.first }
}

fun isLinkApp(pkg: String, name: String) = LinkNames.containsMatchIn(name) || LinkNames.containsMatchIn(pkg.substringAfter('.'))

/** Chooses what stands beside the strip on the map page. */
@Composable
fun RightSheet(close: () -> Unit) {
    val c = LocalContext.current
    val config by Car.config.collectAsState()
    val found = remember { besideApps(c) }
    val now = if (config.right == RightSide.APP) remember(config.navPkg) { navApp(c) } else null
    val own = now?.takeIf { pkg -> found.none { it.first == pkg } }?.let { pkg -> pkg to (appLabel(c, pkg) ?: pkg) }
    var help by remember { mutableStateOf(false) }
    var third by remember { mutableStateOf(false) }
    if (help) return TaskbarHelp(close)
    if (third && now != null) return FreeWindowsHelp(now, close)
    // Android puts its row of icons under free windows on what it takes for a tablet, and no app may hide it
    val taskbar = c.applicationContext.resources.configuration.smallestScreenWidthDp >= 600
    Sheet(
        "แอปฝั่งขวา",
        listOf(RightSide.MAP to "Android Auto, ไม่มีมือถือใช้${navApp(c)?.let { appLabel(c, it) } ?: "แอปนำทาง"}", RightSide.WEB to "Android Auto, ไม่มีมือถือใช้แผนที่เว็บ").map { (side, name) ->
            Choice(name, R.drawable.ic_device_mobile, config.right == side) {
                Car.edit { it.copy(right = side) }
                // The app's window goes first: the phone's map must come out on top of it
                (c.activity() as? HomeActivity)?.let { if (Beside.nav.value != null) Beside.back(it) }
                Launch.page(c, Page.MAP)
            }
        } + (found + listOfNotNull(own)).map { (pkg, name) ->
            Choice(name, R.drawable.ic_map_pin, pkg == now) {
                Car.choose(Slot.NAV, pkg)
                Launch.page(c, Page.NAV)
            }
        } + Choice("แอปอื่น", R.drawable.ic_plus, false) { Launch.page(c, Page.PICK, Slot.NAV) } +
            listOfNotNull(now?.takeIf { !SplitActivity.best(c) }?.let { pkg -> Choice("แก้แอปย่อเป็นจอเล็ก", R.drawable.ic_settings, false) { Launch.noShrinking(c, pkg) } }) +
            listOfNotNull(if (taskbar && !SplitActivity.best(c)) Choice("ซ่อนแถบไอคอนด้านล่าง", R.drawable.ic_settings, false) { help = true } else null) +
            listOfNotNull(if (now != null && !Beside.allowed(c)) Choice("แบ่งจอ 1:2", R.drawable.ic_adjustments, false) { third = true } else null),
        { if (!help && !third) close() },
    )
}

/** How to be rid of the system's row of icons: below 600 dp Android takes the screen for a phone's, which has none. */
@Composable
private fun TaskbarHelp(close: () -> Unit) {
    val c = LocalContext.current
    Sheet(
        "ซ่อนแถบไอคอนด้านล่าง",
        listOf(
            Choice("1. หา \"ความกว้างที่เล็กที่สุด\"", null, false) {},
            Choice("2. จดเลขเดิม แล้วใส่ 540", null, false) {},
            Choice("เปิดช่องตั้งค่า", R.drawable.ic_settings, true) {
                Launch.developer(c, "density")
            },
        ),
        close,
    )
}
