package app.carhome

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.StateFlow

enum class LinkState { OFF, WAITING, CONNECTING, CONNECTED }

/** The Android Auto receiver, when this app has one. */
interface PhoneReceiver {
    val state: StateFlow<LinkState>

    /** What it is doing right now, in words. */
    val step: StateFlow<String>

    /** What a wireless connection needs, in the order it is used. */
    fun checks(c: Context): List<Check>

    /** Sends a media key to the phone. False when no phone takes it. */
    fun key(code: Int): Boolean

    /** Calls the phone's own assistant, or ends it. False without a phone. */
    fun assistant(): Boolean

    /** The receiver's own settings. */
    fun settings(c: Context)

    /** Permissions still missing for finding the phone. */
    fun missing(c: Context): List<String>

    /** Waits for the phone in the background until it comes. [again] also undoes an earlier stop by the user. */
    fun listen(c: Context, again: Boolean = false)

    /** Takes the phone this way from now on, or from the next connection while one is running. */
    fun way(c: Context, way: Way)

    /** Name and password of the box's hotspot by hand; empty to read them from the box. */
    fun hotspot(name: String, password: String)
}

/** Everything that opens another app or screen. */
object Launch {
    /** Set when this app is also the Android Auto screen: shows the phone's own map, or answers false without a phone. */
    var openMap: ((Context) -> Boolean)? = null
    var receiver: PhoneReceiver? = null

    /** The same for the first page with the phone's map in it, which is that very screen with another layer on top. */
    var openHome: ((Context) -> Boolean)? = null

    /** Which of the two the Android Auto screen shows, or is to show when a phone comes. */
    var onHome by mutableStateOf(true)

    /** The phone's picture was closed while the phone stayed: the first page must not fetch it back by itself. */
    @JvmStatic @Volatile var phoneClosed = false

    /** While true the page on screen comes back when the phone's map covers it; see [PetPage]. */
    @Volatile var signUp = false

    /** When the user last touched any screen of this app, in elapsed realtime. */
    @JvmStatic @Volatile var touchedAt = 0L

    /** Whether a video is on show, which means that somebody sits in the car. */
    @Volatile var watching = false

    /** Since when the car stands for which the sign came up by itself. */
    var petSince: Long? = null

    fun start(c: Context, intent: Intent, failed: String): Boolean = try {
        // See [Beside.back]
        if (Beside.nav.value != null) intent.addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        // From half of a split screen Android would open it in that half
        val from = if (c.activity() is SplitActivity) c.applicationContext else c
        from.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) { // missing app, or a settings screen the box maker removed
        Toast.makeText(c, failed, Toast.LENGTH_LONG).show()
        false
    }

    fun app(c: Context, pkg: String): Boolean {
        val intent = c.packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) {
            Toast.makeText(c, "ไม่พบแอปนี้ในเครื่อง", Toast.LENGTH_LONG).show()
            return false
        }
        // Android brings an app last used beside the map back in that small window, and lets nobody but the user grow it
        if (Beside.used(pkg)) Toast.makeText(c, "ถ้าขึ้นเป็นหน้าต่างเล็ก กด ▢ ที่ขอบบนของหน้าต่างเพื่อเต็มจอ", Toast.LENGTH_LONG).show()
        return start(c, intent, "เปิดแอปไม่ได้")
    }

    /** Whether the map page shows an app of this box, and it is still installed. */
    fun besideApp(c: Context) = Car.config.value.right == RightSide.APP && navApp(c) != null

    /** What the map page is without a phone. */
    fun mapPage(c: Context) = if (Car.config.value.right != RightSide.WEB && navApp(c) != null) Page.NAV else Page.MAP

    fun page(c: Context, page: Page, slot: Slot? = null) {
        val here = c.activity()
        if (page == Page.HOME && here !is HomeActivity && openHome?.invoke(c) == true) return
        if (page == Page.MAP) {
            if (besideApp(c)) return page(c, Page.NAV)
            if (openMap?.invoke(c) == true) return
            if (mapPage(c) == Page.NAV) return page(c, Page.NAV)
        }
        if (here is HomeActivity) return here.open(page, slot)
        start(c, Intent(c, HomeActivity::class.java).putExtra("page", page.name).putExtra("slot", slot?.name), "เปิดหน้าไม่ได้")
    }

    /** The map of this box itself, whether a phone is there or not. */
    fun boxMap(c: Context) = page(c, if (mapPage(c) == Page.NAV) Page.NAV else Page.BOX_MAP)

    /** The phone's Android Auto beside the strip; while there is no phone, the page that tells how far the link is. */
    fun auto(c: Context) {
        if (receiver?.state?.value == LinkState.CONNECTED && openMap?.invoke(c) == true) return
        // Undoes an earlier stop
        if (receiver?.state?.value == LinkState.OFF) receiver?.listen(c, again = true)
        page(c, Page.LINK)
    }

    /** To the page before, from any of this app's screens. */
    fun back(c: Context) {
        val here = c.activity()
        if (here is HomeActivity) here.goBack()
        else start(c, Intent(c, HomeActivity::class.java).putExtra("back", true), "เปิดหน้าไม่ได้")
    }

    /** The assistant of the phone while there is one, on the screen where it shows itself; otherwise the one in this box. */
    fun assistant(c: Context) {
        if (receiver?.state?.value == LinkState.CONNECTED) {
            if (c.activity() is HomeActivity) openMap?.invoke(c)
            if (receiver?.assistant() == true) return
        }
        val voice = Intent(Intent.ACTION_VOICE_COMMAND).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { c.startActivity(voice) }.isFailure) start(c, Intent(Intent.ACTION_ASSIST), "ในกล่องไม่มีผู้ช่วยเสียง ต่อมือถือก่อนเพื่อเรียกผู้ช่วยในมือถือ")
    }

    /** The developer options, at the row [key]; while they are locked, the page with the build number that unlocks them. */
    fun developer(c: Context, key: String) {
        val open = Settings.Global.getInt(c.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) != 0
        if (!open) Toast.makeText(c, "กดหมายเลขบิวด์ 7 ครั้ง แล้วกลับมากดปุ่มนี้อีกที", Toast.LENGTH_LONG).show()
        // Anew: settings left open elsewhere would only come back as they were
        val intent = Intent(if (open) Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS else Settings.ACTION_DEVICE_INFO_SETTINGS)
            .putExtra(":settings:fragment_args_key", if (open) key else "build_number").addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        start(c, intent, "กล่องนี้ไม่มีหน้าตั้งค่านี้")
    }

    /** Where the user can forbid [pkg] to shrink into a floating picture when its page is left; no app may do that for another. */
    fun noShrinking(c: Context, pkg: String) {
        Toast.makeText(c, "ปิดสวิตช์ แล้วกดกากบาทปิดแอปนั้นหนึ่งครั้ง", Toast.LENGTH_LONG).show()
        val intent = Intent("android.settings.PICTURE_IN_PICTURE_SETTINGS", Uri.fromParts("package", pkg, null))
        start(c, intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK), "กล่องนี้ไม่มีหน้าตั้งค่านี้")
    }

    fun phone(c: Context) = start(c, Intent(Intent.ACTION_DIAL), "ไม่พบแอปโทรศัพท์")

    fun phoneLink(c: Context) {
        val pkg = Car.config.value.linkPkg
        if (pkg == null) page(c, Page.PICK, Slot.PHONE_LINK) else app(c, pkg)
    }
}
