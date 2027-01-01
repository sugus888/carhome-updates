package app.carhome

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import kotlin.math.sin

/**
 * What a gauge can show. [pid] is the number that the car's computer knows it by (SAE J1979, service 01), null for what this
 * app works out or measures itself. [per] divides the figures on the scale, as in "x1000". The [slow] ones change over minutes.
 */
enum class Reading(
    val title: String, val face: String, val unit: String, val pid: Int?, val min: Float, val max: Float, val warn: Float?,
    val slow: Boolean = false, val digits: Int = 0, val per: Int = 1, val bytes: Int = 1, val decode: (Int, Int) -> Float = { a, _ -> a.toFloat() },
) {
    MAP("แรงดันท่อไอดี", "MAP", "kPa", 0x0B, 0f, 300f, null),
    BOOST("บูสต์เทอร์โบ", "BOOST", "bar", null, -1f, 2f, 1.5f, digits = 2),
    WATER("ความร้อนน้ำ", "WATER\nTEMP", "°C", 0x05, 0f, 140f, 105f, slow = true, decode = { a, _ -> a - 40f }),
    INTAKE("อุณหภูมิไอดี", "INTAKE", "°C", 0x0F, 0f, 100f, 70f, slow = true, decode = { a, _ -> a - 40f }),
    RPM("รอบเครื่อง", "RPM\nx1000", "rpm", 0x0C, 0f, 8000f, 6000f, per = 1000, bytes = 2, decode = { a, b -> (a * 256 + b) / 4f }),
    THROTTLE("ลิ้นเร่ง", "THROTTLE", "%", 0x11, 0f, 100f, null, decode = { a, _ -> a / 2.55f }),
    VOLTS("ไฟแบตเตอรี่", "VOLTS", "V", 0x42, 0f, 16f, 15f, slow = true, digits = 1, bytes = 2, decode = { a, b -> (a * 256 + b) / 1000f }),
    SPEED("ความเร็วจากรถ", "SPEED", "km/h", 0x0D, 0f, 180f, 120f),
    LOAD("ภาระเครื่อง", "LOAD", "%", 0x04, 0f, 100f, null, decode = { a, _ -> a / 2.55f }),
    PEDAL("แป้นคันเร่ง", "PEDAL", "%", 0x49, 0f, 100f, null, decode = { a, _ -> a / 2.55f }),
    TIMING("องศาไฟจุดระเบิด", "TIMING", "°", 0x0E, -20f, 60f, null, digits = 1, decode = { a, _ -> a / 2f - 64 }),
    AIR("อากาศเข้าเครื่อง", "MAF", "g/s", 0x10, 0f, 160f, null, digits = 1, bytes = 2, decode = { a, b -> (a * 256 + b) / 100f }),
    OIL("ความร้อนน้ำมันเครื่อง", "OIL\nTEMP", "°C", 0x5C, 0f, 160f, 130f, slow = true, decode = { a, _ -> a - 40f }),
    FUEL("น้ำมันในถัง", "FUEL", "%", 0x2F, 0f, 100f, null, slow = true, decode = { a, _ -> a / 2.55f }),
    MIX("ส่วนผสมที่สั่ง (λ)", "LAMBDA", "λ", 0x44, 0.5f, 1.5f, null, digits = 2, bytes = 2, decode = { a, b -> (a * 256 + b) / 32768f }),
    TRIM_SHORT("ปรับน้ำมันระยะสั้น", "SHORT\nTRIM", "%", 0x06, -25f, 25f, null, digits = 1, decode = { a, _ -> a / 1.28f - 100 }),
    TRIM_LONG("ปรับน้ำมันระยะยาว", "LONG\nTRIM", "%", 0x07, -25f, 25f, null, slow = true, digits = 1, decode = { a, _ -> a / 1.28f - 100 }),
    BURN("อัตราใช้น้ำมัน", "FUEL\nRATE", "L/h", 0x5E, 0f, 40f, null, digits = 1, bytes = 2, decode = { a, b -> (a * 256 + b) / 20f }),
    OUTSIDE("อุณหภูมินอกรถ", "OUTSIDE", "°C", 0x46, 0f, 60f, null, slow = true, decode = { a, _ -> a - 40f }),
    GPS_SPEED("ความเร็ว GPS", "SPEED\nGPS", "km/h", null, 0f, 180f, 120f),
    PUSH("แรงเร่ง เบรก", "ACC\nDCC", "m/s²", null, -6f, 6f, null, digits = 1),
    HEIGHT("ความสูง", "ALTITUDE", "m", null, 0f, 1600f, null);

    /** Measured by this box, without the car's computer. */
    val own get() = this == GPS_SPEED || this == PUSH || this == HEIGHT

    /** The numbers to ask the car for. */
    val pids get() = if (this == BOOST) listOf(MAP) else if (own) emptyList() else listOf(this)
}

