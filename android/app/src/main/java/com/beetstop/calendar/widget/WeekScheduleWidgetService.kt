package com.beetstop.calendar.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import androidx.core.content.ContextCompat
import com.beetstop.calendar.R
import com.beetstop.calendar.data.AppSettings
import com.beetstop.calendar.data.RaceRepository
import com.beetstop.calendar.data.ScheduleUtils
import com.beetstop.calendar.data.SessionWithRound
import com.beetstop.calendar.data.SettingsStore
import com.beetstop.calendar.ui.MainActivity
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

class WeekScheduleWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        WeekScheduleFactory(applicationContext, intent)
}

private class WeekScheduleFactory(
    private val context: Context,
    intent: Intent,
) : RemoteViewsService.RemoteViewsFactory {

    private val appWidgetId = intent.getIntExtra(
        AppWidgetManager.EXTRA_APPWIDGET_ID,
        AppWidgetManager.INVALID_APPWIDGET_ID,
    )

    private var items: List<SessionWithRound> = emptyList()
    private var settings: AppSettings = AppSettings()
    private var config: WidgetConfig = WidgetConfig()
    private var now: Instant = Instant.now()

    override fun onCreate() = Unit

    override fun onDataSetChanged() {
        settings = SettingsStore.load(context)
        config = SettingsStore.getWidgetConfig(context, appWidgetId)
        now = Instant.now()
        val seasons = RaceRepository.loadCachedSeasons(context, settings.effectiveZoneId)
        val (resolved, _) = WidgetTargetResolver.resolveAgenda(config, seasons, now, settings.effectiveZoneId)
        items = resolved
    }

    override fun onDestroy() {
        items = emptyList()
    }

    override fun getCount(): Int = items.size

    override fun getViewAt(position: Int): RemoteViews? {
        val item = items.getOrNull(position) ?: return null
        val views = RemoteViews(context.packageName, R.layout.item_widget_week_row)

        val isLive = !item.round.isCancelled && ScheduleUtils.isSessionLive(item.session, now)
        val isRace = ScheduleUtils.isRaceSession(item.session)
        val highlight = isLive || (isRace && config.accentStyle == AccentStyle.YELLOW)

        views.setInt(
            R.id.widgetRowRoot,
            "setBackgroundResource",
            if (highlight) R.drawable.bg_widget_row_highlight else android.R.color.transparent,
        )

        if (config.showChampionshipBadge) {
            views.setViewVisibility(R.id.widgetRowBadge, View.VISIBLE)
            views.setTextViewText(R.id.widgetRowBadge, ScheduleUtils.formatSeriesBadge(item.series))
            views.setInt(
                R.id.widgetRowBadge,
                "setBackgroundResource",
                when {
                    isLive -> R.drawable.bg_widget_pill_live
                    highlight -> R.drawable.bg_widget_pill_yellow
                    else -> R.drawable.bg_widget_pill_subtle
                },
            )
            views.setTextColor(
                R.id.widgetRowBadge,
                ContextCompat.getColor(
                    context,
                    when {
                        isLive -> android.R.color.white
                        highlight -> R.color.widget_pill_yellow_fg
                        else -> R.color.widget_pill_subtle_fg
                    },
                ),
            )
        } else {
            views.setViewVisibility(R.id.widgetRowBadge, View.GONE)
        }

        val title = if (config.showRoundNumber) {
            "RD ${item.round.roundNumber.toString().padStart(2, '0')} · ${item.round.name}"
        } else {
            item.round.name
        }
        views.setTextViewText(R.id.widgetRowTitle, title)

        val dayStr = item.session.instant?.let {
            DateTimeFormatter.ofPattern("EEE MMM d", Locale.getDefault())
                .format(it.atZone(settings.effectiveZoneId))
        } ?: "TBD"
        val dur = if (config.showDuration) ScheduleUtils.formatDuration(item.session.durationMinutes) else null
        val subtitle = buildList {
            add(item.session.displayName)
            add(dayStr)
            dur?.let { add(it) }
        }.joinToString(" • ")
        views.setTextViewText(R.id.widgetRowSubtitle, subtitle)

        val rightText = when {
            isLive -> "LIVE"
            config.showCountdown && item.session.instant != null ->
                ScheduleUtils.formatCompactCountdown(item.session.instant, now)
            config.showDateTime ->
                ScheduleUtils.formatTime(item.session.instant, item.session.isDateOnly, settings)
            else -> ""
        }
        views.setTextViewText(R.id.widgetRowTime, rightText)

        val fillIn = Intent().apply {
            putExtra(MainActivity.EXTRA_OPEN_PAGE, "calendar")
            putExtra(MainActivity.EXTRA_OPEN_YEAR, item.year)
            putExtra(MainActivity.EXTRA_OPEN_SERIES, item.round.parentSeries)
            putExtra(MainActivity.EXTRA_OPEN_ROUND_ID, item.round.stableId)
        }
        views.setOnClickFillInIntent(R.id.widgetRowRoot, fillIn)
        return views
    }

    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount(): Int = 1
    override fun getItemId(position: Int): Long = position.toLong()
    override fun hasStableIds(): Boolean = false
}
