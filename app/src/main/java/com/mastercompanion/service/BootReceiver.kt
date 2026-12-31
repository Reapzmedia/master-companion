package com.mastercompanion.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.mastercompanion.MainActivity
import com.mastercompanion.data.Prefs
import com.mastercompanion.data.battery.ChargeLimiter
import com.mastercompanion.di.AppScope
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Starts the service after a restart of the phone or an update, if the settings allow it. */
@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {
    @Inject lateinit var prefs: Prefs
    @Inject lateinit var limiter: ChargeLimiter
    @Inject @AppScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        val boot = intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == QUICK_BOOT
        if (!boot && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        scope.launch {
            try {
                val s = prefs.current()
                if (!s.runInBackground || (boot && !s.startWithPhone)) {
                    // An update can end the app while it pauses charging. Nobody else would switch it back on.
                    limiter.standDown()
                    return@launch
                }
                CompanionService.start(context)
                if (!boot && Build.VERSION.SDK_INT < 29) context.startActivity(MainActivity.intent(context))
            } finally {
                pending?.finish() // Null when a test calls onReceive itself.
            }
        }
    }

    private companion object {
        const val QUICK_BOOT = "android.intent.action.QUICKBOOT_POWERON"
    }
}
