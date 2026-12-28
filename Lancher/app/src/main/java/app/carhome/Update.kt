package app.carhome

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** What tools/publish.py writes to latest.json beside the app. */
data class Release(val version: Long, val size: Long, val sha256: String)

fun parseRelease(json: String): Release? {
    fun number(key: String) = Regex("\"$key\"\\s*:\\s*(\\d+)").find(json)?.groupValues?.get(1)?.toLongOrNull()
    val sum = Regex("\"sha256\"\\s*:\\s*\"([0-9a-f]{64})\"").find(json)?.groupValues?.get(1)
    return Release(number("version") ?: return null, number("size")?.takeIf { it > 0 } ?: return null, sum ?: return null)
}

sealed interface UpdateState {
    data object None : UpdateState
    data object Checking : UpdateState
    /** Found, but this network costs money, so it waits for Wi-Fi or a tap. */
    data class Found(val release: Release) : UpdateState
    data class Loading(val percent: Int) : UpdateState
    data class Ready(val release: Release) : UpdateState
    data class Failed(val why: String) : UpdateState
}

/**
 * Fetches new versions of this app from GitHub. Android only installs one that is signed with the same key as this
 * one, and asks the user first.
 */
object Updates {
    private const val HOME = "https://github.com/sugus888/carhome-updates/releases/latest/download/"
    private const val EVERY_MS = 6 * 3_600_000L
    private const val INSTALLED = "app.carhome.INSTALLED"

    val state = MutableStateFlow<UpdateState>(UpdateState.None)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var checkedAt = 0L
    private var listening = false

    fun version(c: Context) = c.packageManager.getPackageInfo(c.packageName, 0).longVersionCode

    private fun file(c: Context) = File(c.cacheDir, "update.apk")

    /** Another address for trying this out, in test builds only. */
    private fun home(c: Context) = File(c.filesDir, "update_home").takeIf { c.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 && it.exists() }
        ?.readText()?.trim() ?: HOME

    private fun network(c: Context, wanted: Int) = c.getSystemService(ConnectivityManager::class.java)
        .run { getNetworkCapabilities(activeNetwork)?.hasCapability(wanted) == true }

