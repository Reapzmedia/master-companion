package com.mastercompanion

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import dagger.hilt.android.HiltAndroidApp
import timber.log.Timber

@HiltAndroidApp
class MasterCompanionApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) Timber.plant(Timber.DebugTree())
        getSystemService(NotificationManager::class.java).apply {
            listOf(
                "channel_battery_guard", "channel_command_bridge", "channel_audio_receiver",
                "channel_pc_ready", "remote_wake_gateway_channel",
            ).forEach(::deleteNotificationChannel) // Left over from 1.x.
            createNotificationChannel(
                NotificationChannel(CHANNEL_SERVICE, getString(R.string.channel_service), NotificationManager.IMPORTANCE_MIN)
                    .apply { setShowBadge(false) },
            )
            createNotificationChannel(
                NotificationChannel(CHANNEL_ALERTS, getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_HIGH),
            )
        }
    }

    companion object {
        const val CHANNEL_SERVICE = "companion"
        const val CHANNEL_ALERTS = "alerts"
    }
}
