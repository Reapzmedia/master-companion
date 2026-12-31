package com.mastercompanion

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.mastercompanion.data.battery.BatteryMonitor
import com.mastercompanion.server.Page
import com.mastercompanion.service.CompanionService
import com.mastercompanion.ui.AppRoot
import com.mastercompanion.ui.AppViewModel
import com.mastercompanion.ui.AppViewModel.Request
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    @Inject lateinit var monitor: BatteryMonitor
    private var page = Page.HOME

    private val scan = registerForActivityResult(ScanContract()) { it.contents?.let(vm::scanned) }
    private val askCalendar = registerForActivityResult(ActivityResultContracts.RequestPermission()) { vm.calendarAnswered(it) }
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent {
            val ready by vm.ready.collectAsState()
            if (ready) AppRoot(vm.state, vm, vm.messages, vm.pages, onPageShown = { page = it })
        }
        if (savedInstanceState == null) handle(intent)
        if (Build.VERSION.SDK_INT >= 33 && savedInstanceState == null &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    vm.requests.collect {
                        when (it) {
                            Request.SpotifyLogin -> vm.login(this@MainActivity)
                            Request.Calendar -> askCalendar.launch(Manifest.permission.READ_CALENDAR)
                            Request.ScanCode -> scan.launch(
                                ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false)
                                    .setOrientationLocked(false).setPrompt("Point at the code on the phone at home"),
                            )
                        }
                    }
                }
                // Stays on while docked. On battery the phone's own screen timeout applies.
                launch {
                    monitor.battery.map { it.plugged }.distinctUntilChanged().collect { plugged ->
                        if (plugged) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }
                launch {
                    vm.brightness.collect {
                        window.attributes = window.attributes.apply { screenBrightness = it ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        vm.onVisible(true)
        // Each time, because it may have stopped while the app was out of sight.
        CompanionService.start(this)
    }
    override fun onStop() { vm.onVisible(false); super.onStop() }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        val uri = intent?.data ?: return
        if (intent.action == Intent.ACTION_VIEW && uri.scheme == "mastercompanion") vm.loginReturned(uri)
        setIntent(Intent(this, MainActivity::class.java)) // A login code works once; don't replay it.
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        // EMUI brings the bars back after dialogs, so hide them on every focus.
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    /** On the clock and music pages the volume keys control Spotify, wherever it plays. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val up = keyCode == KeyEvent.KEYCODE_VOLUME_UP
        if ((up || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) && (page == Page.MUSIC || page == Page.HOME) && vm.volumeKey(up)) return true
        return super.onKeyDown(keyCode, event)
    }

    companion object {
        fun intent(context: Context): Intent = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}