/** The air pressure at sea level, for a car that does not tell its own. */
private const val SEA_KPA = 101f
private const val PID_BARO = 0x33

/**
 * The data bytes of the answer to service 01 [pid], or null when the car did not give one. The adapter may put a line
 * like "SEARCHING..." before it, and more than one computer of the car may answer; the first counts.
 */
fun obdBytes(answer: String, pid: Int, bytes: Int): List<Int>? {
    val head = "41%02X".format(pid)
    return answer.split('\r', '\n').map { it.replace(" ", "").uppercase() }.firstNotNullOfOrNull { line ->
        // Whatever stands before is the echo of "SEARCHING...", which has no line end on some adapters
        val at = line.indexOf(head).takeIf { it >= 0 } ?: return@firstNotNullOfOrNull null
        val hex = line.substring(at + 4)
        if (hex.length < bytes * 2) null else runCatching { List(bytes) { hex.substring(it * 2, it * 2 + 2).toInt(16) } }.getOrNull()
    }
}

/** What [reading] is according to the [answer] of the adapter. */
fun decode(reading: Reading, answer: String): Float? =
    obdBytes(answer, reading.pid ?: return null, reading.bytes)?.let { reading.decode(it[0], it.getOrElse(1) { 0 }) }

/** The numbers that a car offers, from its answer to 0100, 0120 and so on: one bit each for the 32 after [from]. */
fun offered(answer: String, from: Int): Set<Int> {
    val b = obdBytes(answer, from, 4) ?: return emptySet()
    return (0 until 32).filter { b[it / 8] shr (7 - it % 8) and 1 == 1 }.map { from + it + 1 }.toSet()
}

/** What to ask in round [n]: the quick ones every time, of the slow ones a single one, in turn. */
fun askNow(wanted: List<Reading>, n: Int): List<Reading> {
    val (slow, quick) = wanted.partition { it.slow }
    return quick + if (slow.isEmpty()) emptyList() else listOf(slow[n % slow.size])
}

/** Talks to an ELM327 or one of its many copies, which all end an answer with ">". */
class Elm(private val from: InputStream, private val to: OutputStream) {
    class Silent : IOException("the adapter does not answer")

    fun ask(what: String, waitMs: Long = 1500): String {
        // Left over from a question that took too long
        while (from.available() > 0) from.read()
        to.write("$what\r".toByteArray())
        to.flush()
        val until = System.nanoTime() + waitMs * 1_000_000
        val got = StringBuilder()
        while (System.nanoTime() < until) {
            // Bluetooth sockets know no time limit, so never read before something is there
            if (from.available() == 0) { Thread.sleep(4); continue }
            val b = from.read()
            if (b < 0) throw Silent()
            if (b == '>'.code) return got.toString()
            if (b != 0) got.append(b.toChar())
        }
        throw Silent()
    }

    /** Sets the adapter up for short answers without echo; the car's own protocol is found by the adapter. */
    fun begin() {
        // A new adapter may still hold half a command
        runCatching { ask("ATZ", 3000) }
        for (it in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATSP0")) ask(it)
    }
}

enum class ObdState(val text: String) {
    OFF("แตะเพื่อต่อ OBD"), CONNECTING("กำลังต่อ OBD"), NO_ADAPTER("หา OBD ไม่เจอ กำลังลองใหม่"),
    NO_CAR("ต่อ OBD แล้ว รอรถสตาร์ต"), LIVE("OBD"), DEMO("สาธิต ไม่ใช่ค่าจริง"), GUESS("X mode")
}

/**
 * The car's own figures from an adapter in its diagnosis socket. They are read only while a page needs them, as the car's computer
 * has better things to do than to answer for nobody. For the status line the link stays up with a question now and then; see [watch].
 */
object Obd {
    const val DEMO = "demo"
    /** [Pretend]: worked out from the speed, without an adapter. */
    const val GUESS = "xmode"
    const val WIFI = "tcp:192.168.0.10:35000"
    private val Serial = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private const val STAY_MS = 15_000L
    /** Between two questions, and between two looks for a missing adapter, while only the status line wants to know. Looking over Bluetooth disturbs Wi-Fi. */
    private const val CALM_ASK_MS = 5_000L
    private const val CALM_LOOK_MS = 60_000L

    val state = MutableStateFlow(ObdState.OFF)
    val values = MutableStateFlow(emptyMap<Reading, Float>())
    /** The highest since the app started or since the driver cleared them. */
    val peaks = MutableStateFlow(emptyMap<Reading, Float>())
    /** What the car offers; null before it has told. */
    val offers = MutableStateFlow<Set<Int>?>(null)

