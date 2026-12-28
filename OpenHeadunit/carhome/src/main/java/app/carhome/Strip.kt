package app.carhome

import android.app.Activity
import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.core.view.updateLayoutParams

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
        Launch.openMap = openMap
        Launch.receiver = receiver
    }

    /** Width in pixels, in the same proportion to the screen height on every box. */
    @JvmStatic
    fun width(a: Activity): Int {
        val screen = a.windowManager.currentWindowMetrics.bounds
        val px = screen.height() / HEIGHT.toFloat()
        return (panelWidth(Car.config.value.panel, (screen.width() / px).toInt()) * px).toInt()
    }

    @JvmStatic
    fun attach(a: Activity, onWidth: (Int) -> Unit, onNight: (Boolean) -> Unit) {
        val screen = a.windowManager.currentWindowMetrics.bounds
        val px = screen.height() / HEIGHT.toFloat()
        val total = (screen.width() / px).toInt()
        val view: View = ComposeView(a).apply { setContent { CarTheme(PANEL_WIDTH) {
            val dark = colors.bg == Color.Black
            LaunchedEffect(dark) {
                night = dark
                onNight(dark)
            }
            var wide by remember { mutableIntStateOf(panelWidth(Car.config.value.panel, total)) }
            fun widen(units: Int) {
                wide = units
                updateLayoutParams { width = (units * px).toInt() }
            }
            Box(Modifier.fillMaxSize()) {
                Panel(Side.MAP)
                // The picture itself follows only when the finger lets go: the phone has to draw it anew
                Divider(wide, total, px, Modifier.align(Alignment.CenterEnd).size(26.dp, 220.dp), ::widen) { units ->
                    widen(units)
                    Car.edit { it.copy(panel = units) }
                    onWidth((units * px).toInt())
                }
            }
        } } }
        a.findViewById<FrameLayout>(android.R.id.content)
            .addView(view, FrameLayout.LayoutParams(width(a), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.START))
        DriveService.start(a)
    }
}
