package com.beetstop.calendar.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.TypedValue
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
import java.time.Duration
import java.time.Instant

class NextRaceWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            updateWidget(context, manager, id)
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        super.onAppWidgetOptionsChanged(context, manager, appWidgetId, newOptions)
        updateWidget(context, manager, appWidgetId)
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
            WidgetUpdater.ACTION_BOUNDARY_UPDATE -> {
                val manager = AppWidgetManager.getInstance(context)
                val widgetId = intent.getIntExtra(
                    AppWidgetManager.EXTRA_APPWIDGET_ID,
                    AppWidgetManager.INVALID_APPWIDGET_ID,
                )
                if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    updateWidget(context, manager, widgetId)
                } else {
                    WidgetUpdater.updateAll(context)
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
        private const val LIVE_TICK_MAX_HOURS = 48L

        fun updateWidget(context: Context, manager: AppWidgetManager, appWidgetId: Int) {
            val settings = SettingsStore.load(context)
            val config = SettingsStore.getWidgetConfig(context, appWidgetId)
            val seasons = RaceRepository.loadCachedSeasons(context, settings.effectiveZoneId)
            val now = Instant.now()
            val resolved = WidgetTargetResolver.resolve(config, seasons, now, settings.effectiveZoneId)

            val options = manager.getAppWidgetOptions(appWidgetId)
            val minWidthDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
            val minHeightDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 110)
            val isCompact = when (config.density) {
                WidgetDensity.COMPACT -> true
                WidgetDensity.SPACIOUS -> false
                WidgetDensity.AUTO -> minWidthDp < 180 || minHeightDp < 95
            }

            val views = RemoteViews(context.packageName, R.layout.widget_next_race)

            // Apply surface & accent theme
            val rootBg = when (config.accentStyle) {
                AccentStyle.CLEAR -> R.drawable.bg_widget_surface_clear
                else -> R.drawable.bg_widget_surface
            }
            views.setInt(R.id.widgetRoot, "setBackgroundResource", rootBg)

            val titleSizeSp = if (isCompact) 14f else 16f
            val metaSizeSp = if (isCompact) 11f else 12f
            views.setTextViewTextSize(R.id.widgetRoundName, TypedValue.COMPLEX_UNIT_SP, titleSizeSp)
            views.setTextViewTextSize(R.id.widgetSessionName, TypedValue.COMPLEX_UNIT_SP, metaSizeSp)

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

            if (resolved != null) {
                val target = resolved.item
                val isLive = resolved.isLive

                // Status badge
                val statusText = when {
                    isLive -> "LIVE NOW"
                    resolved.isCustom -> "PINNED"
                    else -> config.mode.pillLabel
                }
                val statusBg = when {
                    isLive -> R.drawable.bg_widget_pill_live
                    config.accentStyle == AccentStyle.YELLOW -> R.drawable.bg_widget_pill_yellow
                    else -> R.drawable.bg_widget_pill_subtle
                }
                val statusFg = when {
                    isLive -> ContextCompat.getColor(context, android.R.color.white)
                    config.accentStyle == AccentStyle.YELLOW -> ContextCompat.getColor(context, R.color.widget_pill_yellow_fg)
                    else -> ContextCompat.getColor(context, R.color.widget_pill_subtle_fg)
                }
                views.setTextViewText(R.id.widgetStatusPill, statusText)
                views.setInt(R.id.widgetStatusPill, "setBackgroundResource", statusBg)
                views.setTextColor(R.id.widgetStatusPill, statusFg)

                // Accent bar
                val barBg = when {
                    isLive -> R.drawable.bg_widget_pill_live
                    config.accentStyle == AccentStyle.YELLOW -> R.drawable.bg_yellow_bar
                    else -> R.drawable.bg_subtle_bar
                }
                views.setInt(R.id.widgetAccentBar, "setBackgroundResource", barBg)

                // Championship badge
                if (config.showChampionshipBadge) {
                    views.setViewVisibility(R.id.widgetSeriesPill, View.VISIBLE)
                    views.setTextViewText(
                        R.id.widgetSeriesPill,
                        if (isCompact) ScheduleUtils.formatSeriesBadge(target.series) else target.series,
                    )
                } else {
                    views.setViewVisibility(R.id.widgetSeriesPill, View.GONE)
                }

                // Optional round number pill
                if (config.showRoundNumber && !isCompact) {
                    views.setViewVisibility(R.id.widgetRoundPill, View.VISIBLE)
                    views.setTextViewText(
                        R.id.widgetRoundPill,
                        "RD ${target.round.roundNumber.toString().padStart(2, '0')}",
                    )
                } else {
                    views.setViewVisibility(R.id.widgetRoundPill, View.GONE)
                }

                // Rollover year badge (e.g., 2027)
                if (config.showYearOnRollover && resolved.isRolledOver) {
                    views.setViewVisibility(R.id.widgetYearPill, View.VISIBLE)
                    views.setTextViewText(R.id.widgetYearPill, target.year)
                } else {
                    views.setViewVisibility(R.id.widgetYearPill, View.GONE)
                }

                // Title & session line
                views.setTextViewText(R.id.widgetRoundName, target.round.name)
                val duration = if (config.showDuration) ScheduleUtils.formatDuration(target.session.durationMinutes) else null
                val sessionLine = if (duration != null) {
                    "${target.session.displayName} • $duration"
                } else {
                    target.session.displayName
                }
                views.setViewVisibility(R.id.widgetSessionName, View.VISIBLE)
                views.setTextViewText(R.id.widgetSessionName, sessionLine)

                // Footer visibility
                val showFooter = config.showDateTime || config.showCountdown
                views.setViewVisibility(R.id.widgetFooter, if (showFooter) View.VISIBLE else View.GONE)

                if (config.showDateTime) {
                    val dateStr = ScheduleUtils.formatDate(target.session.instant, target.session.isDateOnly, settings)
                    val timeStr = ScheduleUtils.formatTime(target.session.instant, target.session.isDateOnly, settings)
                    val dateWithYear = if (resolved.isRolledOver && !config.showYearOnRollover) {
                        "$dateStr ${target.year}"
                    } else {
                        dateStr
                    }
                    views.setViewVisibility(R.id.widgetDateTime, View.VISIBLE)
                    views.setTextViewText(R.id.widgetDateTime, "$dateWithYear • $timeStr")
                } else {
                    views.setViewVisibility(R.id.widgetDateTime, View.GONE)
                }

                // Countdown / zero-battery live Chronometer
                bindCountdown(context, views, target.session.instant, isLive, now, config, settings)

                // Schedule wakeup right after session start (if upcoming) or end (if live)
                val boundary = if (isLive) {
                    ScheduleUtils.getSessionEndInstant(target.session)
                } else {
                    target.session.instant
                }
                WidgetUpdater.scheduleNextBoundaryAlarm(context, appWidgetId, boundary)

                // Tap opens exact round details in the app (including rolled-over year!)
                val openIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(MainActivity.EXTRA_OPEN_PAGE, "calendar")
                    putExtra(MainActivity.EXTRA_OPEN_YEAR, target.year)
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
                views.setTextViewText(R.id.widgetSeriesPill, config.scopeLabel())
                views.setViewVisibility(R.id.widgetSeriesPill, View.VISIBLE)
                views.setViewVisibility(R.id.widgetRoundPill, View.GONE)
                views.setViewVisibility(R.id.widgetYearPill, View.GONE)
                views.setTextViewText(
                    R.id.widgetRoundName,
                    if (seasons.isEmpty()) {
                        context.getString(R.string.widget_sync_prompt)
                    } else {
                        context.getString(R.string.widget_no_sessions)
                    },
                )
                views.setViewVisibility(R.id.widgetSessionName, View.GONE)
                views.setViewVisibility(R.id.widgetFooter, View.GONE)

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

        private fun bindCountdown(
            context: Context,
            views: RemoteViews,
            targetInstant: Instant?,
            isLive: Boolean,
            now: Instant,
            config: WidgetConfig,
            settings: com.beetstop.calendar.data.AppSettings,
        ) {
            if (!config.showCountdown) {
                views.setViewVisibility(R.id.widgetCountdown, View.GONE)
                views.setViewVisibility(R.id.widgetChronometer, View.GONE)
                return
            }

            if (isLive) {
                views.setViewVisibility(R.id.widgetChronometer, View.GONE)
                views.setViewVisibility(R.id.widgetCountdown, View.VISIBLE)
                views.setTextViewText(R.id.widgetCountdown, "LIVE")
                views.setTextColor(R.id.widgetCountdown, ContextCompat.getColor(context, R.color.live_red))
                return
            }

            if (targetInstant == null) {
                views.setViewVisibility(R.id.widgetChronometer, View.GONE)
                views.setViewVisibility(R.id.widgetCountdown, View.GONE)
                return
            }

            val hoursUntil = Duration.between(now, targetInstant).toHours()
            val accentColor = ContextCompat.getColor(
                context,
                if (config.accentStyle == AccentStyle.YELLOW) R.color.widget_accent else R.color.widget_text_primary,
            )

            val useChronometer = config.countdownStyle == CountdownStyle.LIVE_TICK &&
                targetInstant.isAfter(now) &&
                hoursUntil in 0..LIVE_TICK_MAX_HOURS

            if (useChronometer) {
                val baseMs = SystemClock.elapsedRealtime() + Duration.between(now, targetInstant).toMillis()
                views.setViewVisibility(R.id.widgetCountdown, View.GONE)
                views.setViewVisibility(R.id.widgetChronometer, View.VISIBLE)
                views.setTextColor(R.id.widgetChronometer, accentColor)
                views.setChronometerCountDown(R.id.widgetChronometer, true)
                views.setChronometer(R.id.widgetChronometer, baseMs, null, true)
            } else {
                val text = when (config.countdownStyle) {
                    CountdownStyle.COMPACT -> ScheduleUtils.formatCompactCountdown(targetInstant, now)
                    CountdownStyle.FULL -> ScheduleUtils.formatCountdown(targetInstant, now)
                    CountdownStyle.LIVE_TICK -> ScheduleUtils.formatCompactCountdown(targetInstant, now)
                    CountdownStyle.RELATIVE -> ScheduleUtils.formatRelativeCountdown(targetInstant, now, settings)
                }
                views.setViewVisibility(R.id.widgetChronometer, View.GONE)
                views.setViewVisibility(R.id.widgetCountdown, View.VISIBLE)
                views.setTextColor(R.id.widgetCountdown, accentColor)
                views.setTextViewText(R.id.widgetCountdown, text)
            }
        }
    }
}
