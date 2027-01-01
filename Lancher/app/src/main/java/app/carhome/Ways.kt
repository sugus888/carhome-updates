package app.carhome

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow

/** Which Wi-Fi of the box the phone joins. */
enum class Way(val title: String, val about: String) {
    DIRECT("แบบเดิม", "Wi-Fi Direct กล่องยังต่อ Wi-Fi อื่นพร้อมกันได้"),
    HOTSPOT("ฮอตสปอต (แบบ autokit)", "มือถือต่อฮอตสปอตของกล่อง กล่องอาจต่อ Wi-Fi อื่นไม่ได้"),
}

/** Why the hotspot was given up. */
enum class WayTrouble(val why: String) {
    NOT_UP("กล่องเปิดฮอตสปอตไม่ได้"),
    NOT_ALLOWED("แอปยังไม่ได้สิทธิ์เปิดฮอตสปอต"),
    UNREADABLE("กล่องไม่บอกชื่อกับรหัสฮอตสปอต ต้องใส่เอง"),
    REFUSED("มือถือเข้าฮอตสปอตไม่ได้"),
}

/** Watches a hotspot that is to take the phone, and says when to go back to the old way. Times are in ms. */
class WayWatch {
    private var notUpSince = -1L
    private var joiningSince = -1L

    /** Once a phone has come this way, one that stays out has a reason of its own. */
    private var proven = false

    /** [looking] is false while the car or the screen is off: nothing is expected then. */
    fun step(now: Long, looking: Boolean, up: Boolean, unreadable: Boolean, joining: Boolean, connected: Boolean, allowed: Boolean): WayTrouble? {
        if (connected) proven = true
        if (connected || !looking) {
            notUpSince = -1
            joiningSince = -1
            return null
        }
        if (unreadable) return WayTrouble.UNREADABLE
        if (up) notUpSince = -1
        else {
            joiningSince = -1
            if (notUpSince < 0) notUpSince = now
            return if (now - notUpSince < NOT_UP_MS) null else if (allowed) WayTrouble.NOT_UP else WayTrouble.NOT_ALLOWED
        }
        if (joining && joiningSince < 0) joiningSince = now
        return if (joining && !proven && now - joiningSince >= REFUSED_MS) WayTrouble.REFUSED else null
    }

    companion object {
        /** The receiver asks twice, and each time may take twenty seconds to be told no. */
        const val NOT_UP_MS = 75_000L
        const val REFUSED_MS = 90_000L
    }
}

/** How the music fared on one way. */
data class Fared(val heardMs: Long = 0, val cuts: Int = 0, val silentMs: Long = 0, val longestMs: Long = 0) {
    operator fun plus(o: Fared) = Fared(heardMs + o.heardMs, cuts + o.cuts, silentMs + o.silentMs, maxOf(longestMs, o.longestMs))

    val text: String
        get() {
            val minutes = heardMs / 60_000
            if (minutes < 1) return "ยังไม่มีข้อมูลเพลง"
            val played = if (minutes < 60) "$minutes นาที" else "%.1f ชม.".format(minutes / 60.0)
            return if (cuts == 0) "ฟังเพลง $played ไม่ขาดเลย" else "ฟังเพลง $played ขาด $cuts ครั้ง นานสุด %.1f วินาที".format(longestMs / 1000.0)
        }
}

/**
 * Counts the silences in the music that nobody asked for. Fed by the mixer every 10 ms; only its own thread and the
 * minute's reading touch it, hence the lock.
 */
class CutCounter {
    private var fared = Fared()
    private var emptied = -1L
    private var silentSince = -1L

    /** [runs] counts how often the music in hand ran out, [sounds] is whether there is music in this block. */
    @Synchronized
    fun block(now: Long, sounds: Boolean, runs: Long) {
        if (emptied in 0 until runs) silentSince = now
        emptied = runs
        if (!sounds) return
        fared = fared.copy(heardMs = fared.heardMs + 10)
        if (silentSince < 0 || now <= silentSince) return
        val silent = now - silentSince
        silentSince = -1
        // Minutes of it are a pause of which the phone said nothing
        if (silent in HEARD_MS..MOST_MS) fared += Fared(0, 1, silent, silent)
    }

