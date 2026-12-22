package com.beetstop.calendar.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.beetstop.calendar.R
import com.beetstop.calendar.data.AppSettings
import com.beetstop.calendar.data.RaceRepository
import com.beetstop.calendar.data.RaceSeason
import com.beetstop.calendar.data.ScheduleUtils
import com.beetstop.calendar.data.SettingsStore
import com.beetstop.calendar.databinding.ActivityWidgetConfigBinding
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZonedDateTime

class WidgetConfigActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWidgetConfigBinding
    private lateinit var settings: AppSettings

    private var appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID
    private var seasons: Map<String, RaceSeason> = emptyMap()
    private var config: WidgetConfig = WidgetConfig()

    override fun onCreate(savedInstanceState: Bundle?) {
        settings = SettingsStore.load(this)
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

        config = SettingsStore.getWidgetConfig(this, appWidgetId)
        seasons = RaceRepository.loadCachedSeasons(this, settings.effectiveZoneId)

        bindControls()
        renderChampionshipChips()
        renderStateAndPreview()

        if (seasons.isEmpty()) {
            binding.configLivePreview.text = "Syncing schedules from GitHub Pages…"
            lifecycleScope.launch {
                val res = RaceRepository.syncFromGitHubPages(this@WidgetConfigActivity, force = false)
                if (res.success) {
                    seasons = RaceRepository.loadCachedSeasons(this@WidgetConfigActivity, settings.effectiveZoneId)
                    renderChampionshipChips()
                }
                renderStateAndPreview()
            }
        }
    }

    private fun bindControls() {
        // Mode radio buttons
        binding.configModeGroup.setOnCheckedChangeListener { _, checkedId ->
            val mode = when (checkedId) {
                R.id.modeNextCompetitive -> WidgetMode.NEXT_COMPETITIVE
                R.id.modeNextRace -> WidgetMode.NEXT_RACE
                R.id.modeCustomEvent -> WidgetMode.CUSTOM_EVENT
                else -> WidgetMode.NEXT_SESSION
            }
            if (config.mode != mode) {
                config = config.copy(mode = mode)
                renderStateAndPreview()
            }
        }

        // Custom event picker
        binding.pickCustomEventButton.setOnClickListener { startCustomEventPicker() }
        binding.switchRevertCustom.setOnCheckedChangeListener { _, checked ->
            config = config.copy(revertCustomAfterElapsed = checked)
            renderStateAndPreview()
        }

        // Live & display switches
        binding.switchIncludeLive.setOnCheckedChangeListener { _, checked ->
            config = config.copy(includeLive = checked)
            renderStateAndPreview()
        }
        binding.switchShowCountdown.setOnCheckedChangeListener { _, checked ->
            config = config.copy(showCountdown = checked)
        }
        binding.switchShowDateTime.setOnCheckedChangeListener { _, checked ->
            config = config.copy(showDateTime = checked)
        }
        binding.switchShowChampionship.setOnCheckedChangeListener { _, checked ->
            config = config.copy(showChampionshipBadge = checked)
        }
        binding.switchShowRoundNumber.setOnCheckedChangeListener { _, checked ->
            config = config.copy(showRoundNumber = checked)
        }
        binding.switchShowDuration.setOnCheckedChangeListener { _, checked ->
            config = config.copy(showDuration = checked)
        }
        binding.switchShowYearRollover.setOnCheckedChangeListener { _, checked ->
            config = config.copy(showYearOnRollover = checked)
        }

        // Countdown style dropdown
        val styles = CountdownStyle.entries
        binding.configCountdownDropdown.setAdapter(
            ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, styles.map { it.label }),
        )
        binding.configCountdownDropdown.setOnItemClickListener { _, _, pos, _ ->
            config = config.copy(countdownStyle = styles[pos])
        }

        // Accent style
        binding.configAccentToggle.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val style = when (checkedId) {
                R.id.accentSubtleBtn -> AccentStyle.SUBTLE
                R.id.accentClearBtn -> AccentStyle.CLEAR
                else -> AccentStyle.YELLOW
            }
            config = config.copy(accentStyle = style)
        }

        // Density
        binding.configDensityToggle.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val density = when (checkedId) {
                R.id.densityCompactBtn -> WidgetDensity.COMPACT
                R.id.densitySpaciousBtn -> WidgetDensity.SPACIOUS
                else -> WidgetDensity.AUTO
            }
            config = config.copy(density = density)
        }

        // Save button
        binding.widgetSaveButton.setOnClickListener {
            if (config.mode == WidgetMode.CUSTOM_EVENT && config.customRoundId.isNullOrBlank()) {
                startCustomEventPicker()
                return@setOnClickListener
            }
            SettingsStore.setWidgetConfig(this, appWidgetId, config)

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

            setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
            finish()
        }
    }

    private fun renderChampionshipChips() {
        val currentYearInt = ZonedDateTime.now(settings.effectiveZoneId).year
        val names = ScheduleUtils.getAllChampionshipNames(seasons, minYear = currentYearInt)
            .ifEmpty { seasons.values.flatMap { it.championships.keys }.distinct() }

        binding.configChampionshipChips.removeAllViews()

        val allSelected = config.championships.isEmpty()
        val allChip = createChip(getString(R.string.all_championships), allSelected) {
            config = config.copy(championships = emptySet())
            renderChampionshipChips()
            renderStateAndPreview()
        }
        binding.configChampionshipChips.addView(allChip)

        for (name in names) {
            val isChecked = name in config.championships
            val chip = createChip(name, isChecked) {
                val next = config.championships.toMutableSet().apply {
                    if (!add(name)) remove(name)
                }
                config = config.copy(championships = next)
                renderChampionshipChips()
                renderStateAndPreview()
            }
            binding.configChampionshipChips.addView(chip)
        }
    }

    private fun renderStateAndPreview() {
        val modeId = when (config.mode) {
            WidgetMode.NEXT_SESSION -> R.id.modeNextSession
            WidgetMode.NEXT_COMPETITIVE -> R.id.modeNextCompetitive
            WidgetMode.NEXT_RACE -> R.id.modeNextRace
            WidgetMode.CUSTOM_EVENT -> R.id.modeCustomEvent
        }
        if (binding.configModeGroup.checkedRadioButtonId != modeId) {
            binding.configModeGroup.check(modeId)
        }

        val isCustom = config.mode == WidgetMode.CUSTOM_EVENT
        binding.customEventContainer.visibility = if (isCustom) View.VISIBLE else View.GONE
        binding.championshipScopeContainer.visibility = if (isCustom) View.GONE else View.VISIBLE

        binding.switchRevertCustom.isChecked = config.revertCustomAfterElapsed
        binding.switchIncludeLive.isChecked = config.includeLive
        binding.switchShowCountdown.isChecked = config.showCountdown
        binding.switchShowDateTime.isChecked = config.showDateTime
        binding.switchShowChampionship.isChecked = config.showChampionshipBadge
        binding.switchShowRoundNumber.isChecked = config.showRoundNumber
        binding.switchShowDuration.isChecked = config.showDuration
        binding.switchShowYearRollover.isChecked = config.showYearOnRollover

        binding.configCountdownDropdown.setText(config.countdownStyle.label, false)

        val accentBtnId = when (config.accentStyle) {
            AccentStyle.SUBTLE -> R.id.accentSubtleBtn
            AccentStyle.CLEAR -> R.id.accentClearBtn
            AccentStyle.YELLOW -> R.id.accentYellowBtn
        }
        if (binding.configAccentToggle.checkedButtonId != accentBtnId) {
            binding.configAccentToggle.check(accentBtnId)
        }

        val densityBtnId = when (config.density) {
            WidgetDensity.COMPACT -> R.id.densityCompactBtn
            WidgetDensity.SPACIOUS -> R.id.densitySpaciousBtn
            WidgetDensity.AUTO -> R.id.densityAutoBtn
        }
        if (binding.configDensityToggle.checkedButtonId != densityBtnId) {
            binding.configDensityToggle.check(densityBtnId)
        }

        binding.customEventSummary.text = if (!config.customRoundId.isNullOrBlank()) {
            val parts = buildList {
                config.customYear?.let { add(it) }
                add(config.customRoundId!!.substringAfterLast("|"))
                config.customSessionName?.let { add(it.replace('_', ' ')) } ?: add("Auto session")
            }
            "Pinned: ${parts.joinToString(" · ")}"
        } else {
            "No event selected yet"
        }

        // Live match preview
        if (seasons.isEmpty()) {
            binding.configLivePreview.text = "No cached schedules yet"
            return
        }
        val resolved = WidgetTargetResolver.resolve(config, seasons, Instant.now(), settings.effectiveZoneId)
        binding.configLivePreview.text = if (resolved != null) {
            val t = resolved.item
            val prefix = when {
                resolved.isLive -> "LIVE:"
                resolved.isRolledOver -> "Rolled over → ${t.year}:"
                else -> "Matches:"
            }
            "$prefix ${t.round.name} · ${t.session.displayName} (${t.series})"
        } else {
            "No upcoming sessions match yet"
        }
    }

    private fun startCustomEventPicker() {
        val years = seasons.keys.sortedDescending()
        if (years.isEmpty()) return

        if (years.size == 1) {
            pickChampionshipForCustomEvent(years.first())
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("1. Choose season")
            .setItems(years.map { "$it season" }.toTypedArray()) { _, idx ->
                pickChampionshipForCustomEvent(years[idx])
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pickChampionshipForCustomEvent(year: String) {
        val season = seasons[year] ?: return
        val champs = season.championships.entries.filter { it.value.rounds.isNotEmpty() }.map { it.key }
        if (champs.isEmpty()) return
        MaterialAlertDialogBuilder(this)
            .setTitle("2. Choose championship ($year)")
            .setItems(champs.toTypedArray()) { _, idx ->
                pickRoundForCustomEvent(year, champs[idx])
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pickRoundForCustomEvent(year: String, seriesName: String) {
        val rounds = seasons[year]?.championships?.get(seriesName)?.rounds.orEmpty()
            .filter { !it.isCancelled }
        if (rounds.isEmpty()) return
        val labels = rounds.map { "RD ${it.roundNumber.toString().padStart(2, '0')} · ${it.name}" }
        MaterialAlertDialogBuilder(this)
            .setTitle("3. Choose event")
            .setItems(labels.toTypedArray()) { _, idx ->
                pickSessionForCustomEvent(year, rounds[idx])
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pickSessionForCustomEvent(year: String, round: com.beetstop.calendar.data.RaceRound) {
        val labels = mutableListOf("Auto (next/live session, else main race)")
        val keys = mutableListOf<String?>(null)
        for (session in round.sessions) {
            val time = ScheduleUtils.formatTime(session.instant, session.isDateOnly, settings)
            labels.add("${session.displayName} · $time")
            keys.add(session.name)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("4. Choose session (optional)")
            .setItems(labels.toTypedArray()) { _, idx ->
                config = config.copy(
                    mode = WidgetMode.CUSTOM_EVENT,
                    customYear = year,
                    customRoundId = round.stableId,
                    customSessionName = keys[idx],
                )
                renderStateAndPreview()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun createChip(text: String, checked: Boolean, onClick: () -> Unit): Chip =
        Chip(this).apply {
            this.text = text
            isCheckable = true
            isChecked = checked
            isCheckedIconVisible = false
            chipCornerRadius = 18 * resources.displayMetrics.density
            chipStrokeWidth = resources.displayMetrics.density
            chipStrokeColor = ColorStateList.valueOf(
                ContextCompat.getColor(
                    context,
                    if (checked) R.color.brand_yellow else R.color.md_theme_outlineVariant,
                ),
            )
            chipBackgroundColor = ColorStateList.valueOf(
                ContextCompat.getColor(
                    context,
                    if (checked) R.color.brand_yellow else R.color.md_theme_surfaceContainerHigh,
                ),
            )
            setTextColor(
                ContextCompat.getColor(
                    context,
                    if (checked) R.color.brand_ink else R.color.md_theme_onSurface,
                ),
            )
            setOnClickListener { onClick() }
        }
}