    @Volatile private var wanted = emptyList<Reading>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var ending: Job? = null
    /** Status lines on screen, and the adapter they ask about. */
    private var watchers = 0
    private var watched: String? = null
    private var paged = false
    @Volatile private var calm = false
    private var link: String? = null
    @Volatile private var line: Closeable? = null

    /** Called from the main thread with what is on screen; [to] is null without an adapter. */
    fun need(c: Context, to: String?, readings: List<Reading>) {
        ending?.cancel()
        paged = true
        calm = false
        wanted = readings.flatMap { it.pids }.distinct()
        if (to == link && job?.isActive == true) return
        stop()
        // What a demonstration reached is nothing the car did
        if (to == DEMO || link == DEMO || to == GUESS || link == GUESS) forgetPeaks()
        link = to
        if (to != null) job = scope.launch { when (to) { DEMO -> demo(); GUESS -> guess(); else -> keep(c.applicationContext, to) } }
    }

    /** The page is gone, though perhaps only for a moment. */
    fun leave() {
        paged = false
        rest()
    }

    private fun rest() {
        ending?.cancel()
        ending = scope.launch(Dispatchers.Main) {
            delay(STAY_MS)
            if (watchers > 0 && isAdapter(watched) && watched == link) ease() else stop()
        }
    }

    private fun ease() {
        wanted = listOf(Reading.RPM)
        calm = true
    }

    fun isAdapter(to: String?) = to != null && to != DEMO && to != GUESS

    /** From the main thread, for a status line that comes on screen: keeps the link to the adapter [to] up, and says little over it. */
    fun watch(c: Context, to: String?) {
        watchers++
        watched = to
        if (paged) return
        ending?.cancel()
        if (!isAdapter(to)) return stop()
        ease()
        if (to == link && job?.isActive == true) return
        stop()
        link = to
        job = scope.launch { keep(c.applicationContext, to!!) }
    }

    fun unwatch() {
        watchers--
        if (watchers == 0 && !paged) rest()
    }

    /** Waits up to [ms], but no longer than until a page wants the figures. */
    private suspend fun calmDelay(ms: Long) {
        var left = ms
        while (calm && left > 0) { delay(200); left -= 200 }
    }

    private fun stop() {
        job?.cancel()
        job = null
        link = null
        // Reading blocks and does not notice a cancelled job; it does notice a closed line
        runCatching { line?.close() }
        line = null
        clear(ObdState.OFF)
        offers.value = null
    }

    private fun clear(now: ObdState) {
        state.value = now
        values.value = emptyMap()
    }

    fun forgetPeaks() { peaks.value = emptyMap() }

    private fun put(reading: Reading, v: Float) {
        values.update { it + (reading to v) }
        peaks.update { if (v > (it[reading] ?: Float.NEGATIVE_INFINITY)) it + (reading to v) else it }
    }

    private suspend fun CoroutineScope.keep(c: Context, to: String) {
        clear(ObdState.CONNECTING)
        var tries = 0
        while (isActive) {
            val opened = runCatching { open(c, to) }
            val (own, elm) = opened.getOrNull() ?: run {
                if (tries++ % 20 == 0) Diary.add("obd: no adapter, ${opened.exceptionOrNull()}")
                if (isActive) clear(ObdState.NO_ADAPTER)
                delay(4000)
                calmDelay(CALM_LOOK_MS)
                null
            } ?: continue
            tries = 0
            line = own
            try {
                elm.begin()
                Diary.add("obd: adapter ready")
                talk(elm)
            } catch (e: IOException) {
                if (isActive) {
                    Diary.add("obd: lost, $e")
                    clear(ObdState.CONNECTING)
                }
            } finally {
                runCatching { own.close() }
            }
            delay(1500)
        }
    }

    private suspend fun CoroutineScope.talk(elm: Elm) {
        var baro = SEA_KPA
        var n = 0
        while (isActive) {
            // The first question makes the adapter look for the car's protocol, which takes its time
            var some = offered(elm.ask("0100", 12_000), 0)
            if (some.isEmpty()) {
                if (isActive) clear(ObdState.NO_CAR)
                delay(3000)
                continue
            }
            for (from in listOf(0x20, 0x40)) if (from in some) some = some + offered(elm.ask("01%02X".format(from)), from)
            offers.value = some
            if (PID_BARO in some) obdBytes(elm.ask("01%02X".format(PID_BARO)), PID_BARO, 1)?.let { baro = it[0].toFloat() }
            Diary.add("obd: car offers ${some.sorted().joinToString(" ") { "%02X".format(it) }}")
            state.value = ObdState.LIVE

            var missed = 0
            while (isActive && missed < 3) {
                val round = askNow(wanted.filter { it.pid in some || it == Reading.VOLTS }, n++)
                if (round.isEmpty()) { delay(200); continue }
                var any = false
                for (r in round) {
                    // The adapter measures the battery by itself, for cars that do not tell
                    val v = if (r.pid in some) decode(r, elm.ask("01%02X".format(r.pid)))
                    else Regex("""\d+\.\d+""").find(elm.ask("ATRV"))?.value?.toFloatOrNull()
                    if (v == null || !isActive) continue
                    if (r.pid in some) any = true
                    put(r, v)
                    if (r == Reading.MAP) put(Reading.BOOST, (v - baro) / 100)
                }
                missed = if (any || round.none { it.pid in some }) 0 else missed + 1
                calmDelay(CALM_ASK_MS)
            }
        }
    }

