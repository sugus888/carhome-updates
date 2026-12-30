package app.carhome

import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

const val MAX_FAVOURITES = 4

/** Height of the row of favourites, in strip units. */
const val DOCK_HIGH = 72

internal tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/**
 * The place for the [n]th app. Android moves a new window 80 dp aside when a corner of it lies within 4 pixels of
 * another window's, so no two may share an upper or a lower edge.
 */
fun apart(place: Rect, n: Int): Rect = (n % 12 * 5).let { Rect(place.left, place.top + it, place.right, place.bottom - it) }

/**
 * A place for an app that only knows portrait, like Amap. In a window wider than high Android would draw it aside and with its lower
 * end off the screen. A little narrower than high, as the status bar takes some of the height.
 */
fun upright(place: Rect): Rect = Rect(place.left, place.top, minOf(place.right, place.left + place.height() * 9 / 10), place.bottom)

fun onlyPortrait(c: Context, pkg: String) = runCatching {
    c.packageManager.getActivityInfo(c.packageManager.getLaunchIntentForPackage(pkg)!!.component!!, 0).screenOrientation in listOf(
        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT,
    )
}.getOrDefault(false)

/**
 * Another app in the place of the strip. Android lets no app draw a foreign one inside itself, so it is opened as a
 * free window exactly over the strip, above the row of favourites.
 */
object Beside {
    /** The app now covering the strip. */
    val open = MutableStateFlow<String?>(null)

    /** The app about to do so, while the strip makes room. */
    val wanted = MutableStateFlow<String?>(null)
    private var openedAt = 0L

    /** Where each app was put first: Android leaves a running app there whatever it is told later. */
    private val places = HashMap<String, Rect>()
    private val opened = ArrayList<String>()

    /** Whether [pkg] was opened beside the map since this app started. */
    fun used(pkg: String) = pkg in opened

    /** Whether this box opens free windows at all; a switch in its developer options, read by the system at start-up. */
    fun allowed(c: Context) = c.packageManager.hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT) ||
        runCatching { Settings.Global.getInt(c.contentResolver, "enable_freeform_support", 0) != 0 }.getOrDefault(false)

    fun show(a: Activity, pkg: String, place: Rect) {
        val first = pkg !in opened
        if (first) opened += pkg
        // By its place in the row, not by the order of opening: windows from before a restart still stand where they were
        val bounds = apart(place, Car.config.value.favourites.indexOf(pkg).coerceAtLeast(0))
        val intent = a.packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) {
            Toast.makeText(a, "ไม่พบแอปนี้ในเครื่อง", Toast.LENGTH_LONG).show()
            return back(a)
        }
        wanted.value = null
        if (float(a, pkg, intent, place, bounds, first)) open.value = pkg else back(a)
    }

    /** The app on screen beside the strip; see [NavPage]. */
    val nav = MutableStateFlow<String?>(null)

    /** Opens [pkg] in the place of the map, with the strip still beside it. */
    fun showNav(a: Activity, pkg: String, place: Rect) {
        val intent = a.packageManager.getLaunchIntentForPackage(pkg) ?: return
        dismissed.value = false
        val first = pkg !in opened
        if (first) opened += pkg
        // By its place in the list, for the same reason as above; one from outside the list comes last
        val n = besideApps(a).let { all -> all.indexOfFirst { it.first == pkg }.takeIf { it >= 0 } ?: all.size }
        val bounds = apart(place, n).let { if (onlyPortrait(a, pkg)) upright(it) else it }
        if (float(a, pkg, intent, place, bounds, first)) nav.value = pkg
    }

    private fun float(a: Activity, pkg: String, intent: Intent, place: Rect, bounds: Rect, first: Boolean): Boolean {
        // Otherwise the first touch on the map would raise it above the app
        a.window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        openedAt = SystemClock.elapsedRealtime()
        val options = ActivityOptions.makeBasic().setLaunchBounds(bounds).toBundle()
        options.putInt("android.activity.windowingMode", 5) // WINDOWING_MODE_FREEFORM
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // One that already fills the screen would float at a place of Android's choosing: it gets a window of its own
        if (first) intent.addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        if (places.getOrPut(pkg) { place }.width() != place.width()) {
            places[pkg] = place
            Toast.makeText(a, "ถ้าขนาดไม่พอดี กดกากบาทปิดแอป แล้วเปิดใหม่", Toast.LENGTH_LONG).show()
        }
        return runCatching { a.startActivity(intent, options) }.onFailure {
            a.window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            Toast.makeText(a, "เปิดแอปไม่ได้", Toast.LENGTH_LONG).show()
        }.isSuccess
    }

    /**
     * The strip again. The app keeps running behind it, ready to come back. It is not told that the user left: a map
     * that is guiding would shrink itself into a small floating picture, and keep that size when it is called back. Some do so all
     * the same, until that is switched off for them: see [Launch.noShrinking].
     */
    fun back(a: Activity) {
        closed(a)
        a.getSystemService(ActivityManager::class.java).moveTaskToFront(a.taskId, ActivityManager.MOVE_TASK_NO_USER_ACTION)
    }

    /** To be told by every screen with a strip: being on top again means that the app is gone. */
    @JvmStatic
    fun onTop(a: Activity, top: Boolean) {
        if (!top) return
        // Never out of sight and still on top again: the user closed the window, and wants it to stay closed
        if (nav.value != null && open.value == null && !unseen) dismissed.value = true
        unseen = false
        closed(a)
    }

    /** Whether the user closed the app beside the strip; until they ask for it again. */
    val dismissed = MutableStateFlow(false)
    private var unseen = false

    /** Another screen covered the whole of this app, so the window did not go by the user's hand. */
    fun covered() {
        unseen = true
    }

    /** A page was asked for by name, which may bring the window back. */
    fun asked(a: Activity) {
        closed(a)
        dismissed.value = false
    }

    private fun closed(a: Activity) {
        a.window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        open.value = null
        wanted.value = null
        nav.value = null
    }

    /** The page with the strip is left for another one of this app, which the window beside the strip would cover. */
    fun leave(a: Activity) = if (nav.value != null && !a.isFinishing) back(a) else closed(a)

    /** The strip's screen went out of sight. Right after opening an app that means it took the whole screen. */
    fun hidden(c: Context) {
        if (open.value != null && SystemClock.elapsedRealtime() - openedAt < 4000) {
            Toast.makeText(c, "กล่องเปิดแอปนี้ในช่องซ้ายไม่ได้ เลยเปิดเต็มจอแทน", Toast.LENGTH_LONG).show()
        }
        open.value = null
    }
}

