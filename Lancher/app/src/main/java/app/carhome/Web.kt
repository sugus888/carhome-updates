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
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Google Maps and YouTube as pages of this app. Android does not let an app draw another app inside itself,
 * so these are their websites. Each is loaded once and kept, so switching back is instant.
 */
class WebPages(private val activity: Activity) {
    private val views = mutableMapOf<Side, WebView>()
    private var fullScreen: View? = null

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
        }
        webChromeClient = object : WebChromeClient() {
            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                val host = Uri.parse(origin).host.orEmpty()
                callback.invoke(origin, side == Side.MAP && (host == "google.com" || host.endsWith(".google.com")), false)
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                leaveFullScreen()
                fullScreen = view
                (activity.window.decorView as FrameLayout).addView(view, FrameLayout.LayoutParams(-1, -1))
            }

            override fun onHideCustomView() = leaveFullScreen()
        }
        loadUrl(if (side == Side.MAP) "https://www.google.com/maps?hl=th" else "https://m.youtube.com/?hl=th")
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

    /** Only the page on screen runs: a hidden video stops, a hidden map stops using data. */
    fun show(side: Side?) {
        if (side != Side.VIDEO) leaveFullScreen()
        views.forEach { (s, v) -> if (s == side) v.onResume() else v.onPause() }
    }

    fun close() = views.values.forEach { it.destroy() }
}

/** The map or video with the control strip, both on one page of this app. */
@Composable
fun BesidePage(web: WebPages, side: Side) = Row(Modifier.fillMaxSize()) {
    Box(Modifier.width(560.dp).fillMaxHeight()) { Panel(side) }
    androidx.compose.runtime.key(side) {
        AndroidView({ web.view(side).also { (it.parent as? ViewGroup)?.removeView(it) } }, Modifier.weight(1f).fillMaxHeight())
        DisposableEffect(Unit) {
            web.show(side)
            onDispose { web.show(null) }
        }
    }
}