    /** The phone stopped the music or went to another song: this silence is meant. */
    @Synchronized
    fun meant() {
        silentSince = -1
    }

    /** Another sink counts from its own beginning. */
    @Synchronized
    fun fresh() {
        emptied = -1
        silentSince = -1
    }

    @Synchronized
    fun take() = fared.also { fared = Fared() }

    private companion object {
        const val HEARD_MS = 50L
        const val MOST_MS = 30_000L
    }
}

data class WayState(val way: Way = Way.DIRECT, val trouble: WayTrouble? = null)

/** The way the phone comes, and what came of each. */
object Ways {
    val now = MutableStateFlow(WayState())
    val fared = MutableStateFlow(emptyMap<Way, Fared>())
    val counter = CutCounter()

    /** What the box answered to the wish for 5 GHz; null until it did. */
    val hotspotChannel = MutableStateFlow<String?>(null)

    /** The way and the channel of the running session, in words for the diary. */
    @Volatile var session: Pair<Way, String>? = null
    private var prefs: SharedPreferences? = null

    fun init(c: Context) {
        val p = c.getSharedPreferences("ways", Context.MODE_PRIVATE)
        prefs = p
        now.value = WayState(
            Way.entries.firstOrNull { it.name == p.getString("way", null) } ?: Way.DIRECT,
            WayTrouble.entries.firstOrNull { it.name == p.getString("trouble", null) },
        )
        fared.value = Way.entries.associateWith { w ->
            Fared(p.getLong("${w}_heard", 0), p.getInt("${w}_cuts", 0), p.getLong("${w}_silent", 0), p.getLong("${w}_longest", 0))
        }
    }

    fun set(state: WayState) {
        now.value = state
        prefs?.edit()?.putString("way", state.way.name)?.putString("trouble", state.trouble?.name)?.apply()
        Diary.add("way set to ${state.way}" + (state.trouble?.let { ", hotspot given up: $it" } ?: ""))
    }

    /** Once a minute and at the end of a session: what the music did since the last time. */
    fun note() {
        val (way, channel) = session ?: return
        val new = counter.take()
        if (new.heardMs < 1000 && new.cuts == 0) return
        val all = (fared.value[way] ?: Fared()) + new
        fared.value += way to all
        prefs?.edit()?.putLong("${way}_heard", all.heardMs)?.putInt("${way}_cuts", all.cuts)
            ?.putLong("${way}_silent", all.silentMs)?.putLong("${way}_longest", all.longestMs)?.apply()
        Diary.add("way=$way channel=$channel music=${new.heardMs / 1000}s cuts=${new.cuts} silent=${new.silentMs}ms longest=${new.longestMs}ms total=${all.cuts} in ${all.heardMs / 60_000}min")
    }
}

