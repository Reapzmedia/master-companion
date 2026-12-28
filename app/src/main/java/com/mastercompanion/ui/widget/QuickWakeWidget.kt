package com.mastercompanion.ui.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.mastercompanion.R
import com.mastercompanion.data.pc.PcRepository
import com.mastercompanion.data.pc.WakeState
import com.mastercompanion.di.AppScope
import com.mastercompanion.service.shortLabel
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@AndroidEntryPoint
class QuickWakeWidget : AppWidgetProvider() {
    @Inject lateinit var pc: PcRepository
    @Inject @AppScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != ACTION_WAKE) return
        val app = context.applicationContext
        val pending = goAsync()
        pc.startWake()
        scope.launch {
            // Receivers get about 10 seconds; the request itself is out long before that.
            withTimeoutOrNull(8_500) {
                launch { pc.wake.collect { render(app, shortLabel(it)) } }
                pc.wake.first { it !is WakeState.Idle && it !is WakeState.Waking }
            }
            pending.finish()
            withTimeoutOrNull(120_000) {
                val watcher = launch { pc.wake.collect { render(app, shortLabel(it)) } }
                pc.wake.first { it is WakeState.Idle }
                watcher.cancel()
            }
            render(app, shortLabel(WakeState.Idle))
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = render(context, shortLabel(pc.wake.value))

    private fun render(context: Context, label: String) {
        val views = RemoteViews(context.packageName, R.layout.widget_quick_wake).apply {
            setTextViewText(R.id.widget_label, label)
            setOnClickPendingIntent(
                R.id.widget_root,
                PendingIntent.getBroadcast(
                    context, 0, Intent(context, QuickWakeWidget::class.java).setAction(ACTION_WAKE),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }
        AppWidgetManager.getInstance(context).updateAppWidget(ComponentName(context, QuickWakeWidget::class.java), views)
    }

    private companion object {
        const val ACTION_WAKE = "com.mastercompanion.action.WIDGET_WAKE_PC"
    }
}
