package app.carhome

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Sends the [Diary] to whoever mends this app, once the driver has switched it on. The key below is public by design: it
 * can only add to the inbox, never read from it. Nothing is sent while the phone's map is up, which needs the radio.
 */
object Report {
    private const val HOME = "https://ujerwylcrgrvzlpysvsw.supabase.co/rest/v1/rpc/add_diary"
    private const val KEY = "sb_publishable_rpuo9KofG5qpvqA-3fiFpg_K5MA6Shx"
    private const val EVERY_MS = 10 * 60_000L
    private const val RETRY_MS = 60_000L
    private const val FULL_MS = 60 * 60_000L

    /** Bytes in one part, and parts in one go. */
    private const val PART = 400_000
    private const val PARTS = 8

    /** What came of the last try, for the settings. */
    val state = MutableStateFlow("")
    private val busy = AtomicBoolean()
    @Volatile private var nextAt = 0L

    /** Safe to call often. [now] is the driver's own tap. */
    fun send(c: Context, link: LinkState?, now: Boolean = false) {
        val app = c.applicationContext
        if (!Car.config.value.report || !now && (link == LinkState.CONNECTED || link == LinkState.CONNECTING || SystemClock.elapsedRealtime() < nextAt)) return
        val net = app.getSystemService(ConnectivityManager::class.java).run { getNetworkCapabilities(activeNetwork) }
        // Not "validated": Android is slow to say so, and the box may leave this network within seconds to wait for the phone
        if (net?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) != true) {
            state.value = "รออินเทอร์เน็ต"
            return
        }
        if (!busy.compareAndSet(false, true)) return
        nextAt = SystemClock.elapsedRealtime() + EVERY_MS
        thread(name = "report") {
            try {
                if (sendParts(app)) state.value = "ส่งล่าสุด ${LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))}"
                else {
                    nextAt = SystemClock.elapsedRealtime() + FULL_MS
                    state.value = "ที่เก็บเต็ม จะลองใหม่"
                }
            } catch (e: Exception) {
                Log.w("CarHome", "report", e)
                nextAt = SystemClock.elapsedRealtime() + RETRY_MS
                state.value = "ส่งไม่สำเร็จ จะลองใหม่"
            } finally {
                busy.set(false)
            }
        }
    }

    private fun sendParts(c: Context): Boolean {
        val marks = c.getSharedPreferences("report", Context.MODE_PRIVATE)
        val box = marks.getString("box", null) ?: UUID.randomUUID().toString().also { marks.edit().putString("box", it).apply() }
        val names = names(c)
        repeat(PARTS) {
            val part = Diary.unsent(PART) ?: return true
            val text = scrub(part.text, names)
            if (text.isNotBlank() && !post(JSONObject().put("box", box).put("version", Updates.version(c)).put("body", text))) return false
            Diary.sent(part)
        }
        return true
    }

    private fun post(body: JSONObject): Boolean {
        val c = URL(HOME).openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("apikey", KEY)
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("User-Agent", "carhome")
            c.outputStream.use { it.write(body.toString().encodeToByteArray()) }
            // A part that is refused for what it holds would be refused for ever, and hold up all that follow
            if (c.responseCode == 400) {
                Log.w("CarHome", "report refused: ${c.errorStream?.bufferedReader()?.use { it.readText() }?.take(200)}")
                return true
            }
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            c.inputStream.bufferedReader().use { it.readText() }.trim() == "true"
        } finally {
            c.disconnect()
        }
    }

    /** Names that people give to things, which no pattern can find. */
    @SuppressLint("MissingPermission")
    private fun names(c: Context): List<String> {
        val bluetooth = runCatching {
            c.getSystemService(BluetoothManager::class.java).adapter.run { bondedDevices.map { it.name } + name }
        }.getOrDefault(emptyList())
        return bluetooth.filterNotNull() + Car.config.value.plate.number
    }
}

/** A piece of the diary: [end] is where the next one begins. */
class DiaryPart(val text: String, val old: Boolean, val end: Long)

/** Whole lines from [from] on, at most [most] bytes; null when there is nothing new. */
fun readLines(f: File, from: Long, most: Int): Pair<String, Long>? {
    if (!f.exists() || f.length() <= from) return null
    val bytes = RandomAccessFile(f, "r").use { r ->
        r.seek(from)
        ByteArray(minOf(most.toLong(), r.length() - from).toInt()).also { r.readFully(it) }
    }
    val whole = bytes.lastIndexOf('\n'.code.toByte()) + 1
    val n = if (whole > 0) whole else bytes.size
    return bytes.decodeToString(0, n) to from + n
}

private val Hidden = listOf(
    // The box loses power with the car, and leaves zeros where a line was being written; the inbox refuses those
    Regex("[\\x00-\\x08\\x0B-\\x1F]") to "",
    Regex("Location\\[[^\\n\\]]*]?") to "Location[-]",
    Regex("-?\\d{1,3}\\.\\d{3,}\\s*[,/ ]\\s*-?\\d{1,3}\\.\\d{3,}") to "<place>",
    Regex("(?i)\\b(lat|latitude|lon|lng|longitude)(\\s*[=:]\\s*)-?\\d+(\\.\\d+)?") to "$1$2-",
    Regex("(?i)\\b(psk|passphrase|password|passwd|wpa|pin|token|key)(\\s*[=:]\\s*)('[^'\\n]*'|\"[^\"\\n]*\"|[^\\s,)]+)") to "$1$2-",
    // A name may hold spaces, so it goes on to the next field
    Regex("(?i)\\b(ssid)(\\s*[=:]\\s*)('[^'\\n]*'|\"[^\"\\n]*\"|[^,)\\n]*)") to "$1$2-",
    Regex("(?i)\\b(passphrase for|the phone for|interface named)\\s+'[^'\\n]*'") to "$1 '-'",
    Regex("DIRECT-[^\\s,)'\"\\]]+") to "DIRECT-",
    Regex("(?i)\\b(?:[0-9a-fx*]{2}[:-]){5}[0-9a-f]{2}\\b") to "<mac>",
    // Local addresses of this kind are made from the address of the radio
    Regex("(?i)\\bfe80:[0-9a-f:]+(%\\w+)?") to "<ip6>",
    Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+") to "<mail>",
    Regex("(?i)\\b(radio|device|phone|name)(\\s*[=:]?\\s*)\\[[^\\]\\n]*]") to "$1$2[-]",
)

/** Takes out where the car was, who owns what, and the addresses of radios. */
fun scrub(text: String, names: List<String> = emptyList()): String {
    val named = names.filter { it.trim().length >= 3 }.sortedByDescending { it.length }.fold(text) { t, n -> t.replace(n, "<name>", ignoreCase = true) }
    return Hidden.fold(named) { t, (what, by) -> what.replace(t, by) }
}
