package com.beetstop.calendar.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.beetstop.calendar.R
import com.beetstop.calendar.data.RaceRepository
import com.beetstop.calendar.data.ScheduleUtils
import com.beetstop.calendar.data.SettingsStore
import com.beetstop.calendar.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZonedDateTime

class NextRaceWidgetProvider : AppWidgetProvider() {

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
            val settings = SettingsStore.load(context)
            val seriesFilter = SettingsStore.getWidgetSeries(context, appWidgetId)
            val seasons = RaceRepository.loadCachedSeasons(context, settings.effectiveZoneId)
            val now = Instant.now()
            val currentYear = ZonedDateTime.now(settings.effectiveZoneId).year.toString()
            val activeSeason = seasons[currentYear] ?: seasons.values.firstOrNull()

            val allSessions = ScheduleUtils.getAllSessions(activeSeason, seriesFilter)
            val live = ScheduleUtils.getLiveSessions(allSessions, now)
            val target = live.firstOrNull() ?: ScheduleUtils.getNextSession(allSessions, now)

            val views = RemoteViews(context.packageName, R.layout.widget_next_race)

            // Refresh button tap
            val refreshIntent = Intent(context, NextRaceWidgetProvider::class.java).apply {
                action = WidgetUpdater.ACTION_REFRESH_WIDGETS
            }
            val refreshPending = PendingIntent.getBroadcast(
                context,
                appWidgetId * 10 + 1,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widgetRefreshBtn, refreshPending)

            if (target != null) {
                val isLive = live.isNotEmpty()
                views.setTextViewText(R.id.widgetStatusPill, if (isLive) "LIVE NOW" else "NEXT RACE")
                views.setInt(
                    R.id.widgetStatusPill,
                    "setBackgroundResource",
                    if (isLive) R.drawable.bg_widget_pill_live else R.drawable.bg_widget_pill_yellow,
                )
                views.setTextColor(
                    R.id.widgetStatusPill,
                    ContextCompat.getColor(
                        context,
                        if (isLive) android.R.color.white else R.color.widget_pill_yellow_fg,
                    ),
                )
                views.setTextViewText(R.id.widgetSeriesPill, target.series)
                views.setTextViewText(R.id.widgetRoundName, target.round.name)

                val duration = ScheduleUtils.formatDuration(target.session.durationMinutes)
                val sessionLine = if (duration != null) {
                    "${target.session.displayName} • $duration"
                } else {
                    target.session.displayName
                }
                views.setTextViewText(R.id.widgetSessionName, sessionLine)

                val dateStr = ScheduleUtils.formatDate(target.session.instant, target.session.isDateOnly, settings)
                val timeStr = ScheduleUtils.formatTime(target.session.instant, target.session.isDateOnly, settings)
                views.setTextViewText(R.id.widgetDateTime, "$dateStr • $timeStr")
                views.setTextViewText(
                    R.id.widgetCountdown,
                    when {
                        isLive -> "LIVE"
                        target.session.instant != null -> ScheduleUtils.formatCountdown(target.session.instant, now)
                        else -> ""
                    },
                )
                views.setViewVisibility(R.id.widgetSessionName, View.VISIBLE)

                // Tap opens exact round details in the app
                val openIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(MainActivity.EXTRA_OPEN_PAGE, "calendar")
                    putExtra(MainActivity.EXTRA_OPEN_SERIES, target.round.parentSeries)
                    putExtra(MainActivity.EXTRA_OPEN_ROUND_ID, target.round.stableId)
                }
                val openPending = PendingIntent.getActivity(
                    context,
                    appWidgetId * 10 + 2,
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                views.setOnClickPendingIntent(R.id.widgetRoot, openPending)
            } else {
                views.setTextViewText(R.id.widgetStatusPill, "BEETSTOP")
                views.setInt(R.id.widgetStatusPill, "setBackgroundResource", R.drawable.bg_widget_pill_yellow)
                views.setTextColor(
                    R.id.widgetStatusPill,
                    ContextCompat.getColor(context, R.color.widget_pill_yellow_fg),
                )
                views.setTextViewText(
                    R.id.widgetSeriesPill,
                    seriesFilter ?: context.getString(R.string.all_championships),
                )
                views.setTextViewText(
                    R.id.widgetRoundName,
                    if (seasons.isEmpty()) {
                        context.getString(R.string.widget_sync_prompt)
                    } else {
                        context.getString(R.string.widget_no_sessions)
                    },
                )
                views.setViewVisibility(R.id.widgetSessionName, View.GONE)
                views.setTextViewText(R.id.widgetDateTime, "")
                views.setTextViewText(R.id.widgetCountdown, "")

                val openIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val openPending = PendingIntent.getActivity(
                    context,
                    appWidgetId * 10 + 2,
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                views.setOnClickPendingIntent(R.id.widgetRoot, openPending)
            }

            manager.updateAppWidget(appWidgetId, views)
        }
    }
}
