package app.carhome

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.telephony.TelephonyManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

enum class BlueState { OFF, ON, CONNECTED }

/** Bars from 0 to 4 and the battery in percent; null where nobody has told, which is shown as such and never guessed. */
data class Signals(val blue: BlueState = BlueState.OFF, val phoneBars: Int? = null, val phoneBattery: Int? = null)

/** More bars for a position that is known better. */
fun gpsBars(fixed: Boolean, accuracyM: Float?): Int = when {
    !fixed -> 0
    accuracyM == null || accuracyM > 25 -> 1
    accuracyM > 12 -> 2
    accuracyM > 6 -> 3
    else -> 4
}

/** What a hands-free phone reports from 0 to 5, as bars or percent. */
fun fromFive(level: Int, full: Int): Int? = level.takeIf { it in 0..5 }?.let { (it * full + 2) / 5 }

/** Listens to what the box hears of the phone anyway; it asks the phone for nothing. */
@SuppressLint("MissingPermission") // without it everything here simply stays unknown
object SignalWatch {
    val now = MutableStateFlow(Signals())
    /** Told by Android Auto itself, more exact than the six steps of a hands-free link. But version 18.3 tells only when the phone goes into or out of power saving, so it soon is old. */
    val autoBattery = MutableStateFlow<Int?>(null)
    private var started = false

    // Of the hidden hands-free client: only a box that takes calls over Bluetooth sends these
    private const val AG_EVENT = "android.bluetooth.headsetclient.profile.action.AG_EVENT"
    private const val AG_SIGNAL = "android.bluetooth.headsetclient.extra.NETWORK_SIGNAL_STRENGTH"
    private const val AG_BATTERY = "android.bluetooth.headsetclient.extra.BATTERY_LEVEL"
    private const val DEVICE_BATTERY = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
    private const val DEVICE_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"
    /** Hands-free client and music receiver, the two ways a phone is with a box. */
    private val AsCar = listOf(16, 11)

    fun start(context: Context) {
        if (started) return
        started = true
        val c = context.applicationContext
        val adapter = c.getSystemService(BluetoothManager::class.java)?.adapter
        val filter = IntentFilter().apply {
            for (a in listOf(BluetoothAdapter.ACTION_STATE_CHANGED, BluetoothDevice.ACTION_ACL_CONNECTED, BluetoothDevice.ACTION_ACL_DISCONNECTED, AG_EVENT, DEVICE_BATTERY)) addAction(a)
        }
        val heard = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                runCatching { hear(i) }
            }
        }
        if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(heard, filter, Context.RECEIVER_EXPORTED) else c.registerReceiver(heard, filter)
        runCatching {
            val on = adapter?.isEnabled == true
            val with = on && AsCar.any { adapter?.getProfileConnectionState(it) == BluetoothProfile.STATE_CONNECTED }
            now.update { it.copy(blue = if (with) BlueState.CONNECTED else if (on) BlueState.ON else BlueState.OFF) }
        }
    }

    @Suppress("DEPRECATION")
    private fun hear(i: Intent) {
        if (i.action == BluetoothAdapter.ACTION_STATE_CHANGED) {
            when (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0)) {
                BluetoothAdapter.STATE_ON -> now.value = Signals(BlueState.ON)
                BluetoothAdapter.STATE_OFF -> now.value = Signals()
            }
            return
        }
        val device = i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
        // An OBD adapter or a remote control says nothing about the phone
        if (i.action != AG_EVENT && device?.bluetoothClass?.majorDeviceClass != BluetoothClass.Device.Major.PHONE) return
        when (i.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> now.update { it.copy(blue = BlueState.CONNECTED) }
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> now.value = Signals(BlueState.ON)
            AG_EVENT -> now.update {
                Signals(
                    BlueState.CONNECTED, fromFive(i.getIntExtra(AG_SIGNAL, -1), 4) ?: it.phoneBars,
                    fromFive(i.getIntExtra(AG_BATTERY, -1), 100) ?: it.phoneBattery,
                )
            }
            DEVICE_BATTERY -> i.getIntExtra(DEVICE_LEVEL, -1).takeIf { it in 0..100 }?.let { p -> now.update { it.copy(phoneBattery = p) } }
        }
    }

    /** The box's own mobile network, for a box with a SIM card in it. */
    fun boxBars(c: Context): Int? = runCatching {
        val t = c.getSystemService(TelephonyManager::class.java)
        if (t?.simState != TelephonyManager.SIM_STATE_READY) null else t.signalStrength?.level?.coerceIn(0, 4)
    }.getOrNull()
}

