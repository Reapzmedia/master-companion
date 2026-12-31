package com.mastercompanion.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as SystemSettings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.mastercompanion.MainActivity
import com.mastercompanion.MasterCompanionApp
import com.mastercompanion.R
import com.mastercompanion.data.Prefs
import com.mastercompanion.data.WakeRole
import com.mastercompanion.data.battery.Battery
import com.mastercompanion.data.battery.BatteryMonitor
import com.mastercompanion.data.battery.ChargeLimiter
import com.mastercompanion.data.battery.LimiterState
import com.mastercompanion.data.battery.PowerState
import com.mastercompanion.data.battery.RootShell
import com.mastercompanion.data.battery.RootState
import com.mastercompanion.data.pc.PcRepository
import com.mastercompanion.data.pc.pairing
import com.mastercompanion.server.Bridge
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber

/** The one background service: charge limit, macro-pad bridge, wake hub and launch-on-dock. */
@AndroidEntryPoint
class CompanionService : LifecycleService() {
    @Inject lateinit var prefs: Prefs
    @Inject lateinit var monitor: BatteryMonitor
    @Inject lateinit var limiter: ChargeLimiter
    @Inject lateinit var root: RootShell
    @Inject lateinit var bridge: Bridge
    @Inject lateinit var pc: PcRepository
    @Inject lateinit var phoneSongs: PhoneSongs

    private var alerted = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    // Android 8+ no longer delivers this broadcast to receivers declared in the manifest.
    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            monitor.refresh()
            if (intent.action == Intent.ACTION_POWER_CONNECTED) lifecycleScope.launch { launchOnDock() }
        }
    }

    override fun onCreate() {
        super.onCreate()
        startForeground(NOTIFICATION_ID, notification(null, null))
        registerReceiver(powerReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        })
        val settings = prefs.settings.filterNotNull()
        lifecycleScope.launch(Dispatchers.Default) {
            combine(monitor.battery, settings) { b, s -> b to s }.conflate().collect { (b, s) ->
                limiter.apply(s, b)
                alertIfFull(b, s.chargeLimitEnabled, s.chargeStop)
            }
        }
        lifecycleScope.launch {
            combine(monitor.battery, limiter.state, ::notificationText).distinctUntilChanged().collect { text ->
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text.first, text.second))
            }
        }
        lifecycleScope.launch(Dispatchers.IO) {
            prefs.ensureBridgeToken()
            settings.map { it.bridgeEnabled }.distinctUntilChanged().collect { bridge.setEnabled(it) }
        }
        lifecycleScope.launch { settings.map { it.phoneSongs }.distinctUntilChanged().collect { phoneSongs.setEnabled(it) } }
        lifecycleScope.launch(Dispatchers.IO) {
            settings.map { s -> s.pairing.takeIf { s.wakeRole == WakeRole.HUB } }.distinctUntilChanged().collectLatest { pairing ->
                holdLocks(pairing != null)
                if (pairing != null) pc.runHub(pairing)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_STICKY
    }

    override fun onDestroy() {
        unregisterReceiver(powerReceiver)
        bridge.setEnabled(false)
        phoneSongs.setEnabled(false)
        holdLocks(false)
        super.onDestroy()
    }

    /** With the screen off, Android would otherwise suspend the CPU and Wi-Fi and miss wake requests. */
    @Synchronized
    private fun holdLocks(on: Boolean) {
        if (on && wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mastercompanion:hub").apply { acquire() }
            @Suppress("DEPRECATION")
            wifiLock = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "mastercompanion:hub").apply { acquire() }
        } else if (!on) {
            wakeLock?.takeIf { it.isHeld }?.release()
            wifiLock?.takeIf { it.isHeld }?.release()
            wakeLock = null
            wifiLock = null
        }
    }

    private suspend fun launchOnDock() {
        if (!prefs.current().launchOnCharge) return
        if (Build.VERSION.SDK_INT < 29 || SystemSettings.canDrawOverlays(this)) {
            startActivity(MainActivity.intent(this))
        } else if (root.state.value == RootState.GRANTED) {
            root.run("am start -n $packageName/${MainActivity::class.java.name}")
        } else {
            Timber.i("Android 10+ needs 'display over other apps' to open on the dock")
        }
    }

    /** Without root the app cannot stop charging, but it can say when to unplug. */
    private fun alertIfFull(b: Battery, enabled: Boolean, stop: Int) {
        val state = limiter.state.value
        val cannotStop = state == LimiterState.NEEDS_ROOT || state == LimiterState.UNSUPPORTED
        val due = enabled && cannotStop && b.state == PowerState.CHARGING && (b.level ?: 0) >= stop
        if (due && !alerted) {
            alerted = true
            getSystemService(NotificationManager::class.java).notify(
                ALERT_ID,
                NotificationCompat.Builder(this, MasterCompanionApp.CHANNEL_ALERTS)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle("Battery at ${b.level}%")
                    .setContentText("Unplug to stay under your $stop% limit.")
                    .setContentIntent(openApp()).setAutoCancel(true).build(),
            )
        } else if (!b.plugged) {
            if (alerted) getSystemService(NotificationManager::class.java).cancel(ALERT_ID)
            alerted = false
        }
    }

    private fun notificationText(b: Battery, limit: LimiterState): Pair<String, String> {
        val state = when {
            limit == LimiterState.HOLDING -> "Charging paused"
            b.state == PowerState.CHARGING -> "Charging"
            b.state == PowerState.FULL -> "Full"
            b.plugged -> "Plugged in"
            else -> "On battery"
        }
        return (b.level?.let { "$it% · $state" } ?: state) to "Master Companion is running"
    }

    private fun notification(title: String?, text: String?): Notification =
        NotificationCompat.Builder(this, MasterCompanionApp.CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title ?: getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(openApp())
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()

    private fun openApp() = PendingIntent.getActivity(
        this, 0, MainActivity.intent(this), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        private const val NOTIFICATION_ID = 1
        private const val ALERT_ID = 2

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, CompanionService::class.java))
            } catch (e: IllegalStateException) {
                Timber.w(e, "Android refused to start the service from the background")
            }
        }
    }
}
