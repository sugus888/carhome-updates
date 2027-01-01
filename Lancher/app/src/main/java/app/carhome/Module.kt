package app.carhome

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The box's own Bluetooth module, on a serial line beside Android's Bluetooth. Phones pair with this one, and the
 * receiver that came with the box uses the very same.
 */
data class ModuleState(
    /** The name a phone shows for the box. */
    val name: String? = null,
    val linked: Boolean = false,
    val phone: String? = null,
    /** Another app was heard asking the module, and takes some of its answers away. */
    val shared: Boolean = false,
)

object BlueModule {
    /** The receiver that came with the box. */
    const val RIVAL = "com.suding.speedplay"

    /** Null on a box without such a module. */
    val now = MutableStateFlow<ModuleState?>(null)
}

/** The other Wi-Fi network the box is on, when it is one that cuts into the music: the box has one radio for both. */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
fun rivalWifi(c: Context): String? = runCatching {
    val w = c.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo ?: return null
    if (w.networkId == -1 || w.frequency !in 2400..2500) return null
    w.ssid.orEmpty().trim('"').takeIf { it.isNotEmpty() && it != "<unknown ssid>" } ?: "เครือข่ายอื่น"
}.getOrNull()
