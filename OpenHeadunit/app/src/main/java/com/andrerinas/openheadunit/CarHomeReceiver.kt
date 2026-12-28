package com.andrerinas.openheadunit

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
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
class CarHomeReceiver(app: App) : PhoneReceiver {
    override val state by lazy {
        combine(App.provide(app).commManager.connectionState, ConnectionStageTracker.stage) { link, stage ->
            when {
                link is ConnectionState.TransportStarted -> LinkState.CONNECTED
                link !is ConnectionState.Disconnected && link !is ConnectionState.Error -> LinkState.CONNECTING
                stage == null -> LinkState.OFF
                stage.rank >= ConnectionStage.PHONE_ANSWERED.rank -> LinkState.CONNECTING
                else -> LinkState.WAITING
            }
        }.stateIn(CoroutineScope(SupervisorJob() + Dispatchers.Main), SharingStarted.Eagerly, LinkState.OFF)
    }

    override fun missing(c: Context) = AppPermissions.missingNormalPermissions(c)

    override fun listen(c: Context, again: Boolean) {
        // The service arms itself when it starts, and needs no second start while it lives
        if (!again && AapService.instance != null) return
        ContextCompat.startForegroundService(c, Intent(c, AapService::class.java).apply { if (again) action = AapService.ACTION_START_WIRELESS })
    }
}