/** The lamp of the OBD adapter: green with the car answering, yellow on the way there, red without the adapter; null, a grey one, with no adapter chosen or on invented figures. */
fun obdLamp(chosen: Boolean, state: ObdState): Long? = when {
    !chosen -> null
    state == ObdState.LIVE -> 0xFF3CC46B
    state == ObdState.NO_CAR || state == ObdState.CONNECTING -> 0xFFFFB020
    state == ObdState.NO_ADAPTER -> 0xFFFF4A3D
    else -> null
}

/** The weather, GPS, mobile network, the phone's battery, the OBD adapter and Bluetooth, in one line. A tap leads to the phone's connection. */
@Composable
fun StatusLine(modifier: Modifier, ink: Color = colors.ink, faint: Color = colors.sub) {
    val c = LocalContext.current
    LaunchedEffect(Unit) { SignalWatch.start(c) }
    val drive by Car.drive.collectAsState()
    val s by SignalWatch.now.collectAsState()
    val auto by SignalWatch.autoBattery.collectAsState()
    LaunchedEffect(auto) { if (auto != null) { delay(600_000); SignalWatch.autoBattery.value = null } }
    val box by produceState<Int?>(null) { while (true) { value = SignalWatch.boxBars(c); delay(10_000) } }
    val linked = Launch.receiver?.state?.collectAsState()?.value == LinkState.CONNECTED
    val bars = s.phoneBars ?: box
    val battery = auto?.takeIf { linked } ?: s.phoneBattery
    val module by BlueModule.now.collectAsState()
    val adapter = Car.config.collectAsState().value.obd
    val obd by Obd.state.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(adapter, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            Obd.watch(c, adapter)
            try { awaitCancellation() } finally { Obd.unwatch() }
        }
    }
    val blue = if (module?.linked == true || linked) BlueState.CONNECTED else if (module != null) BlueState.ON else s.blue
    Row(modifier.height(28.dp), Arrangement.spacedBy(13.dp), Alignment.CenterVertically) {
        WeatherLine(ink)
        val gps = gpsBars(drive.gps, drive.accuracyM)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            T("GPS", 16, color = if (gps == 0) faint else ink, weight = 600)
            Bars(gps, if (gps == 0) faint else ink, faint)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(R.drawable.ic_device_mobile, 21, if (bars == null) faint else ink, "สัญญาณมือถือ")
            Bars(bars ?: 0, ink, faint)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            Battery(battery, ink, faint)
            T(battery?.let { "$it%" } ?: "–", 16, color = if (battery == null) faint else ink, weight = 600)
        }
        val lamp = obdLamp(Obd.isAdapter(adapter), obd)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            T("OBD", 16, color = if (lamp == null) faint else ink, weight = 600)
            Box(Modifier.size(9.dp).background(lamp?.let { Color(it) } ?: faint.copy(alpha = 0.5f), CircleShape))
        }
        Icon(
            R.drawable.ic_bluetooth, 22, when (blue) { BlueState.CONNECTED -> Color(0xFF3D8BFF); BlueState.ON -> ink; BlueState.OFF -> faint.copy(alpha = 0.5f) },
            when (blue) { BlueState.CONNECTED -> "บลูทูธต่ออยู่"; BlueState.ON -> "บลูทูธเปิด"; BlueState.OFF -> "บลูทูธปิด" },
        )
    }
}

@Composable
private fun Bars(n: Int, ink: Color, faint: Color) = Canvas(Modifier.size(22.dp, 17.dp)) {
    val w = size.width / 5.5f
    for (i in 0 until 4) {
        val h = size.height * (0.34f + 0.22f * i)
        drawRoundRect(if (i < n) ink else faint.copy(alpha = 0.4f), Offset(i * w * 1.5f, size.height - h), Size(w, h), CornerRadius(w / 3))
    }
}

@Composable
private fun Battery(percent: Int?, ink: Color, faint: Color) = Canvas(Modifier.size(29.dp, 15.dp)) {
    val line = 1.8f * density
    val color = if (percent == null) faint else ink
    val body = size.width - 3.5f * density
    drawRoundRect(color, Offset(line / 2, line / 2), Size(body - line, size.height - line), CornerRadius(3.5f * density), style = Stroke(line))
    drawRoundRect(color, Offset(body + 0.8f * density, size.height * 0.3f), Size(2.5f * density, size.height * 0.4f), CornerRadius(density))
    if (percent != null) {
        val room = body - line * 4
        drawRoundRect(if (percent <= 15) Color(0xFFFF4A3D) else if (percent <= 30) Color(0xFFFFB020) else Color(0xFF3CC46B), Offset(line * 2, line * 2), Size(room * percent.coerceIn(4, 100) / 100, size.height - line * 4), CornerRadius(1.5f * density))
    }
}
