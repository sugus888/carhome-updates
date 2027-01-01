package app.carhome

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.app.Activity
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class Page {
    HOME, MAP, VIDEO, TRIP, GAUGE, APPS, SETTINGS, PICK, CAR, REST, LINK, SOUND, PET, CAMERAS,

    /** The map page with an app of this box beside the strip; see [RightSide.APP]. */
    NAV,

    /** The web map of this box, also while a phone is there; [MAP] is the phone's then. */
    BOX_MAP;

    val isMap get() = this == MAP || this == NAV
}

fun Activity.fullScreen() {
    if (Build.VERSION.SDK_INT >= 30) {
        window.setDecorFitsSystemWindows(false)
        window.decorView.windowInsetsController?.run {
            hide(WindowInsets.Type.systemBars())
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    } else {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = 0x1000 or 0x4 or 0x2 or 0x400 or 0x200 or 0x100
    }
}

/** The pages behind the one on screen, for the key that goes back. */
class Trail {
    private val pages = ArrayDeque<Page>()

    /** [from] is left for [to]. The first page is where every way ends, and a list to choose from is no place to return to. */
    fun leave(from: Page, to: Page) {
        if (to == Page.HOME) pages.clear() else if (from != to && from != Page.PICK) pages.addLast(from)
        if (pages.size > 20) pages.removeFirst()
    }

    val toHome get() = pages.isEmpty() || pages.last() == Page.HOME

    fun back(): Page = pages.removeLastOrNull() ?: Page.HOME
}

class HomeActivity : ComponentActivity() {
    private var shown by mutableStateOf(Page.HOME)
    private val trail = Trail()
    private var page
        get() = shown
        set(to) {
            // The map page is one page to the user, whatever stands beside the strip
            if (!(shown.isMap && to.isMap)) trail.leave(shown, to)
            if (to == Page.NAV) SplitActivity.shown = false
            shown = to
            Launch.onHome = to == Page.HOME
            Launch.watching = to == Page.VIDEO
        }
    private var visible = false
    private var webUsed = false
    private val web by lazy { WebPages(this).also { webUsed = true } }
    private var slot by mutableStateOf(Slot.MAP)

    /** Bumped on every return to this screen so permission rows and the app list refresh. */
    private var visit by mutableIntStateOf(0)

    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        DriveService.start(this)
        Launch.receiver?.listen(this)
        visit++
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        fullScreen()
        DriveService.newTop()
        // Asked for from the phone's map: the app was open already, so no show
        if (readPage(intent)) Intro.end() else page = startPage()
        if (page != Page.HOME) Intro.end()
        setContent {
            CarTheme(1280) {
                BackHandler {
                    val side = when (page) { Page.MAP, Page.BOX_MAP -> Side.MAP; Page.VIDEO -> Side.VIDEO; else -> null }
                    if (side == null || !web.back(side)) goBack()
                }
                when (page) {
                    Page.MAP, Page.BOX_MAP -> BesidePage(web, Side.MAP)
                    Page.VIDEO -> BesidePage(web, Side.VIDEO)
                    Page.NAV -> if (SplitActivity.best(this)) SplitStart { page == Page.NAV } else NavPage { slot = Slot.NAV; page = Page.PICK }
                    Page.LINK -> LinkPage(::goBack)
                    Page.SOUND -> SoundPage(::goBack)
                    Page.HOME -> {
                        HomePage(web, visit, pick = { slot = it; page = Page.PICK }) { page = it }
                        PhoneOnHome()
                    }
                    Page.TRIP -> TripPage()
                    Page.GAUGE -> GaugePage()
                    Page.APPS -> AppsPage("แอปทั้งหมด", visit, back = ::goBack, settings = { page = Page.SETTINGS }) { Launch.app(this, it) }
                    Page.PICK -> AppsPage(slot.title, visit, back = ::goBack) { pkg ->
                        Car.choose(slot, pkg)
                        if (slot == Slot.FAVOURITE) Launch.page(this, Page.MAP) // back to the strip it was added to
                        else if (slot == Slot.NAV) goBack()
                        else if (slot.key >= 0) page = Page.HOME // to see it on its key
                        else {
                            Launch.app(this, pkg)
                            page = Page.HOME
                        }
                    }
                    Page.REST -> RestPage(::goBack)
                    // Android Auto may have come up behind the sign
                    Page.PET -> PetPage { if (Launch.receiver?.state?.value == LinkState.CONNECTED) Launch.page(this, if (trail.toHome && Car.config.value.phoneOnHome) Page.HOME else Page.MAP) else goBack() }
                    Page.CAR -> CarPage(::goBack)
                    Page.CAMERAS -> CamerasPage(::goBack)
                    Page.SETTINGS -> SettingsPage(visit, ::askPermissions, ::goBack, { page = Page.CAR }) { slot = it; page = Page.PICK }
                }
            }
        }
        if (!DriveService.hasLocation(this) || Launch.receiver?.missing(this)?.isNotEmpty() == true) askPermissions()
    }

    private fun askPermissions() {
        val wanted = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
        Launch.receiver?.let { wanted += it.missing(this) }
        ask.launch(wanted.toTypedArray())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Beside.asked(this)
        // The Home button carries no page: always land somewhere predictable
        if (!readPage(intent)) page = Page.HOME
    }

    private fun startPage() = if (Car.config.value.openMapAtStart && Launch.openMap == null) Launch.mapPage(this) else Page.HOME

    override fun onDestroy() {
        if (webUsed) web.close()
        super.onDestroy()
    }

    /** To the page before this one. The phone's map is a screen of its own, which [Launch.page] opens while there is a phone. */
    fun goBack() {
        val to = trail.back()
        if (to == Page.NAV) SplitActivity.shown = false
        shown = to
        Launch.onHome = to == Page.HOME
        if (to == Page.MAP) Launch.page(this, Page.MAP)
    }

    fun open(to: Page, of: Slot?) {
        of?.let { slot = it }
        page = to
    }

    private fun readPage(i: Intent): Boolean {
        // Back from the phone's map: whatever was open here before it came
        if (i.getBooleanExtra("back", false)) {
            if (page.isMap) goBack()
            return true
        }
        val wanted = Page.entries.find { it.name == i.getStringExtra("page") } ?: return false
        Slot.entries.find { it.name == i.getStringExtra("slot") }?.let { slot = it }
        // Asked for from the phone's map, which lay over this screen: there the way back leads
        if (!visible && Launch.receiver?.state?.value == LinkState.CONNECTED) shown = if (Launch.onHome && Car.config.value.phoneOnHome) Page.HOME else Page.MAP
        page = if (wanted == Page.MAP) Launch.mapPage(this) else wanted
        return true
    }

    override fun onResume() {
        super.onResume()
        DriveService.start(this)
        // Nothing to press: the phone is awaited for as long as it takes
        Launch.receiver?.listen(this)
        visit++
    }

    override fun onStart() {
        super.onStart()
        visible = true
        if (page == Page.HOME) Intro.arrive()
        if (webUsed) web.resume()
    }

    /**
     * The phone's map has come over the sign for the pet. It has to come up, because the link only runs once it is
     * there: kept away, a link stays half open and no later one is let in. So the sign returns over it.
     */
    private fun signBack(tries: Int = 15) {
        window.decorView.postDelayed({
            if (visible || !Launch.signUp) return@postDelayed
            if (Launch.receiver?.state?.value == LinkState.CONNECTED) {
                startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("page", Page.PET.name))
            } else if (tries > 0) signBack(tries - 1)
        }, 1500)
    }

    override fun onStop() {
        super.onStop()
        visible = false
        if (Launch.signUp) signBack()
        Beside.covered()
        Intro.leave()
        if (webUsed) web.pause()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        Launch.touchedAt = android.os.SystemClock.elapsedRealtime()
    }

    override fun onTopResumedActivityChanged(top: Boolean) {
        super.onTopResumedActivityChanged(top)
        Beside.onTop(this, top)
    }

    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        if (focus) fullScreen()
    }
}

