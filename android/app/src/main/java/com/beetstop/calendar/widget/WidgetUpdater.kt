package com.beetstop.calendar.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.beetstop.calendar.R

object WidgetUpdater {

    const val ACTION_REFRESH_WIDGETS = "com.beetstop.calendar.ACTION_REFRESH_WIDGETS"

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
}
