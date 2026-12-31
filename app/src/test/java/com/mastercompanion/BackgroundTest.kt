package com.mastercompanion

import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.BatteryManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.mastercompanion.data.Prefs
import com.mastercompanion.data.Settings
import com.mastercompanion.data.battery.BatteryMonitor
import com.mastercompanion.data.battery.ChargeLimiter
import com.mastercompanion.data.battery.LimiterState
import com.mastercompanion.data.battery.PowerState
import com.mastercompanion.data.battery.RootShell
import com.mastercompanion.service.BootReceiver
import com.mastercompanion.service.CompanionService
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/** The real app and service: what may start by itself, what closing does, and that charging is never left paused. */
@RunWith(RobolectricTestRunner::class)
@Config(application = MasterCompanionApp::class)
class BackgroundTest {
    private val app: MasterCompanionApp = ApplicationProvider.getApplicationContext()
    private val prefs: Prefs
    private val monitor: BatteryMonitor

    init {
        // The same objects that the app hands to every service.
        val any = Robolectric.buildService(CompanionService::class.java).create()
        prefs = any.get().prefs
        monitor = any.get().monitor
        any.destroy()
    }

    private val controllers = mutableListOf<ServiceController<CompanionService>>()

    @Before fun setUp() = runBlocking {
        prefs.setBridgeEnabled(false) // No open ports in tests.
        set(background = true, boot = true)
    }

    @After fun tearDown() { controllers.forEach { runCatching { it.destroy() } } }

    private suspend fun set(background: Boolean, boot: Boolean) {
        prefs.setRunInBackground(background)
        prefs.setStartWithPhone(boot)
        prefs.settings.first { it?.runInBackground == background && it.startWithPhone == boot && !it.bridgeEnabled }
    }

