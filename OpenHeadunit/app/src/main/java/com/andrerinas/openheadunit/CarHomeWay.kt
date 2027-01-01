package com.andrerinas.openheadunit

import android.net.wifi.WifiManager
import android.os.PowerManager
import android.os.SystemClock
import android.widget.Toast
import app.carhome.Diary
import app.carhome.Launch
import app.carhome.Way
import app.carhome.WayState
import app.carhome.WayWatch
import app.carhome.Ways
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.app.AccPowerState
import com.andrerinas.openheadunit.connection.CommManager.ConnectionState
import com.andrerinas.openheadunit.connection.ConnectionStage
import com.andrerinas.openheadunit.connection.ConnectionStageTracker
import com.andrerinas.openheadunit.connection.wifi.direct.WifiBandCapability
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeStrategy
import com.andrerinas.openheadunit.utils.AppPermissions
import com.andrerinas.openheadunit.utils.HotspotManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Brings the phone in over the box's own hotspot when the driver chose so, and goes back to Wi-Fi Direct when that fails. */
object CarHomeWay {
    /** The hotspot is on air and its name went out to the phone. */
    @Volatile private var up = false
    @Volatile private var nameless = false

    /** What is known of the hotspot's channel. Android tells an ordinary app no more than whether the wish was taken. */
    var channel: String
        get() = Ways.hotspotChannel.value ?: "unknown"
        set(value) { Ways.hotspotChannel.value = value }
    private var pending = false
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun hotspot(up: Boolean, nameless: Boolean = false) {
        this.up = up
        this.nameless = nameless
    }

    fun pick(app: App, way: Way) {
        Ways.set(WayState(way))
        // A running drive is not cut off for it
        if (App.provide(app).commManager.isConnected) pending = true else apply(app)
    }

    private fun apply(app: App) {
        pending = false
        up = false
        nameless = false
        Ways.hotspotChannel.value = null
        val hotspot = Ways.now.value.way == Way.HOTSPOT
        App.provide(app).settings.run {
            nativeApStrategy = if (hotspot) NativeStrategy.HOTSPOT else NativeStrategy.WIFI_DIRECT
            useSystemHotspot = hotspot
            autoEnableHotspot = hotspot
            // 5 GHz or none: the picture does not get through on 2.4
            hotspotBand = if (hotspot) 1 else 0
        }
        if (hotspot) Launch.receiver?.listen(app, again = true) else io.launch {
            // Android gives the Wi-Fi back, which Wi-Fi Direct needs, only once the hotspot is gone
            if (HotspotManager.isApUp(app)) {
                HotspotManager.disableAndAwaitDown(app)
                val wifi = app.getSystemService(WifiManager::class.java)
                withTimeoutOrNull(15_000) { while (!wifi.isWifiEnabled) delay(250) } ?: Diary.add("Wi-Fi did not come back after the hotspot")
            }
            if (Ways.now.value.way == Way.DIRECT) withContext(Dispatchers.Main) { Launch.receiver?.listen(app, again = true) }
        }
    }

    fun watch(app: App) {
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            val comm = App.provide(app).commManager
            var watch = WayWatch()
            // Chosen during a drive that ended with the box's power: it still has to be done
            pending = (App.provide(app).settings.nativeApStrategy == NativeStrategy.HOTSPOT) != (Ways.now.value.way == Way.HOTSPOT)
            var was = Ways.now.value
            var allowed = AppPermissions.isWriteSettingsGranted(app)
            while (true) {
                delay(1000)
                val link = comm.connectionState.value
                val live = link is ConnectionState.TransportStarted
                if (live && Ways.session == null) begin(app)
                if (!comm.isConnected) {
                    if (Ways.session != null) {
                        Ways.note()
                        Ways.session = null
                    }
                    if (pending) apply(app)
                }
                val now = Ways.now.value
                if (now !== was) watch = WayWatch()
                was = now
                if (now.way != Way.HOTSPOT || pending) continue
                // Given only now, so the tries so far were bound to fail
                if (!allowed && AppPermissions.isWriteSettingsGranted(app)) {
                    allowed = true
                    watch = WayWatch()
                }
                val stage = ConnectionStageTracker.stage.value
                val looking = AapService.instance != null && stage != null && !AccPowerState.isOff &&
                    app.getSystemService(PowerManager::class.java).isInteractive
                val trouble = watch.step(
                    SystemClock.elapsedRealtime(), looking, up, nameless,
                    stage != null && stage.rank >= ConnectionStage.SENDING_CREDENTIALS.rank, live, allowed,
                ) ?: continue
                Ways.set(WayState(Way.DIRECT, trouble))
                apply(app)
                Toast.makeText(app, "${trouble.why} กลับไปต่อแบบเดิมแล้ว", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun begin(app: App) {
        val hotspot = App.provide(app).settings.nativeApStrategy == NativeStrategy.HOTSPOT
        val mhz = WifiBandCapability.sessionFrequencyMhz()
        Ways.counter.take()
        Ways.session = (if (hotspot) Way.HOTSPOT else Way.DIRECT) to (if (hotspot) channel else if (mhz > 0) "$mhz MHz" else "unknown")
        Diary.add("session way=${Ways.session?.first} channel=${Ways.session?.second}")
    }
}
