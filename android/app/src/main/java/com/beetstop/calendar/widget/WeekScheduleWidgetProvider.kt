package com.beetstop.calendar.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.beetstop.calendar.R
import com.beetstop.calendar.data.RaceRepository
import com.beetstop.calendar.data.SettingsStore
import com.beetstop.calendar.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant

class WeekScheduleWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            updateWidget(context, manager, id)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            WidgetUpdater.ACTION_REFRESH_WIDGETS -> {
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
            WidgetUpdater.ACTION_BOUNDARY_UPDATE -> WidgetUpdater.updateAll(context)
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            SettingsStore.removeWidgetConfig(context, id)
        }
    }

    companion object {
        fun updateWidget(context: Context, manager: AppWidgetManager, appWidgetId: Int) {
            val settings = SettingsStore.load(context)
            val config = SettingsStore.getWidgetConfig(context, appWidgetId)
            val seasons = RaceRepository.loadCachedSeasons(context, settings.effectiveZoneId)
            val (agendaItems, isRolledOver) = WidgetTargetResolver.resolveAgenda(
                config = config,
                seasons = seasons,
                now = Instant.now(),
                zoneId = settings.effectiveZoneId,
            )

            val views = RemoteViews(context.packageName, R.layout.widget_week_schedule)

            // Apply surface & accent theme
            val rootBg = when (config.accentStyle) {
                AccentStyle.CLEAR -> R.drawable.bg_widget_surface_clear
                else -> R.drawable.bg_widget_surface
            }
            views.setInt(R.id.weekWidgetRoot, "setBackgroundResource", rootBg)

            val titleLabel = when (config.mode) {
                WidgetMode.NEXT_SESSION -> "THIS WEEK"
                WidgetMode.NEXT_COMPETITIVE -> "COMPETITIVE"
                WidgetMode.NEXT_RACE -> "RACES"
                WidgetMode.CUSTOM_EVENT -> "PINNED"
            }
            views.setTextViewText(R.id.weekWidgetTitle, titleLabel)
            views.setInt(
                R.id.weekWidgetTitle,
                "setBackgroundResource",
                if (config.accentStyle == AccentStyle.YELLOW) R.drawable.bg_widget_pill_yellow else R.drawable.bg_widget_pill_subtle,
            )
            views.setTextColor(
                R.id.weekWidgetTitle,
                ContextCompat.getColor(
                    context,
                    if (config.accentStyle == AccentStyle.YELLOW) R.color.widget_pill_yellow_fg else R.color.widget_pill_subtle_fg,
                ),
            )

            views.setTextViewText(R.id.weekWidgetFilterLabel, config.scopeLabel())

            if (config.showYearOnRollover && isRolledOver) {
                val nextYear = agendaItems.firstOrNull()?.year.orEmpty()
                views.setViewVisibility(R.id.weekWidgetYearPill, if (nextYear.isNotEmpty()) View.VISIBLE else View.GONE)
                views.setTextViewText(R.id.weekWidgetYearPill, nextYear)
            } else {
                views.setViewVisibility(R.id.weekWidgetYearPill, View.GONE)
            }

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

            // Row click template (explicit Intent for Android 14+ mutable PendingIntent requirement)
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
