package app.carhome

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.GeolocationPermissions
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.doOnLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.delay

/**
 * Google Maps and YouTube as pages of this app. Android does not let an app draw another app inside itself,
 * so these are their websites. Each is loaded once and kept, so switching back is instant.
 */
class WebPages(private val activity: Activity) {
    private val views = mutableMapOf<Side, WebView>()
    private var fullScreen: View? = null
    /** Where the map page was opened, once it had to fall back to Waze. */
    private var wazeAt: Pair<Double, Double>? = null

    fun view(side: Side): WebView = views.getOrPut(side) { create(side) }

    @SuppressLint("SetJavaScriptEnabled")
    private fun create(side: Side) = WebView(activity).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.setGeolocationEnabled(true)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.url.scheme in listOf("http", "https")) return false
                // "Open in the app" links. Only a tap may leave this screen, never the page by itself
                if (request.hasGesture()) openApp(request.url)
                return true
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                // Google's page goes white in older WebViews: it writes "NaNz" as its zoom
                if (side == Side.MAP && "NaNz" in url) view.post { centreWaze(view) }
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                val host = Uri.parse(origin).host.orEmpty()
                callback.invoke(origin, side != Side.VIDEO && (host == "google.com" || host.endsWith(".google.com") || host == OWN_HOST || host == "embed.waze.com"), false)
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                leaveFullScreen()
                fullScreen = view
                (activity.window.decorView as FrameLayout).addView(view, FrameLayout.LayoutParams(-1, -1))
            }

            override fun onHideCustomView() = leaveFullScreen()
        }
        when (side) {
            Side.MAP -> doOnLayout { loadUrl(Car.drive.value.let { d -> trafficUrl(d.lat ?: return@let null, d.lon ?: return@let null) } ?: "https://www.google.com/maps?hl=th") }
            Side.VIDEO -> loadUrl("https://m.youtube.com/?hl=th")
            Side.TRAFFIC -> {}
        }
    }

    private fun openApp(url: Uri) {
        val intent = if (url.scheme == "intent") runCatching { Intent.parseUri(url.toString(), Intent.URI_INTENT_SCHEME) }.getOrNull() ?: return
        else Intent(Intent.ACTION_VIEW, url)
        // A web page must not be able to pick a private screen of some app
        intent.addCategory(Intent.CATEGORY_BROWSABLE).setComponent(null).selector = null
        Launch.start(activity, intent, "ไม่มีแอปสำหรับลิงก์นี้")
    }

    private fun leaveFullScreen() {
        val v = fullScreen ?: return
        fullScreen = null
        (v.parent as? ViewGroup)?.removeView(v)
    }

    /** Handles the Back button; false when there is nothing to go back to. */
    fun back(side: Side): Boolean {
        if (fullScreen != null) {
            views[Side.VIDEO]?.webChromeClient?.onHideCustomView()
            return true
        }
        val v = views[side]?.takeIf { it.canGoBack() } ?: return false
        v.goBack()
        return true
    }

    private fun centreWaze(view: WebView) {
        val here = Car.drive.value.let { (it.lat ?: return@let null) to (it.lon ?: return@let null) }
        wazeAt = here ?: (0.0 to 0.0)
        view.showTraffic(here?.first, here?.second)
    }

    /** Only the page on screen runs: a hidden video stops, a hidden map stops using data. */
    fun show(side: Side?) {
        if (side != Side.VIDEO) leaveFullScreen()
        views.forEach { (s, v) -> if (s == side) v.onResume() else v.onPause() }
        // Coming back to the map after a drive: start from where the car is now
        val old = wazeAt ?: return
        val now = Car.drive.value
        if (side == Side.MAP && now.lat != null && now.lon != null && metres(old.first, old.second, now.lat, now.lon) > TRAFFIC_MOVE_M) centreWaze(view(side))
    }

    fun close() = views.values.forEach { it.destroy() }
}

/** Google's own map page with live traffic on it. There is no free way to put the traffic on our own map. */
private fun trafficUrl(lat: Double, lon: Double, zoom: Int = 15) = "https://www.google.com/maps/@%.5f,%.5f,%dz/data=!5m1!1e1?hl=th".format(java.util.Locale.ROOT, lat, lon, zoom)

/** The origin of our own little page around Waze; a real one is needed for "where am I". */
private const val OWN_HOST = "carhome.invalid"

/** Waze's free live map, made for use inside other pages. It works in every WebView and refreshes its own traffic. */
private fun WebView.showTraffic(lat: Double?, lon: Double?) {
    val src = "https://embed.waze.com/iframe?zoom=15&lat=%.5f&lon=%.5f".format(java.util.Locale.ROOT, lat ?: 13.7563, lon ?: 100.5018)
    loadDataWithBaseURL("https://$OWN_HOST/", """<meta name="viewport" content="width=device-width"><iframe allow="geolocation" style="border:0;position:fixed;inset:0;width:100%;height:100%" src="$src"></iframe>""", "text/html", "utf-8", null)
}

