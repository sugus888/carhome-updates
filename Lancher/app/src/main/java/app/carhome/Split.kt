package app.carhome

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

/**
 * The strip as the left half of Android's own split screen, with an app of this box as the right one. Unlike the free
 * windows of [Beside] the two fill the screen together, without a title bar and without gaps, and a map that only knows
 * portrait fits its half. It is a screen of its own, because Android lets no home screen be split.
 */
class SplitActivity : ComponentActivity() {
    private var asked: String? = null
    private var whole = false
    private val check = Runnable(::look)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        whole = isInMultiWindowMode
        setContent {
            CarTheme(1, steady = true) {
                BackHandler { Launch.back(this) }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val px = LocalDensity.current.density
                    CompositionLocalProvider(LocalDensity provides Density(px * maxWidth.value / (PANEL_WIDTH + PANEL_FADE), 1f)) { Panel(Side.NAV) }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        fullScreen()
        DriveService.start(this)
        Launch.receiver?.listen(this)
        val pkg = navApp(this) ?: return Launch.back(this)
        if (asked != pkg || !isInMultiWindowMode) {
            asked = pkg
            // Only a screen that is already there can be split
            window.decorView.postDelayed({ beside(pkg) }, 250)
        }
    }

    private fun beside(pkg: String) {
        if (isFinishing) return
        val intent = packageManager.getLaunchIntentForPackage(pkg) ?: return
        openedAt = SystemClock.elapsedRealtime()
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
        runCatching { startActivity(intent) }.onFailure { Toast.makeText(this, "เปิดแอปไม่ได้", Toast.LENGTH_LONG).show() }
        window.decorView.removeCallbacks(check)
        window.decorView.postDelayed(check, 3000)
    }

    /** Whether the box did split its screen. One that cannot has put the app over the whole of it. */
    private fun look() {
        if (isInMultiWindowMode) {
            works(this, true)
            return
        }
        Diary.add("no split screen on this box")
        works(this, false)
        Launch.page(this, Page.NAV)
        finish()
    }

    override fun onMultiWindowModeChanged(split: Boolean, config: android.content.res.Configuration) {
        super.onMultiWindowModeChanged(split, config)
        // The app beside was closed, or dragged away
        if (whole && !split && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
            Launch.page(this, Page.HOME)
            finish()
        }
        whole = split
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        Launch.touchedAt = SystemClock.elapsedRealtime()
    }

    override fun onDestroy() {
        window.decorView.removeCallbacks(check)
        super.onDestroy()
    }

    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        if (focus) fullScreen()
    }

    companion object {
        /** Whether the split screen was opened for the map page on show; seeing that page again then means that it was closed. */
        var shown = false
        private var openedAt = 0L

        private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("split", Context.MODE_PRIVATE)

        private fun works(c: Context, yes: Boolean) = prefs(c).edit().putBoolean("fails", !yes).apply()

        /** Whether to try: Android opens a second app beside a first one only since 12L, and a box maker may have taken that out. */
        fun can(c: Context) = Build.VERSION.SDK_INT >= 32 && !prefs(c).getBoolean("fails", false)

        /** Android always opens its split screen in two halves. Where free windows are switched on they come first: there the app gets two thirds. */
        fun best(c: Context) = can(c) && !Beside.allowed(c)

        /** To be tried once more, after an update of the box or of this app. */
        fun again(c: Context) = prefs(c).edit().clear().apply()

        fun open(c: Context) = Launch.start(c, Intent(c, SplitActivity::class.java), "เปิดหน้าไม่ได้")
    }
}
