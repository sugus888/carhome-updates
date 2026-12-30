package app.carhome

import android.app.Activity
import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView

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
    fun width(a: Activity): Int = units(a, STRIP_WIDE)

    private fun units(a: Activity, n: Int) = a.windowManager.currentWindowMetrics.bounds.height() * n / HEIGHT

    @JvmStatic
    fun attach(a: Activity, onNight: (Boolean) -> Unit) {
        val view: View = ComposeView(a).apply { setContent { CarTheme(PANEL_WIDTH + PANEL_FADE, back = false) {
            val dark = colors.bg == Color.Black
            LaunchedEffect(dark) {
                night = dark
                onNight(dark)
            }
            Panel(Side.MAP)
        } } }
        // Its picture fades out over the left edge of the phone's
        a.findViewById<FrameLayout>(android.R.id.content)
            .addView(view, FrameLayout.LayoutParams(units(a, STRIP_WIDE + STRIP_FADE), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.START))
        DriveService.start(a)
    }
}