/** Chooses how the phone comes to the box, with what the music did on either way next to it. */
@Composable
fun WayPage(back: () -> Unit) {
    val c = LocalContext.current
    val receiver = Launch.receiver
    val now by Ways.now.collectAsState()
    val fared by Ways.fared.collectAsState()
    val channel by Ways.hotspotChannel.collectAsState()
    var typing by remember { mutableStateOf(false) }
    BackHandler { if (typing) typing = false else back() }
    if (typing) return HotspotName { typing = false }
    fun pick(way: Way) {
        if (receiver == null) return
        receiver.way(c, way)
        val later = receiver.state.value == LinkState.CONNECTED
        Toast.makeText(c, if (later) "จะใช้เมื่อต่อมือถือครั้งหน้า" else "กำลังเปลี่ยนเป็น${way.title}", Toast.LENGTH_LONG).show()
        // The box lets an app switch its hotspot on only with this permission
        if (way == Way.HOTSPOT && !Settings.System.canWrite(c)) {
            Toast.makeText(c, "เปิดสวิตช์ให้แอปนี้ แล้วกดกลับ", Toast.LENGTH_LONG).show()
            Launch.start(c, Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.fromParts("package", c.packageName, null)), "กล่องนี้ไม่มีหน้าตั้งค่านี้")
        }
    }
    Column(Modifier.fillMaxSize().padding(20.dp), Arrangement.spacedBy(14.dp)) {
        Header("วิธีต่อมือถือ", back)
        Way.entries.forEach { way ->
            val on = now.way == way
            val ink = if (on) colors.onAccent else colors.ink
            Row(
                Modifier.fillMaxWidth().height(136.dp).tile(if (on) colors.accent else colors.card) { pick(way) }.padding(horizontal = 26.dp),
                Arrangement.spacedBy(20.dp), Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                    T(way.title, 27, color = ink, weight = 600)
                    T(way.about, 20, color = if (on) ink else colors.sub)
                    T((fared[way] ?: Fared()).text, 20, color = ink, weight = 500)
                }
                if (on) Icon(R.drawable.car_ic_check, 40, ink)
            }
        }
        now.trouble?.let { T("กลับมาใช้แบบเดิมแล้ว เพราะ${it.why}", 22, color = colors.danger, weight = 500, maxLines = 2) }
        if (now.way == Way.HOTSPOT) channel?.let {
            if ("5 GHz" in it) T("กล่องรับคำขอใช้คลื่น 5 GHz แล้ว", 20, color = colors.sub)
            else T("กล่องไม่ให้แอปเลือกคลื่น ตั้งเป็น 5 GHz เองได้ในหน้าตั้งค่าฮอตสปอตของกล่อง", 20, color = colors.danger, maxLines = 2)
        }
        T("ถ้าฮอตสปอตใช้ไม่ได้ แอปจะบอกเหตุผลและกลับไปแบบเดิมเอง ลองครั้งแรกตอนจอดรถ", 20, color = colors.sub, maxLines = 2)
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            @Composable fun key(text: String, onClick: () -> Unit) =
                Box(Modifier.weight(1f).height(76.dp).tile(colors.card, onClick = onClick), Alignment.Center) { T(text, 22, weight = 500) }
            key("ใส่ชื่อฮอตสปอตเอง") { typing = true }
            key("ตั้งค่าฮอตสปอตของกล่อง") {
                val page = Intent().setClassName("com.android.settings", "com.android.settings.TetherSettings")
                Launch.start(c, if (page.resolveActivity(c.packageManager) != null) page else Intent(Settings.ACTION_WIRELESS_SETTINGS), "กล่องนี้ไม่มีหน้าตั้งค่านี้")
            }
        }
    }
}

/** For a box that keeps the name and password of its hotspot to itself. */
@Composable
private fun HotspotName(back: () -> Unit) = Column(
    Modifier.fillMaxSize().background(colors.bg).clickable(enabled = false) {}.padding(20.dp), Arrangement.spacedBy(14.dp),
) {
    val c = LocalContext.current
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val whole = name.isNotBlank() && password.length in 8..63
    val none = name.isEmpty() && password.isEmpty()
    SheetTitle("ชื่อกับรหัสฮอตสปอตของกล่อง", back)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Field("ชื่อ ตามหน้าตั้งค่าของกล่อง", name, Modifier.weight(1f)) { name = it.take(32) }
        Field("รหัส 8 ตัวขึ้นไป", password, Modifier.weight(1f)) { password = it.take(63) }
    }
    Box(Modifier.fillMaxWidth().height(84.dp).tile(if (whole) colors.accent else colors.card) {
        if (!whole && !none) return@tile
        Launch.receiver?.hotspot(name, password)
        Toast.makeText(c, if (none) "ให้แอปอ่านจากกล่องเอง" else "บันทึกแล้ว เลือกฮอตสปอตอีกครั้งเพื่อลอง", Toast.LENGTH_LONG).show()
        back()
    }, Alignment.Center) {
        T(if (whole) "บันทึก" else if (none) "เว้นว่างไว้ ให้แอปอ่านเอง" else "ใส่ให้ครบทั้งสองช่อง", 26, color = if (whole) colors.onAccent else colors.sub, weight = 600)
    }
    T("เก็บไว้ในกล่องนี้เท่านั้น", 20, color = colors.sub)
}
