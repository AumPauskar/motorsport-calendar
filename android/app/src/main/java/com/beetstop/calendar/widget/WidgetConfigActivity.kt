package com.beetstop.calendar.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.widget.RadioButton
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.beetstop.calendar.R
import com.beetstop.calendar.data.RaceRepository
import com.beetstop.calendar.data.SettingsStore
import com.beetstop.calendar.databinding.ActivityWidgetConfigBinding
import kotlinx.coroutines.launch
import java.time.ZonedDateTime

class WidgetConfigActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWidgetConfigBinding
    private var appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID
    private val options = mutableListOf<Pair<String, String?>>() // display label -> series filter (null = all)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)

        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        binding = ActivityWidgetConfigBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val settings = SettingsStore.load(this)
        val seasons = RaceRepository.loadCachedSeasons(this, settings.effectiveZoneId)
        populateOptions(seasons.keys.sortedDescending(), seasons)

        if (seasons.isEmpty()) {
            // If user places a widget before first app launch, fetch from GitHub Pages right away
            lifecycleScope.launch {
                val res = RaceRepository.syncFromGitHubPages(this@WidgetConfigActivity, force = false)
                if (res.success) {
                    val fresh = RaceRepository.loadCachedSeasons(this@WidgetConfigActivity, settings.effectiveZoneId)
                    populateOptions(fresh.keys.sortedDescending(), fresh)
                }
            }
        }

        binding.widgetSaveButton.setOnClickListener {
            val checkedId = binding.widgetSeriesRadioGroup.checkedRadioButtonId
            val selectedFilter = options.getOrNull(checkedId)?.second
            SettingsStore.setWidgetSeries(this, appWidgetId, selectedFilter)

            val manager = AppWidgetManager.getInstance(this)
            val info = manager.getAppWidgetInfo(appWidgetId)
            when (info?.provider?.className) {
                NextRaceWidgetProvider::class.java.name -> {
                    NextRaceWidgetProvider.updateWidget(this, manager, appWidgetId)
                }
                WeekScheduleWidgetProvider::class.java.name -> {
                    WeekScheduleWidgetProvider.updateWidget(this, manager, appWidgetId)
                    manager.notifyAppWidgetViewDataChanged(appWidgetId, R.id.weekWidgetList)
                }
                else -> WidgetUpdater.updateAll(this)
            }

            val resultValue = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            setResult(RESULT_OK, resultValue)
            finish()
        }
    }

    private fun populateOptions(
        years: List<String>,
        seasons: Map<String, com.beetstop.calendar.data.RaceSeason>,
    ) {
        val existingSeries = SettingsStore.getWidgetSeries(this, appWidgetId)
        val currentYear = ZonedDateTime.now().year.toString()
        val targetYear = if (currentYear in years) currentYear else years.firstOrNull()
        val champs = targetYear?.let { seasons[it]?.championships?.keys?.toList() }.orEmpty()

        options.clear()
        options.add(getString(R.string.all_championships) to null)
        for (champ in champs) {
            options.add(champ to champ)
        }

        binding.widgetSeriesRadioGroup.removeAllViews()
        var toCheck = 0
        options.forEachIndexed { index, (label, filter) ->
            val rb = RadioButton(this).apply {
                id = index
                text = label
                textSize = 15f
                val pad = (12 * resources.displayMetrics.density).toInt()
                setPadding(pad / 2, pad, pad, pad)
            }
            binding.widgetSeriesRadioGroup.addView(rb)
            if (filter == existingSeries) toCheck = index
        }
        binding.widgetSeriesRadioGroup.check(toCheck)
    }
}