    /** Looks for a new version, at most every few hours unless [now], and fetches it when the network is free of charge or [now]. */
    fun check(c: Context, now: Boolean = false) {
        val app = c.applicationContext
        val busy = state.value.let { it is UpdateState.Checking || it is UpdateState.Loading }
        if (busy || !now && (state.value is UpdateState.Ready || checkedAt != 0L && SystemClock.elapsedRealtime() - checkedAt < EVERY_MS)) return
        if (!network(app, NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
            if (now) state.value = UpdateState.Failed("ยังไม่มีอินเทอร์เน็ต")
            return
        }
        val before = state.value
        state.value = UpdateState.Checking
        scope.launch {
            try {
                val release = withContext(Dispatchers.IO) { parseRelease(open(home(app) + "latest.json").run { inputStream.use { it.readBytes().decodeToString() } }) }
                    ?: throw IOException("latest.json")
                checkedAt = SystemClock.elapsedRealtime()
                when {
                    release.version <= version(app) -> {
                        file(app).delete()
                        state.value = UpdateState.None
                        if (now) Toast.makeText(app, "เป็นรุ่นล่าสุดแล้ว", Toast.LENGTH_LONG).show()
                    }
                    before is UpdateState.Found && now || network(app, NetworkCapabilities.NET_CAPABILITY_NOT_METERED) -> {
                        withContext(Dispatchers.IO) { fetch(app, release) }
                        state.value = UpdateState.Ready(release)
                    }
                    else -> {
                        checkedAt = 0 // so that it goes on as soon as there is Wi-Fi
                        state.value = UpdateState.Found(release)
                    }
                }
            } catch (e: IOException) {
                Log.w("CarHome", "update", e)
                state.value = if (now) UpdateState.Failed("โหลดอัปเดตไม่สำเร็จ") else UpdateState.None
            }
        }
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        if (responseCode != 200) throw IOException("HTTP $responseCode")
    }

    private fun sum(f: File) = MessageDigest.getInstance("SHA-256").also { d ->
        f.inputStream().use { s -> val b = ByteArray(65536); while (true) { val n = s.read(b); if (n < 0) break; d.update(b, 0, n) } }
    }.digest().joinToString("") { "%02x".format(it) }

    private fun fetch(c: Context, release: Release) {
        val done = file(c)
        if (done.length() == release.size && sum(done) == release.sha256) return
        done.delete()
        val part = File(c.cacheDir, "update.part")
        open(home(c) + "CarHome.apk").inputStream.use { from ->
            part.outputStream().use { to ->
                val b = ByteArray(65536)
                var got = 0L
                while (true) {
                    val n = from.read(b)
                    if (n < 0) break
                    got += n
                    if (got > release.size) throw IOException("too long")
                    to.write(b, 0, n)
                    state.value = UpdateState.Loading((got * 100 / release.size).toInt())
                }
            }
        }
        if (sum(part) != release.sha256) {
            part.delete()
            throw IOException("checksum")
        }
        if (!part.renameTo(done)) throw IOException("rename")
    }

    /** Hands the new version to Android, which asks before it installs. Only while the car stands still. */
    fun install(c: Context) {
        if (Car.drive.value.speedKmh > 0) return
        val app = c.applicationContext
        if (!app.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(app, "อนุญาตให้ Car Home ติดตั้งแอปก่อน แล้วแตะอีกครั้ง", Toast.LENGTH_LONG).show()
            Launch.start(c, Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")), "กล่องนี้ไม่มีหน้าตั้งค่านี้")
            return
        }
        listen(app)
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val installer = app.packageManager.packageInstaller
                    val wanted = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(app.packageName) }
                    val id = installer.createSession(wanted)
                    installer.openSession(id).use { s ->
                        s.openWrite("app", 0, file(app).length()).use { to ->
                            file(app).inputStream().use { it.copyTo(to) }
                            s.fsync(to)
                        }
                        // Android fills in the result, so the intent has to be changeable; it can only reach this app
                        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                        s.commit(PendingIntent.getBroadcast(app, id, Intent(INSTALLED).setPackage(app.packageName), flags).intentSender)
                    }
                }
            } catch (e: Exception) { // the box maker may have changed the installer
                Log.w("CarHome", "install", e)
                state.value = UpdateState.Failed("ติดตั้งไม่สำเร็จ")
            }
        }
    }

    private fun listen(app: Context) {
        if (listening) return
        listening = true
        val result = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (val status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        @Suppress("DEPRECATION") val ask = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                        Launch.start(c, ask, "เปิดหน้าติดตั้งไม่ได้")
                    }
                    PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> {}
                    else -> {
                        Log.w("CarHome", "install status $status ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                        state.value = UpdateState.Failed("ติดตั้งไม่สำเร็จ")
                    }
                }
            }
        }
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(result, IntentFilter(INSTALLED), Context.RECEIVER_NOT_EXPORTED)
        else app.registerReceiver(result, IntentFilter(INSTALLED))
    }
}

/** Keeps looking for a new version while the page is open, and offers it only while the car stands still. */
@Composable
fun UpdateChip(parked: Boolean, modifier: Modifier = Modifier) {
    val c = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                Updates.check(c)
                delay(60_000)
            }
        }
    }
    if (!parked) return
    val (text, tap) = when (val s = Updates.state.collectAsState().value) {
        is UpdateState.Found -> "มีรุ่นใหม่ แตะเพื่อโหลด ${s.release.size / 1_000_000} MB" to { Updates.check(c, now = true) }
        is UpdateState.Loading -> "กำลังโหลดรุ่นใหม่ ${s.percent}%" to {}
        is UpdateState.Ready -> "ติดตั้งรุ่นใหม่" to { Updates.install(c) }
        else -> return
    }
    Row(
        modifier.height(56.dp).tile(colors.accent, 28.dp, tap).padding(horizontal = 22.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Icon(R.drawable.ic_download, 26, colors.onAccent)
        T(text, 20, color = colors.onAccent, weight = 500)
    }
}
