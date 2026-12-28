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
    private const val WIDTH = 560
    private const val HEIGHT = 720

    /** Whether the strip is in its night colours, so the map can match it. Null until the strip has been shown. */
    @JvmStatic
    @Volatile
    var night: Boolean? = null
        private set

    @JvmStatic
    fun init(c: Context, receiver: PhoneReceiver, openMap: (Context) -> Unit) {
        Car.init(c)
        Launch.openMap = openMap
        Launch.receiver = receiver
    }

    /** Width in pixels, in the same proportion to the screen height on every box. */
    @JvmStatic
    fun width(a: Activity): Int {
        val screen = a.windowManager.currentWindowMetrics.bounds
        return minOf(screen.height() * WIDTH / HEIGHT, screen.width() * 9 / 20)
    }

    @JvmStatic
    fun attach(a: Activity, onNight: (Boolean) -> Unit) {
        val view: View = ComposeView(a).apply { setContent { CarTheme(WIDTH) {
            val dark = colors.bg == Color.Black
            LaunchedEffect(dark) {
                night = dark
                onNight(dark)
            }
            Panel(Side.MAP)
        } } }
        a.findViewById<FrameLayout>(android.R.id.content)
            .addView(view, FrameLayout.LayoutParams(width(a), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.START))
        DriveService.start(a)
    }
}
