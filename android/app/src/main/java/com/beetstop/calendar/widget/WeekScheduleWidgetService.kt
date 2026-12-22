package com.beetstop.calendar.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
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
import java.time.ZonedDateTime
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
    private var now: Instant = Instant.now()

    override fun onCreate() = Unit

    override fun onDataSetChanged() {
        settings = SettingsStore.load(context)
        now = Instant.now()
        val filter = SettingsStore.getWidgetSeries(context, appWidgetId)
        val seasons = RaceRepository.loadCachedSeasons(context, settings.effectiveZoneId)
        val currentYear = ZonedDateTime.now(settings.effectiveZoneId).year.toString()
        val season = seasons[currentYear] ?: seasons.values.firstOrNull()

        val weekSessions = ScheduleUtils.getWeekSessions(season, now, settings.effectiveZoneId, weekOffset = 0, seriesFilter = filter)
        // Prioritize live & upcoming sessions; if none left this week, fall back to showing the week's sessions
        val upcoming = weekSessions.filter { !it.round.isCancelled && !ScheduleUtils.isSessionElapsed(it.session, now) }
        items = if (upcoming.isNotEmpty()) upcoming else weekSessions
    }

    override fun onDestroy() {
        items = emptyList()
    }

    override fun getCount(): Int = items.size

    override fun getViewAt(position: Int): RemoteViews? {
        val item = items.getOrNull(position) ?: return null
        val views = RemoteViews(context.packageName, R.layout.item_widget_week_row)

        val isLive = !item.round.isCancelled && ScheduleUtils.isSessionLive(item.session, now)
        val highlight = isLive || item.session.isMainRace

        views.setInt(
            R.id.widgetRowRoot,
            "setBackgroundResource",
            if (highlight) R.drawable.bg_widget_row_highlight else android.R.color.transparent,
        )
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

        views.setTextViewText(R.id.widgetRowTitle, item.round.name)
        val dayStr = item.session.instant?.let {
            DateTimeFormatter.ofPattern("EEE", Locale.getDefault())
                .format(it.atZone(settings.effectiveZoneId))
        } ?: "TBD"
        views.setTextViewText(R.id.widgetRowSubtitle, "${item.session.displayName} • $dayStr")
        views.setTextViewText(
            R.id.widgetRowTime,
            if (isLive) "LIVE" else ScheduleUtils.formatTime(item.session.instant, item.session.isDateOnly, settings),
        )

        val fillIn = Intent().apply {
            putExtra(MainActivity.EXTRA_OPEN_PAGE, "calendar")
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
