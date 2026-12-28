package com.mastercompanion.data.calendar

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract.Instances
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber

data class CalendarEvent(val title: String, val startMs: Long, val endMs: Long, val allDay: Boolean, val location: String)

@Singleton
class CalendarRepository @Inject constructor(@ApplicationContext private val context: Context) {

    fun hasPermission() = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
        PackageManager.PERMISSION_GRANTED

    /** The current or next event within a day. Updates when the calendar changes, and every minute. */
    fun nextEvent(): Flow<CalendarEvent?> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { trySend(Unit) }
        }
        if (hasPermission()) context.contentResolver.registerContentObserver(Instances.CONTENT_URI, true, observer)
        launch { while (true) { trySend(Unit); delay(60_000) } }
        awaitClose { context.contentResolver.unregisterContentObserver(observer) }
    }.conflate().map { query() }.flowOn(Dispatchers.IO)

    private fun query(): CalendarEvent? {
        if (!hasPermission()) return null
        val now = System.currentTimeMillis()
        val uri = Instances.CONTENT_URI.buildUpon()
            .also { ContentUris.appendId(it, now); ContentUris.appendId(it, now + 24 * 3_600_000L) }.build()
        val columns = arrayOf(Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY, Instances.EVENT_LOCATION)
        return try {
            context.contentResolver.query(
                uri, columns, "${Instances.VISIBLE} = 1 AND ${Instances.SELF_ATTENDEE_STATUS} != 2", null, "${Instances.BEGIN} ASC",
            )?.use { c ->
                generateSequence { if (c.moveToNext()) c else null }.map {
                    val allDay = it.getInt(3) == 1
                    CalendarEvent(
                        title = it.getString(0)?.takeIf(String::isNotBlank) ?: "Untitled event",
                        startMs = it.getLong(1).let { ms -> if (allDay) utcDayToLocal(ms) else ms },
                        endMs = it.getLong(2).let { ms -> if (allDay) utcDayToLocal(ms) else ms },
                        allDay = allDay,
                        location = it.getString(4).orEmpty(),
                    )
                }.filter { it.endMs > now }.toList()
                    // A timed event is more useful on a clock than "all day" entries.
                    .sortedWith(compareBy({ it.allDay }, { it.startMs })).firstOrNull()
            }
        } catch (e: Exception) {
            Timber.w(e, "Calendar query failed")
            null
        }
    }

    /** All-day events are stored as midnight UTC, which is the wrong day in most time zones. */
    private fun utcDayToLocal(ms: Long): Long {
        val day: LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
        return day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
}
