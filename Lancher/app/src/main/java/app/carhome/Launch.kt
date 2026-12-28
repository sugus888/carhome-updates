package app.carhome

import android.content.Context
import android.content.Intent
import android.widget.Toast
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

    /** The receiver's own settings. */
    fun settings(c: Context)

    /** Permissions still missing for finding the phone. */
    fun missing(c: Context): List<String>

    /** Waits for the phone in the background until it comes. [again] also undoes an earlier stop by the user. */
    fun listen(c: Context, again: Boolean = false)
}

/** Everything that opens another app or screen. */
object Launch {
    /** Set when this app is also the Android Auto screen: shows the phone's own map, or answers false without a phone. */
    var openMap: ((Context) -> Boolean)? = null
    var receiver: PhoneReceiver? = null

    fun start(c: Context, intent: Intent, failed: String): Boolean = try {
        c.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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

    fun page(c: Context, page: Page, slot: Slot? = null) {
        if (page == Page.MAP && openMap?.invoke(c) == true) return
        start(c, Intent(c, HomeActivity::class.java).putExtra("page", page.name).putExtra("slot", slot?.name), "เปิดหน้าไม่ได้")
    }

    fun assistant(c: Context) {
        val voice = Intent(Intent.ACTION_VOICE_COMMAND).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { c.startActivity(voice) }.isFailure) start(c, Intent(Intent.ACTION_ASSIST), "ไม่พบผู้ช่วยเสียงในเครื่อง")
    }

    fun phone(c: Context) = start(c, Intent(Intent.ACTION_DIAL), "ไม่พบแอปโทรศัพท์")

    fun phoneLink(c: Context) {
        val pkg = Car.config.value.linkPkg
        if (pkg == null) page(c, Page.PICK, Slot.PHONE_LINK) else app(c, pkg)
    }
}