/** The favourites under the strip: a tap opens one in the strip's place, the car or a second tap brings the strip back. With the strip in sight the car puts the row away. */
@Composable
fun Dock(place: () -> Rect?, away: () -> Unit, change: (String) -> Unit, refused: (String) -> Unit, modifier: Modifier) {
    val c = LocalContext.current
    val a = remember(c) { c.activity() }
    val favourites = Car.config.collectAsState().value.favourites
    val open by Beside.open.collectAsState()
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { Beside.hidden(c) }

    // The system bars always stand beside a free window: the strip makes room for them first, then it is measured
    val now = place()
    val wanted by Beside.wanted.collectAsState()
    LaunchedEffect(wanted, now) {
        val pkg = wanted ?: return@LaunchedEffect
        delay(150)
        if (a != null && now != null) Beside.show(a, pkg, now)
    }

    fun tap(pkg: String) {
        if (a == null || now == null) return
        if (open == pkg) return Beside.back(a)
        if (!Beside.allowed(c)) return refused(pkg)
        if (open != null) return Beside.show(a, pkg, now)
        Beside.wanted.value = pkg
    }
    Row(modifier.glass.padding(horizontal = 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        DockKey(open == null, { if (open != null && a != null) Beside.back(a) else away() }) { Icon(R.drawable.ic_car, 36, if (open == null) colors.onAccent else colors.ink, "หน้ารถ") }
        favourites.forEach { pkg ->
            androidx.compose.runtime.key(pkg) {
                val icon by produceState<ImageBitmap?>(null) {
                    value = withContext(Dispatchers.IO) { runCatching { c.packageManager.getApplicationIcon(pkg).toBitmap(120, 120).asImageBitmap() }.getOrNull() }
                }
                DockKey(open == pkg, { tap(pkg) }, { change(pkg) }) {
                    icon?.let { Image(it, appLabel(c, pkg), Modifier.size(46.dp)) }
                }
            }
        }
        if (favourites.size < MAX_FAVOURITES) DockKey(false, { Launch.page(c, Page.PICK, Slot.FAVOURITE) }) { Icon(R.drawable.ic_plus, 34, colors.sub, "เพิ่มแอปโปรด") }
        // Few favourites stay together on the left, where they will still be when more join them
        repeat(MAX_FAVOURITES - 1 - favourites.size) { Spacer(Modifier.size(84.dp, 58.dp)) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DockKey(on: Boolean, tap: () -> Unit, hold: (() -> Unit)? = null, content: @Composable () -> Unit) = Box(
    Modifier.size(84.dp, 58.dp).clip(RoundedCornerShape(16.dp)).background(if (on) colors.accent else Color.Transparent).combinedClickable(onClick = tap, onLongClick = hold),
    Alignment.Center,
) { content() }

/** How to let the box open free windows; until then the app can only fill the screen. */
@Composable
fun FreeWindowsHelp(pkg: String, close: () -> Unit) {
    val c = LocalContext.current
    Sheet(
        "กล่องยังไม่เปิดให้ซ้อนแอป",
        listOf(
            Choice("1. เปิดตัวเลือกนักพัฒนา", R.drawable.ic_settings, false) {
                Launch.developer(c, "enable_freeform_support")
            },
            Choice("2. เปิด \"หน้าต่างรูปแบบอิสระ\"", null, false) {},
            Choice("3. ปิดแล้วเปิดกล่องใหม่", null, false) {},
            Choice("ตอนนี้เปิดเต็มจอไปก่อน", R.drawable.ic_layout_grid, false) { Launch.app(c, pkg) },
        ),
        close,
    )
}
