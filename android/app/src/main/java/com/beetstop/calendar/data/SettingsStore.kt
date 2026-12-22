package com.beetstop.calendar.data

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import com.beetstop.calendar.widget.WidgetConfig
import java.time.ZoneId

data class AppSettings(
    val landingPage: String = "week",
    val themeMode: String = "auto", // "light", "auto", "dark"
    val dateTimeFormat: String = "auto", // "auto", "manual"
    val dateStyle: String = "dmy", // "dmy", "mdy", "ymd"
    val timeStyle: String = "12", // "12", "24"
    val timezoneMode: String = "auto", // "auto", "manual"
    val manualTimezone: String = ZoneId.systemDefault().id,
) {
    val effectiveZoneId: ZoneId
        get() = if (timezoneMode == "manual") {
            runCatching { ZoneId.of(manualTimezone) }.getOrElse { ZoneId.systemDefault() }
        } else {
            ZoneId.systemDefault()
        }

    val timezoneLabel: String
        get() = effectiveZoneId.id.replace('_', ' ')
}

object SettingsStore {
    private const val PREFS_NAME = "beetstop_settings"
    private const val KEY_LANDING_PAGE = "landing_page"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_DATE_TIME_FORMAT = "date_time_format"
    private const val KEY_DATE_STYLE = "date_style"
    private const val KEY_TIME_STYLE = "time_style"
    private const val KEY_TIMEZONE_MODE = "timezone_mode"
    private const val KEY_MANUAL_TIMEZONE = "manual_timezone"
    private const val KEY_LAST_SYNC_MS = "last_sync_ms"
    private const val KEY_WIDGET_SERIES_PREFIX = "widget_series_"
    private const val KEY_WIDGET_CONFIG_PREFIX = "widget_config_"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(context: Context): AppSettings {
        val p = prefs(context)
        return AppSettings(
            landingPage = p.getString(KEY_LANDING_PAGE, "week") ?: "week",
            themeMode = p.getString(KEY_THEME_MODE, "auto") ?: "auto",
            dateTimeFormat = p.getString(KEY_DATE_TIME_FORMAT, "auto") ?: "auto",
            dateStyle = p.getString(KEY_DATE_STYLE, "dmy") ?: "dmy",
            timeStyle = p.getString(KEY_TIME_STYLE, "12") ?: "12",
            timezoneMode = p.getString(KEY_TIMEZONE_MODE, "auto") ?: "auto",
            manualTimezone = p.getString(KEY_MANUAL_TIMEZONE, ZoneId.systemDefault().id)
                ?: ZoneId.systemDefault().id,
        )
    }

    fun save(context: Context, settings: AppSettings) {
        prefs(context).edit()
            .putString(KEY_LANDING_PAGE, settings.landingPage)
            .putString(KEY_THEME_MODE, settings.themeMode)
            .putString(KEY_DATE_TIME_FORMAT, settings.dateTimeFormat)
            .putString(KEY_DATE_STYLE, settings.dateStyle)
            .putString(KEY_TIME_STYLE, settings.timeStyle)
            .putString(KEY_TIMEZONE_MODE, settings.timezoneMode)
            .putString(KEY_MANUAL_TIMEZONE, settings.manualTimezone)
            .apply()
    }

    fun applyThemeMode(themeMode: String) {
        val mode = when (themeMode) {
            "light" -> AppCompatDelegate.MODE_NIGHT_NO
            "dark" -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        AppCompatDelegate.setDefaultNightMode(mode)
    }

    fun getLastSyncMillis(context: Context): Long =
        prefs(context).getLong(KEY_LAST_SYNC_MS, 0L)

    fun setLastSyncMillis(context: Context, epochMs: Long) {
        prefs(context).edit().putLong(KEY_LAST_SYNC_MS, epochMs).apply()
    }

    /** Full per-widget customization config (with migration from legacy single-series pref). */
    fun getWidgetConfig(context: Context, appWidgetId: Int): WidgetConfig {
        val p = prefs(context)
        val raw = p.getString("$KEY_WIDGET_CONFIG_PREFIX$appWidgetId", null)
        WidgetConfig.fromJson(raw)?.let { return it }

        val legacySeries = p.getString("$KEY_WIDGET_SERIES_PREFIX$appWidgetId", null)?.takeIf { it.isNotBlank() }
        return if (legacySeries != null) {
            WidgetConfig(championships = setOf(legacySeries))
        } else {
            WidgetConfig()
        }
    }

    fun setWidgetConfig(context: Context, appWidgetId: Int, config: WidgetConfig) {
        prefs(context).edit()
            .putString("$KEY_WIDGET_CONFIG_PREFIX$appWidgetId", config.toJson())
            .remove("$KEY_WIDGET_SERIES_PREFIX$appWidgetId")
            .apply()
    }

    /** null or blank means "All championships" */
    fun getWidgetSeries(context: Context, appWidgetId: Int): String? =
        getWidgetConfig(context, appWidgetId).championships.firstOrNull()

    fun setWidgetSeries(context: Context, appWidgetId: Int, series: String?) {
        val current = getWidgetConfig(context, appWidgetId)
        val next = current.copy(championships = if (series.isNullOrBlank()) emptySet() else setOf(series))
        setWidgetConfig(context, appWidgetId, next)
    }

    fun removeWidgetConfig(context: Context, appWidgetId: Int) {
        prefs(context).edit()
            .remove("$KEY_WIDGET_SERIES_PREFIX$appWidgetId")
            .remove("$KEY_WIDGET_CONFIG_PREFIX$appWidgetId")
            .apply()
    }
}
