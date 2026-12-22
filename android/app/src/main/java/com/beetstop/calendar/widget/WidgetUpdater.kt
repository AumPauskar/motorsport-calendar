package com.beetstop.calendar.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.beetstop.calendar.R
import java.time.Instant

object WidgetUpdater {

    const val ACTION_REFRESH_WIDGETS = "com.beetstop.calendar.ACTION_REFRESH_WIDGETS"
    const val ACTION_BOUNDARY_UPDATE = "com.beetstop.calendar.ACTION_BOUNDARY_UPDATE"

    fun updateAll(context: Context) {
        val appCtx = context.applicationContext
        val manager = AppWidgetManager.getInstance(appCtx)

        val nextRaceIds = manager.getAppWidgetIds(ComponentName(appCtx, NextRaceWidgetProvider::class.java))
        if (nextRaceIds.isNotEmpty()) {
            val intent = Intent(appCtx, NextRaceWidgetProvider::class.java).apply {
                action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, nextRaceIds)
            }
            appCtx.sendBroadcast(intent)
        }

        val weekIds = manager.getAppWidgetIds(ComponentName(appCtx, WeekScheduleWidgetProvider::class.java))
        if (weekIds.isNotEmpty()) {
            manager.notifyAppWidgetViewDataChanged(weekIds, R.id.weekWidgetList)
            val intent = Intent(appCtx, WeekScheduleWidgetProvider::class.java).apply {
                action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, weekIds)
            }
            appCtx.sendBroadcast(intent)
        }
    }

    /**
     * Schedules an inexact wakeup around the next session start/end boundary so the widget
     * flips automatically between NEXT -> LIVE -> next event without extra permissions.
     */
    fun scheduleNextBoundaryAlarm(context: Context, appWidgetId: Int, triggerAt: Instant?) {
        if (triggerAt == null) return
        val now = Instant.now()
        if (!triggerAt.isAfter(now)) return

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, NextRaceWidgetProvider::class.java).apply {
            action = ACTION_BOUNDARY_UPDATE
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        }
        val pending = PendingIntent.getBroadcast(
            context,
            20_000 + appWidgetId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // Add a small 30s cushion so the transition instant has already passed when woken up.
        val triggerMs = triggerAt.toEpochMilli() + 30_000L
        runCatching {
            alarmManager.set(AlarmManager.RTC, triggerMs, pending)
        }
    }
}