    /** Settings and root live on other threads, the service on this one. */
    private fun until(what: String, check: () -> Boolean) {
        repeat(400) {
            shadowOf(Looper.getMainLooper()).idle()
            if (check()) return
            Thread.sleep(10)
        }
        throw AssertionError("Never happened: $what")
    }
    private fun settle() = repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
    private fun pass(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))

    private fun received(action: String): Intent? {
        while (shadowOf(app).nextStartedService != null) Unit
        BootReceiver().onReceive(app, Intent(action))
        settle()
        return shadowOf(app).nextStartedService
    }

    private fun service(action: String? = START): CompanionService {
        val c = Robolectric.buildService(CompanionService::class.java, CompanionService.intent(app, action.orEmpty()).setAction(action)).create().startCommand(0, 1)
        controllers += c
        return c.get()
    }
    private val Service.stopped get() = shadowOf(this).isStoppedBySelf
    private val working get() = monitor.backgroundEvery.value != null

    @Test fun `a restart starts it only if both switches allow it`() = runBlocking {
        assertNotNull(received(Intent.ACTION_BOOT_COMPLETED))
        assertNotNull(received("android.intent.action.QUICKBOOT_POWERON"))
        set(background = true, boot = false)
        assertNull(received(Intent.ACTION_BOOT_COMPLETED))
        // An update isn't a restart: what was running goes on.
        assertNotNull(received(Intent.ACTION_MY_PACKAGE_REPLACED))
        set(background = false, boot = true)
        assertNull(received(Intent.ACTION_BOOT_COMPLETED))
        assertNull(received(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertNull(received("something.else"))
    }

    @Test fun `with background on it stays`() {
        val s = service()
        until("work") { working }
        pass(3_600); settle()
        assertFalse(s.stopped)
        assertEquals(Service.START_STICKY, s.onStartCommand(null, 0, 2))
    }

    @Test fun `with background off it works on screen and stops afterwards`() = runBlocking {
        set(background = false, boot = true)
        monitor.visible.value = true
        val s = service()
        until("work") { working }
        assertEquals(Service.START_NOT_STICKY, s.onStartCommand(CompanionService.intent(app, START), 0, 2))
        pass(3_600); settle()
        assertFalse(s.stopped)

        // A short look at a login page doesn't end it.
        monitor.visible.value = false
        settle(); pass(5); monitor.visible.value = true
        settle(); pass(60); settle()
        assertFalse(s.stopped)
        assertTrue(working)

        monitor.visible.value = false
        settle(); pass(11)
        until("stop") { s.stopped }
        assertFalse(working)
    }

    @Test fun `when Android brings it back although background is off, it leaves again`() = runBlocking {
        set(background = false, boot = true)
        val s = service(action = null)
        settle(); pass(11)
        until("stop") { s.stopped }
    }

    @Test fun `the notification can turn background off for good`() {
        val s = service()
        until("work") { working }
        s.onStartCommand(CompanionService.intent(app, CompanionService.ACTION_BACKGROUND_OFF), 0, 2)
        until("setting") { prefs.settings.value?.runInBackground == false }
        settle(); pass(11)
        until("stop") { s.stopped }
        assertNull(received(Intent.ACTION_BOOT_COMPLETED))
    }

    @Test fun `closing stops it at once and changes no setting`() {
        monitor.visible.value = true
        val s = service()
        until("work") { working }
        val result = s.onStartCommand(CompanionService.intent(app, CompanionService.ACTION_CLOSE), 0, 2)
        until("stop") { s.stopped }
        assertEquals(Service.START_NOT_STICKY, result)
        assertFalse(working)
        assertTrue(prefs.settings.value!!.runInBackground && prefs.settings.value!!.startWithPhone)
        assertNotNull(received(Intent.ACTION_BOOT_COMPLETED))
        monitor.visible.value = false
    }

    @Test fun `it doesn't leave while charging is paused, and opening the app takes closing back`() = runBlocking {
        val s = service()
        until("work") { working }
        prefs.setChargingHeldByUs(true) // There is no root here, so it can't be undone.
        s.onStartCommand(CompanionService.intent(app, CompanionService.ACTION_CLOSE), 0, 2)
        val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))
        until("warning") { notifications.getNotification(3) != null }
        assertFalse(s.stopped)
        s.onStartCommand(CompanionService.intent(app, START), 0, 3)
        until("work again") { working }

        prefs.setChargingHeldByUs(false)
        s.onStartCommand(CompanionService.intent(app, CompanionService.ACTION_CLOSE), 0, 4)
        until("stop") { s.stopped }
        assertNull(notifications.getNotification(3))
    }

    @Test fun `the notification has both buttons, and stays away once dismissed`() {
        val s = service()
        val manager = app.getSystemService(NotificationManager::class.java)
        val shade = shadowOf(manager)
        until("notification") { shadowOf(s).lastForegroundNotification != null }
        assertEquals(listOf("Turn off background", "Close for now"), shadowOf(s).lastForegroundNotification.actions.map { it.title.toString() })
        s.onStartCommand(CompanionService.intent(app, CompanionService.ACTION_DISMISSED), 0, 2)
        manager.cancel(1)
        charge(41); monitor.refresh(); settle()
        assertNull(shade.getNotification(1))
        s.onStartCommand(CompanionService.intent(app, START), 0, 3)
        charge(42); monitor.refresh()
        until("notification again") { shade.getNotification(1) != null }
    }

    @Test fun `nothing reads the battery when nobody needs it`() = runBlocking {
        service()
        until("work") { working }
        assertEquals(300_000L, monitor.backgroundEvery.value)
        prefs.setChargeLimitEnabled(true)
        charge(60); monitor.refresh()
        until("charge limit") { monitor.backgroundEvery.value == 15_000L }
        controllers.single().destroy()
        assertNull(monitor.backgroundEvery.value)
        prefs.setChargeLimitEnabled(false)
    }

    private fun charge(level: Int, status: Int = BatteryManager.BATTERY_STATUS_CHARGING) = battery(app, level, status)

    private companion object { const val START = "com.mastercompanion.action.START" }
}

@Suppress("DEPRECATION")
private fun battery(context: android.content.Context, level: Int, status: Int) = context.sendStickyBroadcast(
    Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, level).putExtra(BatteryManager.EXTRA_SCALE, 100)
        .putExtra(BatteryManager.EXTRA_PLUGGED, BatteryManager.BATTERY_PLUGGED_AC).putExtra(BatteryManager.EXTRA_STATUS, status),
)

