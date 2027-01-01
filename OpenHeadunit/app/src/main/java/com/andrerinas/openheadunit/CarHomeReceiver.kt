package com.andrerinas.openheadunit

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import app.carhome.Check
import app.carhome.LinkState
import app.carhome.PhoneReceiver
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.CommManager.ConnectionState
import com.andrerinas.openheadunit.connection.ConnectionStage
import com.andrerinas.openheadunit.connection.ConnectionStageTracker
import com.andrerinas.openheadunit.utils.AppPermissions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** Lets CarHome's own screens wait for the phone, so nobody has to open the receiver's screen first. */
class CarHomeReceiver(private val owner: App) : PhoneReceiver {
    override val state by lazy {
        combine(App.provide(owner).commManager.connectionState, ConnectionStageTracker.stage) { link, stage ->
            when {
                link is ConnectionState.TransportStarted -> LinkState.CONNECTED
                link !is ConnectionState.Disconnected && link !is ConnectionState.Error -> LinkState.CONNECTING
                stage == null -> LinkState.OFF
                stage.rank >= ConnectionStage.PHONE_ANSWERED.rank -> LinkState.CONNECTING
                else -> LinkState.WAITING
            }
        }.stateIn(CoroutineScope(SupervisorJob() + Dispatchers.Main), SharingStarted.Eagerly, LinkState.OFF)
    }

    override val step by lazy {
        combine(App.provide(owner).commManager.connectionState, ConnectionStageTracker.stage, app.carhome.BlueModule.now) { link, stage, module ->
            if (link is ConnectionState.TransportStarted) "ต่อมือถือแล้ว" else when (stage) {
                null -> if (link is ConnectionState.Disconnected || link is ConnectionState.Error) "ยังไม่ได้เริ่มหามือถือ" else "กำลังเปิด Android Auto"
                ConnectionStage.PREPARING_NETWORK, ConnectionStage.CREATING_NETWORK -> "กำลังเปิด Wi-Fi ของกล่อง"
                ConnectionStage.ARMED, ConnectionStage.SEARCHING, ConnectionStage.WAITING_FOR_PHONE -> if (module?.linked == true) "มือถือต่อบลูทูธแล้ว รอมือถือเปิด Android Auto" else "รอมือถือทางบลูทูธ"
                ConnectionStage.WAKING_PHONE -> "กำลังเรียกมือถือทางบลูทูธ"
                ConnectionStage.PHONE_ANSWERED, ConnectionStage.SENDING_CREDENTIALS -> "เจอมือถือแล้ว กำลังส่ง Wi-Fi ให้"
                ConnectionStage.PHONE_JOINING -> "มือถือกำลังเข้า Wi-Fi ของกล่อง"
                ConnectionStage.USB_ATTACHED, ConnectionStage.USB_SWITCHING -> "กำลังต่อผ่านสาย USB"
                ConnectionStage.CONNECTING, ConnectionStage.SECURING, ConnectionStage.STARTING_PROJECTION -> "กำลังเปิด Android Auto"
            }
        }.stateIn(CoroutineScope(SupervisorJob() + Dispatchers.Main), SharingStarted.Eagerly, "กำลังเตรียมระบบ")
    }

    @android.annotation.SuppressLint("MissingPermission") // without it the lists simply stay empty
    override fun checks(c: Context): List<Check> {
        val bluetooth = c.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter
        val on = runCatching { bluetooth?.isEnabled }.getOrNull() == true
        val phones = runCatching {
            bluetooth?.bondedDevices.orEmpty().filter { it.bluetoothClass?.majorDeviceClass == android.bluetooth.BluetoothClass.Device.Major.PHONE }.map { it.name ?: "มือถือ" }
        }.getOrDefault(emptyList())
        val wifi = c.applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)?.isWifiEnabled == true
        val rival = app.carhome.rivalWifi(c)
        val network = if (rival == null) Check("Wi-Fi ของกล่อง", if (wifi) "เปิดอยู่" else "ปิดอยู่ แตะเพื่อเปิด", wifi, android.provider.Settings.ACTION_WIFI_SETTINGS)
        else Check("Wi-Fi ของกล่อง", "ต่อ $rival อยู่ เพลงจะกระตุก แตะเพื่อตัด", false, android.provider.Settings.ACTION_WIFI_SETTINGS)
        app.carhome.BlueModule.now.value?.let { m ->
            val details = android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
            return listOfNotNull(
                Check("บลูทูธในมือถือ", if (m.linked) "ต่อแล้ว" + (m.phone?.let { " $it" } ?: "") else "จับคู่กับชื่อ ${m.name ?: "ของกล่อง"}", m.linked, ""),
                network,
                if (m.shared) Check("แอปที่มากับกล่อง", "เปิดแย่งอยู่ แตะแล้วกด บังคับหยุด", false, details, app.carhome.BlueModule.RIVAL) else null,
            )
        }
        return listOf(
            Check("บลูทูธของกล่อง", if (on) "เปิดอยู่" else "ปิดอยู่ แตะเพื่อเปิด", on, android.provider.Settings.ACTION_BLUETOOTH_SETTINGS),
            Check("มือถือที่จับคู่ไว้", phones.joinToString().ifEmpty { "ยังไม่มี แตะเพื่อจับคู่" }, phones.isNotEmpty(), android.provider.Settings.ACTION_BLUETOOTH_SETTINGS),
            network,
        )
    }

    override fun key(code: Int): Boolean {
        val phone = App.provide(owner).commManager
        if (phone.connectionState.value !is ConnectionState.TransportStarted) return false
        if (code == android.view.KeyEvent.KEYCODE_MEDIA_NEXT || code == android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            app.carhome.MusicReserve.bank?.skip(android.os.SystemClock.elapsedRealtime())
        phone.sendKey(code, true, null, "carhome")
        phone.sendKey(code, false, null, "carhome")
        return true
    }

    override fun assistant(): Boolean {
        val phone = App.provide(owner).commManager
        if (phone.connectionState.value !is ConnectionState.TransportStarted) return false
        phone.sendToggleVoiceAssistant()
        return true
    }

    override fun settings(c: Context) =
        c.startActivity(Intent(c, com.andrerinas.openheadunit.main.SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    override fun missing(c: Context) = AppPermissions.missingNormalPermissions(c)

    override fun way(c: Context, way: app.carhome.Way) = CarHomeWay.pick(owner, way)

    override fun hotspot(name: String, password: String) = App.provide(owner).settings.let {
        it.hotspotSsid = name.trim()
        it.hotspotPassword = password
    }

    override fun listen(c: Context, again: Boolean) {
        // The service arms itself when it starts, and needs no second start while it lives
        if (!again && AapService.instance != null) return
        ContextCompat.startForegroundService(c, Intent(c, AapService::class.java).apply { if (again) action = AapService.ACTION_START_WIRELESS })
    }
}
