package com.beetstop.calendar.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.RemoteViews
import com.beetstop.calendar.R
import com.beetstop.calendar.data.RaceRepository
import com.beetstop.calendar.data.SettingsStore
import com.beetstop.calendar.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class WeekScheduleWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            updateWidget(context, manager, id)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == WidgetUpdater.ACTION_REFRESH_WIDGETS) {
            val pendingResult = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    RaceRepository.syncFromGitHubPages(context, force = true)
                    WidgetUpdater.updateAll(context)
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            SettingsStore.removeWidgetConfig(context, id)
        }
    }

    companion object {
        fun updateWidget(context: Context, manager: AppWidgetManager, appWidgetId: Int) {
            val filter = SettingsStore.getWidgetSeries(context, appWidgetId)
            val views = RemoteViews(context.packageName, R.layout.widget_week_schedule)

            views.setTextViewText(
                R.id.weekWidgetFilterLabel,
                filter ?: context.getString(R.string.all_championships),
            )

            // Attach RemoteViewsService adapter for the scrollable session list
            val serviceIntent = Intent(context, WeekScheduleWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
            @Suppress("DEPRECATION")
            views.setRemoteAdapter(R.id.weekWidgetList, serviceIntent)
            views.setEmptyView(R.id.weekWidgetList, R.id.weekWidgetEmpty)

            // Header opens This Week view in app
            val headerIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_OPEN_PAGE, "week")
            }
            val headerPending = PendingIntent.getActivity(
                context,
                appWidgetId * 10 + 3,
                headerIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.weekWidgetHeader, headerPending)

            // Refresh button
            val refreshIntent = Intent(context, WeekScheduleWidgetProvider::class.java).apply {
                action = WidgetUpdater.ACTION_REFRESH_WIDGETS
            }
            val refreshPending = PendingIntent.getBroadcast(
                context,
                appWidgetId * 10 + 4,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.weekWidgetRefreshBtn, refreshPending)

            // Row click template (filled by WeekScheduleWidgetService)
            val rowTemplate = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val rowPendingTemplate = PendingIntent.getActivity(
                context,
                appWidgetId * 10 + 5,
                rowTemplate,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            views.setPendingIntentTemplate(R.id.weekWidgetList, rowPendingTemplate)

            manager.updateAppWidget(appWidgetId, views)
        }
    }
}