/** The charge limit against a pretend rooted phone. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ChargeReleaseTest {
    private val context: android.app.Application = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val switch = "/sys/devices/platform/huawei_charger/enable_charger"

    /** Understands the few commands the limiter uses. Charging really stops with the switch, unless told otherwise. */
    private inner class FakeRoot(vararg files: Pair<String, String>) : RootShell() {
        val files = mutableMapOf(*files)
        var works = true
        var stops = true
        override suspend fun run(command: String, timeoutMs: Long): String? {
            if (!works) return null
            for (part in command.split(";").map { it.trim() }) {
                Regex("echo (\\d+) > (\\S+)").matchEntire(part)?.destructured?.let { (value, path) ->
                    if (path !in files) return null
                    files[path] = value
                }
            }
            files[switch]?.let { if (stops) battery(context, 80, if (it == "1") BatteryManager.BATTERY_STATUS_CHARGING else BatteryManager.BATTERY_STATUS_NOT_CHARGING) }
            return when {
                command == "id" -> "uid=0(root)"
                command.startsWith("for f in") -> files.keys.joinToString("\n")
                command.startsWith("cat ") -> files[command.removePrefix("cat ")]
                else -> ""
            }
        }
    }

    private val limit = Settings(chargeLimitEnabled = true, chargeStop = 80, chargeResume = 75)
    private val prefs = Prefs(context, scope)
    private val monitor = BatteryMonitor(context, scope)

    @Before fun setUp() = runBlocking { prefs.setChargingHeldByUs(false); battery(context, 80, BatteryManager.BATTERY_STATUS_CHARGING) }
    @After fun tearDown() = scope.cancel()

    @Test fun `standing down switches charging back on`() = runBlocking {
        val root = FakeRoot(switch to "1")
        val limiter = ChargeLimiter(root, prefs, monitor)
        limiter.apply(limit, monitor.refresh())
        assertEquals(LimiterState.HOLDING, limiter.state.value)
        assertEquals("0", root.files[switch])
        assertTrue(limiter.standDown())
        assertEquals("1", root.files[switch])
        assertFalse(prefs.chargingHeldByUs())
        assertEquals(PowerState.CHARGING, monitor.refresh().state)
        assertEquals(LimiterState.OFF, limiter.state.value)
    }

    @Test fun `also after the process was replaced`() = runBlocking {
        val root = FakeRoot(switch to "0")
        prefs.setChargingHeldByUs(true)
        assertTrue(ChargeLimiter(root, prefs, monitor).standDown())
        assertEquals("1", root.files[switch])
    }

    @Test fun `also when stopped while still checking that charging stopped`() = runBlocking {
        val root = FakeRoot(switch to "1").apply { stops = false }
        val limiter = ChargeLimiter(root, prefs, monitor)
        val work = scope.launch { limiter.apply(limit, monitor.refresh()) }
        while (root.files[switch] != "0") delay(5)
        work.cancel()
        assertTrue(limiter.standDown())
        assertEquals("1", root.files[switch])
        assertFalse(prefs.chargingHeldByUs())
    }

    @Test fun `says so when it can't, and works once it can`() = runBlocking {
        val root = FakeRoot(switch to "0")
        prefs.setChargingHeldByUs(true)
        val limiter = ChargeLimiter(root, prefs, monitor)
        root.works = false
        assertFalse(limiter.standDown())
        assertTrue(prefs.chargingHeldByUs())
        root.works = true
        assertTrue(limiter.standDown())
        assertEquals("1", root.files[switch])
    }

    @Test fun `Pixel limits are lifted too`() = runBlocking {
        val dir = "/sys/devices/platform/google,charger"
        val root = FakeRoot("$dir/charge_stop_level" to "100", "$dir/charge_start_level" to "0")
        val limiter = ChargeLimiter(root, prefs, monitor)
        limiter.apply(limit, monitor.refresh())
        assertEquals("80", root.files["$dir/charge_stop_level"])
        assertTrue(limiter.standDown())
        assertEquals("100", root.files["$dir/charge_stop_level"])
        assertEquals("0", root.files["$dir/charge_start_level"])
    }

    @Test fun `without anything paused root isn't even asked`() = runBlocking {
        val root = FakeRoot().apply { works = false }
        assertTrue(ChargeLimiter(root, prefs, monitor).standDown())
    }
}