    @SuppressLint("MissingPermission") // Asked for with the receiver's; without it this fails and is reported like a missing adapter
    private fun open(c: Context, to: String): Pair<Closeable, Elm> {
        if (to.startsWith("tcp:")) {
            val (host, port) = to.removePrefix("tcp:").split(":")
            val socket = Socket()
            // An adapter's own Wi-Fi has no internet, so Android would send this over the phone network
            val cm = c.getSystemService(ConnectivityManager::class.java)
            @Suppress("DEPRECATION")
            cm.allNetworks.firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }?.let { runCatching { it.bindSocket(socket) } }
            line = socket
            socket.connect(InetSocketAddress(host, port.toInt()), 4000)
            return socket to Elm(socket.getInputStream(), socket.getOutputStream())
        }
        val adapter = c.getSystemService(BluetoothManager::class.java)?.adapter ?: throw IOException("no bluetooth")
        val device = adapter.getRemoteDevice(to.removePrefix("bt:"))
        // Many copies announce their serial port wrongly or cannot pair again: the insecure way takes them all
        val socket = device.createInsecureRfcommSocketToServiceRecord(Serial)
        line = socket
        try { socket.connect() } catch (e: IOException) { socket.close(); throw e }
        return socket to Elm(socket.inputStream, socket.outputStream)
    }

    /** Names and addresses of what the box is paired with, the likely adapters first; null without the permission. */
    @SuppressLint("MissingPermission")
    fun paired(c: Context): List<Pair<String, String>>? = runCatching {
        c.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty()
            .map { (it.name ?: it.address) to it.address }.sortedBy { (name, _) -> !Regex("obd|elm|v-?link|vgate|viecar|car", RegexOption.IGNORE_CASE).containsMatchIn(name) }
    }.getOrNull()

    private suspend fun CoroutineScope.guess() {
        clear(ObdState.GUESS)
        val car = Pretend(Car.drive.value.trip.movingMs, WeatherSource.now.value?.tempC?.toFloat())
        var kmh = Car.drive.value.let { if (it.gps) it.speedKmh.toFloat() else 0f }
        car.settle(kmh)
        var last = System.nanoTime()
        while (isActive) {
            val drive = Car.drive.value
            // In a tunnel the car goes on as before
            if (drive.gps) kmh = drive.speedKmh.toFloat()
            val now = System.nanoTime()
            val all = car.step(kmh, if (drive.gps) drive.accel.toFloat() else 0f, ((now - last) / 1e9f).coerceIn(0.01f, 0.5f))
            last = now
            if (!isActive) return
            values.value = all
            peaks.update { old -> old + all.filter { (r, v) -> v > (old[r] ?: Float.NEGATIVE_INFINITY) } }
            delay(100)
        }
    }

    /** Moves every hand, to see the page without a car. */
    private suspend fun CoroutineScope.demo() {
        clear(ObdState.DEMO)
        var t = 0.0
        while (isActive) {
            val gas = ((sin(t) + sin(t * 2.3)) / 2).toFloat() // -1 to 1
            val push = (gas + 1) / 2
            for (r in Reading.entries) if (!r.own) {
                put(r, when (r) {
                    Reading.MAP -> 35 + push * 180
                    Reading.BOOST -> (35 + push * 180 - SEA_KPA) / 100
                    Reading.WATER -> 88 + gas * 3
                    Reading.INTAKE -> 45 + gas * 6
                    Reading.RPM -> 850 + push * 4800
                    Reading.VOLTS -> 13.9f + gas * 0.3f
                    Reading.OIL -> 98 + gas * 4
                    Reading.MIX -> 1 - push * 0.12f
                    Reading.TRIM_SHORT, Reading.TRIM_LONG -> gas * 5
                    Reading.OUTSIDE -> 33f
                    Reading.FUEL -> 62f
                    else -> r.min + (r.max - r.min) * (0.12f + push * 0.6f)
                })
            }
            t += 0.12
            delay(150)
        }
    }
}