/** While a phone is there, the first page is the one on the Android Auto screen, which has the phone's map in it. */
@Composable
private fun PhoneOnHome() {
    val c = LocalContext.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val linked = Launch.receiver?.state?.collectAsState()?.value == LinkState.CONNECTED
    LaunchedEffect(linked) {
        if (!linked) {
            Launch.phoneClosed = false
            return@LaunchedEffect
        }
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            // At the end of a session the picture goes a moment before the link does
            kotlinx.coroutines.delay(150)
            if (!Launch.phoneClosed) Launch.openHome?.invoke(c)
        }
    }
}

data class AppInfo(val pkg: String, val label: String, val icon: ImageBitmap)

fun appLabel(c: Context, pkg: String): String? =
    runCatching { c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrNull()

private fun loadApps(c: Context): List<AppInfo> {
    val pm = c.packageManager
    return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .distinctBy { it.activityInfo.packageName }
        .filter { it.activityInfo.packageName != c.packageName }
        .map { AppInfo(it.activityInfo.packageName, it.loadLabel(pm).toString(), it.loadIcon(pm).toBitmap(144, 144).asImageBitmap()) }
        .sortedBy { it.label.lowercase() }
}

@Composable
fun Header(title: String, back: () -> Unit, extra: @Composable RowScope.() -> Unit = {}) =
    Row(Modifier.fillMaxWidth().height(72.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
        Box(Modifier.size(72.dp).tile(colors.card, onClick = back), Alignment.Center) { Icon(R.drawable.ic_arrow_left, 38, colors.ink, "กลับ") }
        T(title, 32, Modifier.weight(1f), weight = 600)
        T(clock().hhmm(), 32, weight = 600)
        extra()
    }

@Composable
private fun AppsPage(title: String, visit: Int, back: () -> Unit, settings: (() -> Unit)? = null, onPick: (String) -> Unit) =
    Box(Modifier.fillMaxSize()) {
    var menuOpen by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(20.dp).padding(bottom = if (settings != null) BAR_HIGH + 6.dp else 0.dp), Arrangement.spacedBy(18.dp)) {
        val c = LocalContext.current
        val apps by produceState<List<AppInfo>>(emptyList(), visit) { value = withContext(Dispatchers.IO) { loadApps(c) } }
        Header(title, back) {
            if (settings != null) Box(Modifier.size(72.dp).tile(colors.card, onClick = settings), Alignment.Center) {
                Icon(R.drawable.ic_settings, 38, colors.ink, "ตั้งค่า")
            }
        }
        LazyVerticalGrid(
            GridCells.Fixed(5), Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(18.dp), horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            items(apps, { it.pkg }) { app ->
                Column(Modifier.height(172.dp).tile(colors.card, 22.dp) { onPick(app.pkg) }.padding(12.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                    Image(app.icon, null, Modifier.size(80.dp))
                    Spacer(Modifier.height(10.dp))
                    T(app.label, 21, weight = 500)
                }
            }
        }
    }
    // Only the list of all apps is a page of its own; the others are there to choose from
    if (settings != null) PageBar(Tab.APPS, Modifier.align(Alignment.BottomStart).padding(start = BAR_AWAY, bottom = BAR_AWAY)) { menuOpen = true }
    if (menuOpen) MainMenu(4) { menuOpen = false }
    }

@Composable
private fun SettingsPage(visit: Int, askPermissions: () -> Unit, back: () -> Unit, car: () -> Unit, pick: (Slot) -> Unit) {
    val c = LocalContext.current
    val config by Car.config.collectAsState()
    fun open(action: String) = Launch.start(c, Intent(action), "กล่องนี้ไม่มีหน้าตั้งค่านี้")
    fun yes(on: Boolean) = if (on) "เปิด" else "ปิด"
    val location = remember(visit) { DriveService.hasLocation(c) }
    val media = remember(visit) { MediaAccess.allowed(c) }
    val isHome = remember(visit) {
        c.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName == c.packageName
    }
    val update = Updates.state.collectAsState().value
    val sent = Report.state.collectAsState().value
    val sound by Sound.eq.collectAsState()
    val reserve by MusicReserve.on.collectAsState()
    val speech by Speech.volume.collectAsState()
    var plateOpen by remember { mutableStateOf(false) }
    if (plateOpen) return PlatePage { plateOpen = false }
    var keysOpen by remember { mutableStateOf(false) }
    if (keysOpen) return HomeKeysSheet(null, pick) { keysOpen = false }
    val way by Ways.now.collectAsState()
    var wayOpen by remember { mutableStateOf(false) }
    if (wayOpen) return WayPage { wayOpen = false }
    var tankOpen by remember { mutableStateOf(false) }
    if (tankOpen) return Stepper(
        "ถังน้ำมันรถเราจุกี่ลิตร", config.tankLitres * 10, 100..1500, "ดูได้จากคู่มือรถ", { tankOpen = false }, whole = true,
    ) { v -> Car.edit { it.copy(tankLitres = v / 10) } }
    val others = remember {
        c.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo }.filter { it.packageName != c.packageName && it.packageName != "com.android.settings" }
    }

    Column(Modifier.fillMaxSize().padding(20.dp), Arrangement.spacedBy(18.dp)) {
        Header("ตั้งค่า", back)
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            fun row(a: Pair<String, String>, onA: () -> Unit, b: Pair<String, String>? = null, onB: () -> Unit = {}) = item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Option(a, Modifier.weight(1f), onA)
                    if (b != null) Option(b, Modifier.weight(1f), onB) else Spacer(Modifier.weight(1f))
                }
            }
            row("ข้อมูลรถของฉัน" to "City Turbo", car, "ป้ายทะเบียนรถ" to config.plate.number.ifEmpty { "แตะเพื่อใส่" }, { plateOpen = true })
            row("ปรับเสียงเพลง (EQ)" to if (sound.on) "เปิด" else "ปิด", { Launch.page(c, Page.SOUND) }, "แอปโปรดหน้าแรก" to config.keys.joinToString(" · ") { keyTitle(c, it) }, { keysOpen = true })
            row(
                "กันเพลงสะดุด" to yes(reserve) + " (ต่อมือถือใหม่เพื่อใช้)", { MusicReserve.turn(!reserve) },
                "เสียงผู้ช่วยและนำทาง" to "$speech%", { MusicReserve.speech(when (speech) { 100 -> 85; 85 -> 70; 70 -> 50; 50 -> 35; else -> 100 }) },
            )
            row(
                "ฝากน้องขึ้นจอเอง" to if (config.pet.told) petAfterText(config.pet.afterMin) else "แตะเพื่อใส่ชื่อน้องก่อน",
                { if (!config.pet.told) Launch.page(c, Page.PET) else Car.edit { it.copy(pet = it.pet.copy(afterMin = PetAfter[(PetAfter.indexOf(it.pet.afterMin) + 1) % PetAfter.size])) } },
                "กล้องและด่านทั้งหมด" to "เปิดดู", { Launch.page(c, Page.CAMERAS) },
            )
            row(
                "Launcher หลัก" to if (isHome) "ใช้ตัวนี้อยู่" else "แตะเพื่อตั้ง", { open(Settings.ACTION_HOME_SETTINGS) },
                "ตำแหน่ง (GPS)" to if (location) "อนุญาตแล้ว" else "แตะเพื่ออนุญาต", askPermissions,
            )
            row(
                "แสดงชื่อเพลง" to if (media) "อนุญาตแล้ว" else "แตะเพื่ออนุญาต", { open(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) },
                "แอปนำทาง" to (appLabel(c, config.mapPkg) ?: "ยังไม่ได้เลือก"), { pick(Slot.MAP) },
            )
            row(
                "แอป Android Auto" to (config.linkPkg?.let { appLabel(c, it) } ?: "ยังไม่ได้เลือก"), { pick(Slot.PHONE_LINK) },
                "Android Auto ในหน้าแรก" to yes(config.phoneOnHome), { Car.edit { it.copy(phoneOnHome = !it.phoneOnHome) } },
            )
            row(
                "เปิดแผนที่เมื่อสตาร์ต" to yes(config.openMapAtStart), { Car.edit { it.copy(openMapAtStart = !it.openMapAtStart) } },
                "กลับแผนที่เมื่อรถวิ่ง" to yes(config.mapWhenMoving), { Car.edit { it.copy(mapWhenMoving = !it.mapWhenMoving) } },
            )
            row(
                "สีหน้าจอ" to config.theme.label, { Car.edit { it.copy(theme = ThemeMode.entries[(it.theme.ordinal + 1) % 3]) } },
                "ตั้งค่า Android" to "เปิด", { open(Settings.ACTION_SETTINGS) },
            )
            row(
                "ความจุถังน้ำมัน" to "${config.tankLitres} ลิตร", { tankOpen = true },
                "เสียงเตือนกล้อง" to yes(config.cameraSound), { Car.edit { it.copy(cameraSound = !it.cameraSound) } },
            )
            row(
                "เตือนเมื่อขับเร็วเกิน" to yes(config.speedSound), { Car.edit { it.copy(speedSound = !it.speedSound) } },
                "ขนาดตัวหนังสือ Android Auto" to (if (config.phoneSize == 100) "ปกติ" else "ใหญ่") + " (ต่อมือถือใหม่เพื่อใช้)",
                { Car.edit { it.copy(phoneSize = if (it.phoneSize == 100) 130 else 100) } },
            )
            row(
                "แอปคู่แถบซ้าย" to (navApp(c)?.let { appLabel(c, it) } ?: "แตะเพื่อเลือก"), { pick(Slot.NAV) },
                "บันทึกอาการของกล่อง" to "ส่งให้คนแก้แอป", { Diary.share(c) },
            )
            row(
                "ส่งบันทึกอาการเอง" to if (!config.report) "ปิด แตะเพื่อเปิด" else "เปิด" + sent.let { if (it.isEmpty()) "" else " · $it" }, {
                    Car.edit { it.copy(report = !it.report) }
                    Report.send(c, null, now = true)
                },
                "ทดสอบป้ายนำทาง" to "แตะเพื่อลอง", { if (Phone.demo()) back() },
            )
            row(
                "ทดสอบเตือนกล้อง" to "แตะเพื่อลอง", { if (DriveService.demo()) back() else askPermissions() },
                "เชื่อมต่อมือถือ" to "ดูขั้นตอน", { Launch.page(c, Page.LINK) },
            )
            if (Launch.receiver != null) row("วิธีต่อมือถือ" to way.way.title + if (way.trouble != null) " (ฮอตสปอตไม่สำเร็จ)" else "", { wayOpen = true })
            row(
                "รุ่น ${Updates.version(c)}" to when (update) {
                    UpdateState.None -> "แตะเพื่อเช็กอัปเดต"
                    UpdateState.Checking -> "กำลังเช็ก"
                    is UpdateState.Found -> "มีรุ่นใหม่ แตะเพื่อโหลด"
                    is UpdateState.Loading -> "กำลังโหลด ${update.percent}%"
                    is UpdateState.Ready -> "แตะเพื่อติดตั้ง"
                    is UpdateState.Failed -> update.why
                },
                { if (update is UpdateState.Ready) Updates.install(c) else Updates.check(c, now = true) },
            )
            others.forEach { app ->
                row("Launcher เดิม" to (appLabel(c, app.packageName) ?: app.packageName), {
                    Launch.start(c, Intent().setComponent(ComponentName(app.packageName, app.name)), "เปิดไม่ได้")
                })
            }
            item {
                T("ชื่อเพลงจากมือถือขึ้นเองเมื่อต่อ Android Auto ส่วนเพลงที่เล่นในกล่องต้องอนุญาตที่แถวแสดงชื่อเพลง", 18, color = colors.sub) }
            item {
                T("ข้อมูลถนนและกล้อง © OpenStreetMap contributors (ODbL)", 18, color = colors.sub)
            }
            item { T("อากาศจาก Open-Meteo (open-meteo.com) CC BY 4.0 ส่วน PM 2.5 มาจาก CAMS", 18, color = colors.sub) }
        }
    }
}

@Composable
private fun CarPage(back: () -> Unit) = Column(Modifier.fillMaxSize().padding(20.dp), Arrangement.spacedBy(18.dp)) {
    Header(MyCar.NAME, back)
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MyCar.sheet.forEach { (title, facts) ->
            item { T(title, 24, Modifier.padding(top = 8.dp), color = colors.accent, weight = 600) }
            facts.chunked(2).forEach { pair ->
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        pair.forEach { (name, value) ->
                            Row(Modifier.weight(1f).height(66.dp).tile(colors.card).padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                                T(name, 20, Modifier.weight(1f), color = colors.sub)
                                T(value, 21, weight = 600)
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        item { T("จากคู่มือและแคตตาล็อก Honda ประเทศไทย ส่วนยาง 16 นิ้วและค่าสิ้นเปลืองมาจากสื่อรถยนต์", 18, color = colors.sub) }
    }
}

@Composable
private fun Option(text: Pair<String, String>, modifier: Modifier, onClick: () -> Unit) = Row(
    modifier.height(84.dp).tile(colors.card, onClick = onClick).padding(horizontal = 24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    T(text.first, 23, Modifier.weight(1f), weight = 500)
    T(text.second, 21, color = colors.accent, weight = 500)
}
