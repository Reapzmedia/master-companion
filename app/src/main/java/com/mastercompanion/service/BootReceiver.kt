package com.mastercompanion.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.mastercompanion.MainActivity

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, QUICK_BOOT -> CompanionService.start(context)
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                CompanionService.start(context)
                if (Build.VERSION.SDK_INT < 29) context.startActivity(MainActivity.intent(context))
            }
        }
    }

    private companion object {
        const val QUICK_BOOT = "android.intent.action.QUICKBOOT_POWERON"
    }
}
