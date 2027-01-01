package app.carhome

import android.app.Activity
import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import kotlinx.coroutines.delay

/** Puts CarHome's control strip beside the Android Auto picture, on the same screen. */
object Strip {
    private const val HEIGHT = 720

    /** Whether the strip is in its night colours, so the map can match it. Null until the strip has been shown. */
    @JvmStatic
    @Volatile
    var night: Boolean? = null
        private set

    @JvmStatic
    fun init(c: Context, receiver: PhoneReceiver, openMap: (Context) -> Boolean) {
        Car.init(c)
        fun show(c: Context, home: Boolean): Boolean {
            // Already on that screen: only the layer on top changes, and the phone notices nothing
            val there = host?.get()?.let { it === c.activity() && !it.isFinishing } == true && receiver.state.value == LinkState.CONNECTED
            val was = Launch.onHome
            Launch.onHome = home
            return (there || openMap(c)).also { if (it) Launch.phoneClosed = false else Launch.onHome = was }
        }
        Launch.openMap = { show(it, home = false) }
        Launch.openHome = { Car.config.value.phoneOnHome && show(it, home = true) }
        Launch.receiver = receiver
    }

    private var host: java.lang.ref.WeakReference<Activity>? = null

    /** Width in pixels, in the same proportion to the screen height on every box. */
    @JvmStatic
    fun width(a: Activity): Int = units(a, STRIP_WIDE)

    private fun units(a: Activity, n: Int) = a.windowManager.currentWindowMetrics.bounds.height() * n / HEIGHT

    /** How many pixels at the right of its picture the phone has agreed to leave empty. */
    private var cut by mutableIntStateOf(0)
    private var asked = 0

    /** The phone draws in the new shape from now on. */
    @JvmStatic
    fun reshaped() {
        cut = asked
    }

    /** [onCut] asks the phone to leave that many pixels at the right of its picture empty; false while there is no session to ask. */
    @JvmStatic
    fun attach(a: Activity, onNight: (Boolean) -> Unit, onCut: (Int) -> Boolean) {
        host = java.lang.ref.WeakReference(a)
        val all = a.findViewById<FrameLayout>(android.R.id.content)
        val picture = all.getChildAt(0)
        val view: View = ComposeView(a).apply { setContent { CarTheme(PANEL_WIDTH + PANEL_FADE, back = false) {
            val dark = colors.bg == Color.Black
            LaunchedEffect(dark) {
                night = dark
                onNight(dark)
            }
            if (!home()) Panel(Side.MAP, Tab.AUTO)
        } } }
        // Its picture fades out over the left edge of the phone's
        all.addView(view, FrameLayout.LayoutParams(units(a, STRIP_WIDE + STRIP_FADE), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.START))
        all.addView(ComposeView(a).apply { setContent { FirstPage(a, picture, onCut) } }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        DriveService.start(a)
    }

    @Composable
    private fun home() = Launch.onHome && Car.config.collectAsState().value.phoneOnHome

    /**
     * The first page over the phone's picture, which is shown smaller as a whole, so that going back and forth needs no new
     * session and touches still land where they should. The place here is higher than wide, so the phone is asked to draw for
     * such a shape; until it has agreed, or if it never does, its wide picture stands at the foot of the place.
     */
    @Composable
    private fun FirstPage(a: Activity, picture: View, onCut: (Int) -> Boolean) = BoxWithConstraints(Modifier.fillMaxSize()) {
        val high = constraints.maxHeight.toFloat()
        val unit = minOf(high / HEIGHT, constraints.maxWidth / 1280f)
        val home = home()
        val linked = Launch.receiver?.state?.collectAsState()?.value == LinkState.CONNECTED
        val wide = constraints.maxWidth - width(a)
        val full = (high - PHONE_BOTTOM * unit) / high
        val spare = (wide - PHONE_WIDE * unit / full).toInt().coerceAtLeast(0)
        LaunchedEffect(home, linked, spare) {
            if (!linked) {
                // A new session begins with the whole picture
                asked = 0
                cut = 0
                return@LaunchedEffect
            }
            val want = if (home) spare else 0
            if (want == asked) return@LaunchedEffect
            asked = want
            // Back to the whole picture at once: nothing of it is hidden by that
            if (want == 0) cut = 0
            while (!onCut(want)) delay(500)
        }
        val zoom = if (cut == spare) full else minOf(full, PHONE_WIDE * unit / wide)
        val top = high * (full - zoom) / unit
        var first by remember { mutableStateOf(true) }
        LaunchedEffect(home, zoom, top) {
            picture.pivotX = 0f
            picture.pivotY = 0f
            val scale = if (home) zoom else 1f
            picture.animate().cancel()
            picture.animate().setDuration(if (first) 0 else 280).scaleX(scale).scaleY(scale)
                .translationX(if (home) -width(a) * zoom else 0f).translationY(if (home) top * unit else 0f)
            first = false
        }
        // This is the first page: no way leads back from it. An open menu comes before this
        BackHandler(home) {}
        // While the link is down our own map covers the phone's last picture, and nothing below may be touched
        if (home) CarTheme(1280, back = false) {
            if (!linked) Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) {})
            HomePage(null, 0, if (linked) top else null, { Launch.page(a, Page.PICK, it) }) { Launch.page(a, it) }
        }
    }
}