private const val TRAFFIC_MOVE_M = 700.0

/** Live traffic around the car; moved on after some hundred metres, because the page does not follow by itself. */
@Composable
fun TrafficMap(web: WebPages, drive: Drive, modifier: Modifier) {
    val lat = drive.lat
    val lon = drive.lon
    Box(modifier.clip(RoundedCornerShape(24.dp)).background(colors.card), Alignment.Center) {
        if (lat == null || lon == null) return@Box T("รอตำแหน่ง GPS", 20, color = colors.sub)
        val here by rememberUpdatedState(lat to lon)
        LaunchedEffect(web) {
            var at: Pair<Double, Double>? = null
            while (true) {
                val (y, x) = here
                val old = at
                if (old == null || metres(old.first, old.second, y, x) > TRAFFIC_MOVE_M) {
                    web.view(Side.TRAFFIC).showTraffic(y, x)
                    at = here
                }
                delay(3000)
            }
        }
        AndroidView({ web.view(Side.TRAFFIC).also { (it.parent as? ViewGroup)?.removeView(it) } }, Modifier.fillMaxSize())
        DisposableEffect(Unit) {
            web.show(Side.TRAFFIC)
            onDispose { web.show(null) }
        }
    }
}

/** ASK: opened while the car was moving. PARKED: opened while it stood. PASSENGER: someone other than the driver watches. */
private enum class Watching { ASK, PARKED, PASSENGER }

/**
 * Whether the video has to wait for an answer. A video opened at a standstill gives way to the map once the car drives;
 * one opened on the move asks first, because jumping back at once looked as if the key did nothing.
 */
@Composable
private fun videoWaits(side: Side): Pair<Boolean, () -> Unit> {
    val c = LocalContext.current
    val moving = Car.drive.collectAsState().value.let { it.gps && it.speedKmh > 10 }
    val guard = Car.config.collectAsState().value.mapWhenMoving && side == Side.VIDEO
    val now by rememberUpdatedState(moving)
    var state by remember(side) { mutableStateOf(if (moving) Watching.ASK else Watching.PARKED) }
    var seen by remember { mutableStateOf(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { seen = false }
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        // Behind the phone's map this page lives on; coming back to it is a new choice
        if (!seen) state = if (now) Watching.ASK else Watching.PARKED
        seen = true
    }
    LaunchedEffect(moving, guard, seen) {
        if (!guard || !seen) return@LaunchedEffect
        if (moving && state == Watching.PARKED) Launch.page(c, Page.MAP)
        if (!moving && state == Watching.ASK) state = Watching.PARKED
    }
    return (guard && state == Watching.ASK) to { state = Watching.PASSENGER }
}

@Composable
private fun PassengerQuestion(modifier: Modifier, open: () -> Unit) = Column(
    modifier.background(colors.bg).padding(40.dp), Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    val c = LocalContext.current
    Icon(R.drawable.ic_youtube_solid, 90, Color(0xFFFF0000))
    T("รถกำลังวิ่งอยู่", 38, weight = 700)
    T("เปิด YouTube ให้ผู้โดยสารดูไหม", 26, color = colors.sub)
    Box(Modifier.fillMaxWidth().height(90.dp).tile(colors.accent, onClick = open), Alignment.Center) { T("เปิดให้ผู้โดยสาร", 27, color = colors.onAccent, weight = 600) }
    Box(Modifier.fillMaxWidth().height(90.dp).tile(colors.card) { Launch.page(c, Page.MAP) }, Alignment.Center) { T("กลับแผนที่", 27, weight = 600) }
}

/** The map or video with the control strip, both on one page of this app. */
@Composable
fun BesidePage(web: WebPages, side: Side) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val total = maxWidth.value.toInt()
    val wanted = Car.config.collectAsState().value.panel
    var dragged by remember { mutableStateOf<Int?>(null) }
    val wide = dragged ?: panelWidth(wanted, total)
    val px = LocalDensity.current.density
    val (waits, open) = videoWaits(side)
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.width(wide.dp).fillMaxHeight()) {
            CompositionLocalProvider(LocalDensity provides Density(px * minOf(1f, wide / PANEL_WIDTH.toFloat()), 1f)) { Panel(side) }
        }
        Divider(wide, total, px, Modifier.width(24.dp).fillMaxHeight().background(colors.bg), { dragged = it }) { w ->
            Car.edit { it.copy(panel = w) }
            dragged = null
        }
        if (waits) PassengerQuestion(Modifier.weight(1f).fillMaxHeight(), open)
        else androidx.compose.runtime.key(side) {
            AndroidView({ web.view(side).also { (it.parent as? ViewGroup)?.removeView(it) } }, Modifier.weight(1f).fillMaxHeight())
            DisposableEffect(Unit) {
                web.show(side)
                onDispose { web.show(null) }
            }
        }
    }
}
