package com.mastercompanion.service

import android.app.ActivityManager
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
import android.widget.Toast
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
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
    /** Everything the service does. Stopped before charging is given back, so that nothing pauses it again. */
    private var work: Job? = null
    /** "Close for now" was pressed. Opening the app takes it back. */
    private val closing = MutableStateFlow(false)
    /** Android 13 and newer let people swipe the notification away. It stays away until they open the app. */
    private var dismissed = false
    private var shown: Pair<String, String>? = null
    private var lastStartId = 0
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
        startForeground(NOTIFICATION_ID, notification())
        registerReceiver(powerReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        })
        lifecycleScope.launch {
            val background = prefs.settings.filterNotNull().map { it.runInBackground }.distinctUntilChanged()
            combine(background, monitor.visible, closing) { b, v, c -> (b || v) to c }.distinctUntilChanged().collectLatest { (wanted, closed) ->
                if (wanted && !closed) {
                    if (work?.isActive != true) work = startWork()
                } else {
                    // The phone may fall asleep right now, and charging would stay paused until it wakes up.
                    val awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mastercompanion:closing")
                    awake.acquire(60_000)
                    try {
                        // Coming back from a login page or the camera shouldn't restart everything.
                        if (!closed) delay(GRACE_MS)
                        shutDown()
                    } finally {
                        if (awake.isHeld) awake.release()
                    }
                }
            }
        }
    }

    /** Leaves nothing behind: above all, charging must not stay paused without anyone to resume it. */
    private suspend fun shutDown() {
        work?.cancelAndJoin()
        work = null
        letGo()
        while (!limiter.standDown()) {
            show("Charging is still paused" to "Switching it back on before closing")
            alertChargingPaused()
            delay(60_000)
        }
        getSystemService(NotificationManager::class.java).cancel(PAUSED_ID)
        root.close()
        // Does nothing if the app was opened again in the meantime.
        stopSelfResult(lastStartId)
    }

    private fun letGo() {
        bridge.setEnabled(false)
        phoneSongs.setEnabled(false)
        monitor.backgroundEvery.value = null
        holdLocks(false)
    }

    private fun startWork() = lifecycleScope.launch {
        val settings = prefs.settings.filterNotNull()
        launch {
            // Only the charge limit has to act on a reading. The notification can wait for the next one.
            combine(settings, monitor.battery) { s, b -> if (s.chargeLimitEnabled && b.plugged) 15_000L else 300_000L }
                .distinctUntilChanged().collect { monitor.backgroundEvery.value = it }
        }
        launch(Dispatchers.Default) {
            combine(monitor.battery, settings) { b, s -> b to s }.conflate().collect { (b, s) ->
                limiter.apply(s, b)
                alertIfFull(b, s.chargeLimitEnabled, s.chargeStop)
            }
        }
        launch { combine(monitor.battery, limiter.state, ::notificationText).distinctUntilChanged().collect(::show) }
        launch(Dispatchers.IO) {
            prefs.ensureBridgeToken()
            settings.map { it.bridgeEnabled }.distinctUntilChanged().collect { bridge.setEnabled(it) }
        }
        launch {
            // Nobody sees the song while the screen is off.
            combine(settings.map { it.phoneSongs }, monitor.visible) { on, visible -> on && visible }.distinctUntilChanged().collect { phoneSongs.setEnabled(it) }
        }
        launch(Dispatchers.IO) {
            settings.map { s -> s.pairing.takeIf { s.wakeRole == WakeRole.HUB } }.distinctUntilChanged().collectLatest { pairing ->
                holdLocks(pairing != null)
                if (pairing != null) pc.runHub(pairing)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        lastStartId = startId
        when (intent?.action) {
            ACTION_CLOSE -> close()
            ACTION_BACKGROUND_OFF -> {
                lifecycleScope.launch { prefs.setRunInBackground(false) }
                Toast.makeText(this, R.string.background_off_done, Toast.LENGTH_LONG).show()
            }
            ACTION_DISMISSED -> dismissed = true
            // Null is Android bringing the service back by itself, which doesn't undo anything.
            null -> Unit
            else -> {
                closing.value = false
                dismissed = false
                startForeground(NOTIFICATION_ID, notification())
            }
        }
        // Android may only bring it back if it is meant to be there without the app.
        return if (closing.value || prefs.settings.value?.runInBackground == false) START_NOT_STICKY else START_STICKY
    }

    /** Until the app is opened or the phone restarts. The settings stay as they are. */
    private fun close() {
        closing.value = true
        getSystemService(ActivityManager::class.java).appTasks.forEach { it.finishAndRemoveTask() }
    }

    /** Swiped away in the list of recent apps. Some phones end the whole process next, so don't wait. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (prefs.settings.value?.runInBackground == false) closing.value = true
    }

    override fun onDestroy() {
        unregisterReceiver(powerReceiver)
        letGo()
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
        val s = prefs.current()
        if (!s.launchOnCharge || !s.runInBackground || closing.value) return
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

    private fun alertChargingPaused() = getSystemService(NotificationManager::class.java).notify(
        PAUSED_ID,
        NotificationCompat.Builder(this, MasterCompanionApp.CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Charging is still paused")
            .setContentText("Master Companion couldn't switch it back on and keeps trying. Restarting the phone also helps.")
            .setStyle(NotificationCompat.BigTextStyle())
            .setOnlyAlertOnce(true).setContentIntent(openApp()).build(),
    )

    private fun show(text: Pair<String, String>) {
        shown = text
        if (!dismissed) getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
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

    private fun notification(): Notification =
        NotificationCompat.Builder(this, MasterCompanionApp.CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(shown?.first ?: getString(R.string.app_name))
            .setContentText(shown?.second)
            .setContentIntent(openApp())
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .addAction(0, getString(R.string.background_off), command(ACTION_BACKGROUND_OFF))
            .addAction(0, getString(R.string.close_for_now), command(ACTION_CLOSE))
            .setDeleteIntent(command(ACTION_DISMISSED))
            .build()

    private fun command(action: String) = PendingIntent.getService(this, 0, intent(this, action), PendingIntent.FLAG_IMMUTABLE)

    private fun openApp() = PendingIntent.getActivity(
        this, 0, MainActivity.intent(this), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        private const val NOTIFICATION_ID = 1
        private const val ALERT_ID = 2
        private const val PAUSED_ID = 3
        private const val GRACE_MS = 10_000L

        const val ACTION_CLOSE = "com.mastercompanion.action.CLOSE"
        const val ACTION_BACKGROUND_OFF = "com.mastercompanion.action.BACKGROUND_OFF"
        const val ACTION_DISMISSED = "com.mastercompanion.action.DISMISSED"
        private const val ACTION_START = "com.mastercompanion.action.START"

        fun intent(context: Context, action: String): Intent = Intent(context, CompanionService::class.java).setAction(action)

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, intent(context, ACTION_START))
            } catch (e: IllegalStateException) {
                Timber.w(e, "Android refused to start the service from the background")
            }
        }
    }
}
