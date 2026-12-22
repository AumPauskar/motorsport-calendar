package com.beetstop.calendar.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.beetstop.calendar.R
import com.beetstop.calendar.data.AppSettings
import com.beetstop.calendar.data.RaceRepository
import com.beetstop.calendar.data.RaceRound
import com.beetstop.calendar.data.RaceSeason
import com.beetstop.calendar.data.ScheduleUtils
import com.beetstop.calendar.data.SessionWithRound
import com.beetstop.calendar.data.SettingsStore
import com.beetstop.calendar.databinding.ActivityMainBinding
import com.beetstop.calendar.databinding.DialogRoundDetailsBinding
import com.beetstop.calendar.databinding.ItemDrawerSeriesBinding
import com.beetstop.calendar.databinding.ItemSessionRowBinding
import com.beetstop.calendar.widget.NextRaceWidgetProvider
import com.beetstop.calendar.widget.WeekScheduleWidgetProvider
import com.beetstop.calendar.widget.WidgetUpdater
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class MainActivity : AppCompatActivity() {

    private enum class Page { WEEK, CALENDAR, SETTINGS }

    private lateinit var binding: ActivityMainBinding
    private lateinit var settings: AppSettings

    private var seasons: Map<String, RaceSeason> = emptyMap()
    private var selectedYear: String = ""
    private var selectedSeries: String = ""
    private var currentPage: Page = Page.WEEK
    private var weekOffset: Int = 0
    private var selectedWeekFilters: MutableSet<String>? = null // null = all
    private var selectedMoreRacingFilters: MutableSet<String>? = null // null = all
    private var heroSession: SessionWithRound? = null

    private val roundsAdapter = RoundsAdapter { round -> showRoundDetails(round) }
    private val weekAdapter = WeekSessionsAdapter { round -> showRoundDetails(round) }

    private val tickHandler = Handler(Looper.getMainLooper())
    private val tickRunnable = object : Runnable {
        override fun run() {
            updateHeroCountdown()
            tickHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        settings = SettingsStore.load(this)
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupToolbar()
        setupLists()
        setupBottomNav()
        setupWeekControls()
        setupCalendarControls()
        setupSettingsView()

        // 1. Load cached seasons immediately so app feels instant & works offline
        loadCachedDataIntoState()
        handleLaunchIntent(intent)
        renderAll()

        // 2. Always check GitHub Pages in the background using conditional HTTP headers
        syncNow(force = false, showUserFeedback = false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
        renderAll()
    }

    override fun onResume() {
        super.onResume()
        tickHandler.post(tickRunnable)
    }

    override fun onPause() {
        super.onPause()
        tickHandler.removeCallbacks(tickRunnable)
    }

    private fun setupToolbar() {
        binding.toolbar.setNavigationOnClickListener {
            binding.drawerLayout.openDrawer(GravityCompat.START)
        }
        binding.toolbar.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.action_refresh) {
                syncNow(force = true, showUserFeedback = true)
                true
            } else {
                false
            }
        }
        binding.swipeRefresh.setColorSchemeColors(
            ContextCompat.getColor(this, R.color.brand_yellow_deep),
            ContextCompat.getColor(this, R.color.brand_yellow),
        )
        binding.swipeRefresh.setOnRefreshListener {
            syncNow(force = true, showUserFeedback = false)
        }
        binding.globalRetryButton.setOnClickListener {
            syncNow(force = true, showUserFeedback = true)
        }
    }

    private fun setupLists() {
        binding.calendarView.roundsRecycler.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = roundsAdapter
        }
        binding.weekView.weekRecycler.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = weekAdapter
        }
    }

    private fun setupBottomNav() {
        binding.bottomNav.setOnItemSelectedListener { item ->
            val target = when (item.itemId) {
                R.id.nav_week -> Page.WEEK
                R.id.nav_calendar -> Page.CALENDAR
                R.id.nav_settings -> Page.SETTINGS
                else -> return@setOnItemSelectedListener false
            }
            if (currentPage != target) {
                currentPage = target
                renderPageVisibility()
                updateToolbarText()
                if (target == Page.WEEK) renderWeek()
                if (target == Page.CALENDAR) renderCalendar()
                if (target == Page.SETTINGS) renderSettings()
            }
            true
        }
    }

    private fun setupWeekControls() {
        binding.weekView.weekTodayButton.setOnClickListener {
            weekOffset = 0
            selectedWeekFilters = null
            renderWeek()
        }
        binding.weekView.weekPrevButton.setOnClickListener {
            weekOffset = (weekOffset - 1).coerceAtLeast(0)
            selectedWeekFilters = null
            renderWeek()
        }
        binding.weekView.weekNextButton.setOnClickListener {
            weekOffset += 1
            selectedWeekFilters = null
            renderWeek()
        }
    }

    private fun setupCalendarControls() {
        binding.calendarView.pickSportButton.setOnClickListener {
            showSportPickerDialog()
        }
        binding.calendarView.heroCard.setOnClickListener {
            heroSession?.round?.takeIf { !it.isCancelled }?.let { showRoundDetails(it) }
        }
    }

    private fun setupSettingsView() {
        val sv = binding.settingsView

        sv.themeToggleGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val mode = when (checkedId) {
                R.id.themeLightBtn -> "light"
                R.id.themeDarkBtn -> "dark"
                else -> "auto"
            }
            if (settings.themeMode != mode) {
                settings = settings.copy(themeMode = mode)
                SettingsStore.save(this, settings)
                SettingsStore.applyThemeMode(mode)
            }
        }

        sv.dateFormatToggle.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val fmt = if (checkedId == R.id.formatManualBtn) "manual" else "auto"
            if (settings.dateTimeFormat != fmt) {
                settings = settings.copy(dateTimeFormat = fmt)
                SettingsStore.save(this, settings)
                sv.manualFormatGroup.visibility = if (fmt == "manual") View.VISIBLE else View.GONE
                WidgetUpdater.updateAll(this)
                renderAll()
            }
        }

        sv.clockToggleGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val style = if (checkedId == R.id.clock24Btn) "24" else "12"
            if (settings.timeStyle != style) {
                settings = settings.copy(timeStyle = style)
                SettingsStore.save(this, settings)
                WidgetUpdater.updateAll(this)
                renderAll()
            }
        }

        val dateOrders = listOf("DD / MM / YYYY" to "dmy", "MM / DD / YYYY" to "mdy", "YYYY / MM / DD" to "ymd")
        sv.settingsDateOrderDropdown.setAdapter(
            ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, dateOrders.map { it.first }),
        )
        sv.settingsDateOrderDropdown.setOnItemClickListener { _, _, pos, _ ->
            settings = settings.copy(dateStyle = dateOrders[pos].second)
            SettingsStore.save(this, settings)
            WidgetUpdater.updateAll(this)
            renderAll()
        }

        sv.changeTimezoneButton.setOnClickListener { showTimezoneDialog() }
        sv.settingsSyncNowBtn.setOnClickListener { syncNow(force = true, showUserFeedback = true) }

        sv.pinNextRaceWidgetBtn.setOnClickListener {
            requestPinWidget(NextRaceWidgetProvider::class.java)
        }
        sv.pinWeekWidgetBtn.setOnClickListener {
            requestPinWidget(WeekScheduleWidgetProvider::class.java)
        }

        sv.settingsDataSourceUrl.text = RaceRepository.DATA_BASE_URL
    }

    private fun loadCachedDataIntoState() {
        seasons = RaceRepository.loadCachedSeasons(this, settings.effectiveZoneId)
        val years = seasons.keys.sortedDescending()
        val currentYearStr = ZonedDateTime.now(settings.effectiveZoneId).year.toString()
        if (selectedYear !in years) {
            selectedYear = when {
                currentYearStr in years -> currentYearStr
                years.isNotEmpty() -> years.first()
                else -> ""
            }
        }
        val champs = seasons[selectedYear]?.championships?.keys?.toList().orEmpty()
        if (selectedSeries !in champs) {
            selectedSeries = when {
                settings.landingPage in champs -> settings.landingPage
                champs.isNotEmpty() -> champs.first()
                else -> ""
            }
        }
        currentPage = if (settings.landingPage == "week") Page.WEEK else Page.CALENDAR
    }

    private fun handleLaunchIntent(intent: Intent?) {
        if (intent == null) return
        val openPage = intent.getStringExtra(EXTRA_OPEN_PAGE)
        val openYear = intent.getStringExtra(EXTRA_OPEN_YEAR)
        val openSeries = intent.getStringExtra(EXTRA_OPEN_SERIES)
        val openRoundId = intent.getStringExtra(EXTRA_OPEN_ROUND_ID)

        if (!openYear.isNullOrBlank() && seasons.containsKey(openYear)) {
            selectedYear = openYear
        }
        if (!openSeries.isNullOrBlank() && seasons[selectedYear]?.championships?.containsKey(openSeries) == true) {
            selectedSeries = openSeries
        }
        when (openPage) {
            "week" -> currentPage = Page.WEEK
            "calendar" -> currentPage = Page.CALENDAR
            "settings" -> currentPage = Page.SETTINGS
        }
        if (!openRoundId.isNullOrBlank()) {
            val match = seasons[selectedYear]?.championships?.values
                ?.flatMap { it.rounds }
                ?.firstOrNull { it.stableId == openRoundId }
            if (match != null) {
                binding.root.post { showRoundDetails(match) }
            }
        }
    }

    private fun syncNow(force: Boolean, showUserFeedback: Boolean) {
        binding.syncProgress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val result = RaceRepository.syncFromGitHubPages(this@MainActivity, force = force)
            binding.syncProgress.visibility = View.GONE
            binding.swipeRefresh.isRefreshing = false

            if (result.success) {
                seasons = RaceRepository.loadCachedSeasons(this@MainActivity, settings.effectiveZoneId)
                val years = seasons.keys.sortedDescending()
                val currentYearStr = ZonedDateTime.now(settings.effectiveZoneId).year.toString()
                if (selectedYear !in years) {
                    selectedYear = if (currentYearStr in years) currentYearStr else years.firstOrNull().orEmpty()
                }
                val champs = seasons[selectedYear]?.championships?.keys?.toList().orEmpty()
                if (selectedSeries !in champs) {
                    selectedSeries = if (settings.landingPage in champs) settings.landingPage else champs.firstOrNull().orEmpty()
                }
                WidgetUpdater.updateAll(this@MainActivity)
                renderAll()
                if (showUserFeedback) {
                    val msg = if (result.updated) "Schedule updated from GitHub Pages" else "Already up to date"
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                }
            } else {
                renderAll()
                if (showUserFeedback || seasons.isEmpty()) {
                    Toast.makeText(
                        this@MainActivity,
                        result.errorMessage ?: "Couldn't reach GitHub Pages",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }

    private fun renderAll() {
        val hasData = seasons.isNotEmpty()
        binding.globalEmptyView.visibility = if (hasData) View.GONE else View.VISIBLE
        if (!hasData) {
            val syncing = binding.syncProgress.visibility == View.VISIBLE
            binding.globalEmptyTitle.text = if (syncing) "Loading race schedules…" else "No cached data yet"
            binding.globalEmptySubtitle.text = if (syncing) {
                "Fetching latest JSON from GitHub Pages"
            } else {
                "Connect to the internet to download schedules from:\n${RaceRepository.DATA_BASE_URL}"
            }
            binding.globalRetryButton.visibility = if (syncing) View.GONE else View.VISIBLE
            binding.weekView.root.visibility = View.GONE
            binding.calendarView.root.visibility = View.GONE
            binding.settingsView.root.visibility = View.GONE
            return
        }

        renderDrawer()
        renderPageVisibility()
        syncBottomNavSelection()
        updateToolbarText()
        renderWeek()
        renderCalendar()
        renderSettings()
    }

    private fun renderPageVisibility() {
        if (seasons.isEmpty()) return
        binding.weekView.root.visibility = if (currentPage == Page.WEEK) View.VISIBLE else View.GONE
        binding.calendarView.root.visibility = if (currentPage == Page.CALENDAR) View.VISIBLE else View.GONE
        binding.settingsView.root.visibility = if (currentPage == Page.SETTINGS) View.VISIBLE else View.GONE
    }

    private fun syncBottomNavSelection() {
        val targetId = when (currentPage) {
            Page.WEEK -> R.id.nav_week
            Page.CALENDAR -> R.id.nav_calendar
            Page.SETTINGS -> R.id.nav_settings
        }
        if (binding.bottomNav.selectedItemId != targetId) {
            binding.bottomNav.selectedItemId = targetId
        }
    }

    private fun updateToolbarText() {
        when (currentPage) {
            Page.WEEK -> {
                binding.toolbar.title = getString(R.string.nav_week)
                binding.toolbar.subtitle = "$selectedYear · ${settings.timezoneLabel}"
            }
            Page.CALENDAR -> {
                binding.toolbar.title = selectedSeries.ifBlank { getString(R.string.nav_calendar) }
                binding.toolbar.subtitle = "$selectedYear season · ${settings.timezoneLabel}"
            }
            Page.SETTINGS -> {
                binding.toolbar.title = getString(R.string.nav_settings)
                binding.toolbar.subtitle = getString(R.string.app_name)
            }
        }
    }

    private fun renderDrawer() {
        val dc = binding.drawerContent
        val years = seasons.keys.sortedDescending()
        val yearLabels = years.map { "$it season" }
        dc.drawerSeasonDropdown.setAdapter(
            ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, yearLabels),
        )
        dc.drawerSeasonDropdown.setText("$selectedYear season", false)
        dc.drawerSeasonDropdown.setOnItemClickListener { _, _, pos, _ ->
            val nextYear = years.getOrNull(pos) ?: return@setOnItemClickListener
            if (nextYear != selectedYear) {
                selectedYear = nextYear
                selectedSeries = seasons[selectedYear]?.championships?.keys?.firstOrNull().orEmpty()
                selectedWeekFilters = null
                selectedMoreRacingFilters = null
                renderAll()
            }
        }

        val season = seasons[selectedYear]
        val groups = ScheduleUtils.getChampionshipGroups(season)
        dc.drawerChampCount.text = (season?.championships?.size ?: 0).toString()
        dc.drawerTimezoneText.text = settings.timezoneLabel

        dc.drawerChampionshipList.removeAllViews()
        val inflater = LayoutInflater.from(this)
        for (group in groups) {
            addDrawerSeriesRow(inflater, dc.drawerChampionshipList, group.name, season, isNested = false)
            for (child in group.children) {
                addDrawerSeriesRow(inflater, dc.drawerChampionshipList, child, season, isNested = true)
            }
        }
    }

    private fun addDrawerSeriesRow(
        inflater: LayoutInflater,
        parent: LinearLayout,
        seriesName: String,
        season: RaceSeason?,
        isNested: Boolean,
    ) {
        val row = ItemDrawerSeriesBinding.inflate(inflater, parent, false)
        val isActive = currentPage == Page.CALENDAR && selectedSeries == seriesName
        val count = season?.championships?.get(seriesName)?.rounds?.size ?: 0

        if (isNested) {
            val lp = row.root.layoutParams as LinearLayout.LayoutParams
            lp.marginStart = (22 * resources.displayMetrics.density).toInt()
            row.root.layoutParams = lp
        }

        row.drawerSeriesBadge.text = ScheduleUtils.formatSeriesBadge(seriesName)
        row.drawerSeriesName.text = seriesName
        row.drawerSeriesCount.text = count.toString()

        if (isActive) {
            row.root.setBackgroundResource(R.drawable.bg_round_badge)
            row.root.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.brand_yellow))
            row.drawerSeriesBadge.backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.brand_ink))
            row.drawerSeriesBadge.setTextColor(ContextCompat.getColor(this, R.color.brand_yellow))
            row.drawerSeriesName.setTextColor(ContextCompat.getColor(this, R.color.brand_ink))
            row.drawerSeriesCount.setTextColor(ContextCompat.getColor(this, R.color.brand_ink))
        }

        row.root.setOnClickListener {
            selectedSeries = seriesName
            selectedMoreRacingFilters = null
            currentPage = Page.CALENDAR
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            renderAll()
        }
        parent.addView(row.root)
    }

    private fun renderCalendar() {
        val season = seasons[selectedYear] ?: return
        val cv = binding.calendarView
        val champNames = season.championships.keys.toList()
        val champ = season.championships[selectedSeries] ?: return
        val now = Instant.now()

        cv.calendarTitle.text = "$selectedSeries $selectedYear"

        // Horizontal sport switcher chips
        cv.calendarSeriesChips.removeAllViews()
        for (name in champNames) {
            val chip = createStyledChip(name, checked = name == selectedSeries)
            chip.setOnClickListener {
                if (selectedSeries != name) {
                    selectedSeries = name
                    selectedMoreRacingFilters = null
                    renderDrawer()
                    updateToolbarText()
                    renderCalendar()
                }
            }
            cv.calendarSeriesChips.addView(chip)
        }

        // More Racing sub-category filter chips (matches web app)
        val categories = if (selectedSeries == "More Racing") {
            champ.rounds.mapNotNull { it.category }.distinct()
        } else {
            emptyList()
        }

        if (categories.isNotEmpty()) {
            cv.moreRacingFilterScroll.visibility = View.VISIBLE
            cv.moreRacingFilterChips.removeAllViews()
            val allSelected = selectedMoreRacingFilters == null || categories.all { it in selectedMoreRacingFilters!! }
            val allChip = createStyledChip("All categories", checked = allSelected)
            allChip.setOnClickListener {
                selectedMoreRacingFilters = if (allSelected) mutableSetOf() else null
                renderCalendar()
            }
            cv.moreRacingFilterChips.addView(allChip)

            for (cat in categories) {
                val active = !allSelected && selectedMoreRacingFilters?.contains(cat) == true
                val catChip = createStyledChip(cat, checked = active)
                catChip.setOnClickListener {
                    val next = if (allSelected) {
                        mutableSetOf(cat)
                    } else {
                        (selectedMoreRacingFilters ?: mutableSetOf()).toMutableSet().apply {
                            if (!add(cat)) remove(cat)
                        }
                    }
                    selectedMoreRacingFilters = if (categories.all { it in next }) null else next
                    renderCalendar()
                }
                cv.moreRacingFilterChips.addView(catChip)
            }
        } else {
            cv.moreRacingFilterScroll.visibility = View.GONE
        }

        val displayedRounds = if (categories.isNotEmpty() && selectedMoreRacingFilters != null) {
            champ.rounds.filter { it.category in selectedMoreRacingFilters!! }
        } else {
            champ.rounds
        }

        cv.calendarSubtitle.text = if (categories.isNotEmpty()) {
            "${displayedRounds.size} races across ${categories.size} categories · ${settings.timezoneLabel}"
        } else {
            "${displayedRounds.size} race weekends · ${settings.timezoneLabel}"
        }

        // Live / Next Event Hero Card
        val seriesSessions = champ.rounds.flatMap { round ->
            round.sessions.map { SessionWithRound(it, round, round.series) }
        }
        val live = ScheduleUtils.getLiveSessions(seriesSessions, now)
        val next = live.firstOrNull() ?: ScheduleUtils.getNextSession(seriesSessions, now)
        heroSession = next

        if (next != null) {
            cv.heroCard.visibility = View.VISIBLE
            val isLive = live.isNotEmpty()
            cv.heroBadge.text = if (isLive) getString(R.string.live_now) else getString(R.string.next_session)
            cv.heroBadge.setBackgroundResource(
                if (isLive) R.drawable.bg_widget_pill_live else R.drawable.bg_widget_pill_yellow,
            )
            cv.heroBadge.setTextColor(
                ContextCompat.getColor(this, if (isLive) android.R.color.white else R.color.brand_ink),
            )
            cv.heroAccentBar.setBackgroundColor(
                ContextCompat.getColor(this, if (isLive) R.color.live_red else R.color.brand_yellow),
            )
            cv.heroRoundName.text = next.round.name
            val dateStr = ScheduleUtils.formatDate(next.session.instant, next.session.isDateOnly, settings)
            val timeStr = ScheduleUtils.formatTime(next.session.instant, next.session.isDateOnly, settings)
            cv.heroMeta.text = "${next.session.displayName} · $dateStr · $timeStr"
            updateHeroCountdown()
        } else {
            cv.heroCard.visibility = View.GONE
        }

        val items = RoundsAdapter.buildItems(displayedRounds, now)
        roundsAdapter.submitList(items, settings)
        cv.calendarEmpty.visibility = if (displayedRounds.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun updateHeroCountdown() {
        val current = heroSession ?: return
        val now = Instant.now()
        val isLive = ScheduleUtils.isSessionLive(current.session, now)
        binding.calendarView.heroCountdown.text = when {
            isLive -> "ON TRACK"
            current.session.instant != null -> ScheduleUtils.formatCountdown(current.session.instant, now)
            else -> ""
        }
    }

    private fun renderWeek() {
        val season = seasons[selectedYear] ?: return
        val wv = binding.weekView
        val now = Instant.now()
        val allWeek = ScheduleUtils.getWeekSessions(season, now, settings.effectiveZoneId, weekOffset)

        val champCounts = LinkedHashMap<String, Int>()
        for (item in allWeek) {
            champCounts[item.series] = (champCounts[item.series] ?: 0) + 1
        }

        val allSelected = selectedWeekFilters == null ||
            (champCounts.isNotEmpty() && champCounts.keys.all { it in selectedWeekFilters!! })

        // Filter chips
        if (champCounts.isNotEmpty()) {
            wv.weekFilterScroll.visibility = View.VISIBLE
            wv.weekFilterChips.removeAllViews()
            val allChip = createStyledChip("${getString(R.string.all_championships)} (${allWeek.size})", checked = allSelected)
            allChip.setOnClickListener {
                selectedWeekFilters = if (allSelected) mutableSetOf() else null
                renderWeek()
            }
            wv.weekFilterChips.addView(allChip)

            for ((seriesName, count) in champCounts) {
                val isChecked = !allSelected && selectedWeekFilters?.contains(seriesName) == true
                val chip = createStyledChip("$seriesName ($count)", checked = isChecked)
                chip.setOnClickListener {
                    val next = if (allSelected) {
                        mutableSetOf(seriesName)
                    } else {
                        (selectedWeekFilters ?: mutableSetOf()).toMutableSet().apply {
                            if (!add(seriesName)) remove(seriesName)
                        }
                    }
                    selectedWeekFilters = if (champCounts.keys.all { it in next }) null else next
                    renderWeek()
                }
                wv.weekFilterChips.addView(chip)
            }
        } else {
            wv.weekFilterScroll.visibility = View.GONE
        }

        val filtered = if (selectedWeekFilters == null) {
            allWeek
        } else {
            allWeek.filter { it.series in selectedWeekFilters!! }
        }

        wv.weekTitle.text = ScheduleUtils.formatWeekTitle(weekOffset, filtered, settings)
        val subtitleLabel = when {
            champCounts.isEmpty() -> "No championships scheduled"
            allSelected -> getString(R.string.all_championships)
            else -> "${selectedWeekFilters?.size ?: 0} of ${champCounts.size} championships"
        }
        wv.weekSubtitle.text = "$subtitleLabel · ${settings.timezoneLabel}"
        wv.weekSessionCount.text = "${filtered.size} session${if (filtered.size == 1) "" else "s"}"
        wv.weekPrevButton.isEnabled = weekOffset > 0
        wv.weekTodayButton.isEnabled = weekOffset != 0

        val liveIdx = filtered.indexOfFirst { !it.round.isCancelled && ScheduleUtils.isSessionLive(it.session, now) }
        val nextIdx = filtered.indexOfFirst { it.session.instant != null && it.session.instant.isAfter(now) }
        val markerIdx = if (weekOffset == 0) {
            when {
                liveIdx >= 0 -> liveIdx
                nextIdx >= 0 -> nextIdx
                else -> -1
            }
        } else -1

        weekAdapter.submitList(filtered, settings, now, markerIdx)
        wv.weekEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        wv.weekEmptyTitle.text = if (champCounts.isNotEmpty() && selectedWeekFilters?.isEmpty() == true) {
            "No championships selected"
        } else {
            "No sessions this week"
        }
    }

    private fun renderSettings() {
        val sv = binding.settingsView
        val themeBtnId = when (settings.themeMode) {
            "light" -> R.id.themeLightBtn
            "dark" -> R.id.themeDarkBtn
            else -> R.id.themeAutoBtn
        }
        if (sv.themeToggleGroup.checkedButtonId != themeBtnId) {
            sv.themeToggleGroup.check(themeBtnId)
        }

        val formatBtnId = if (settings.dateTimeFormat == "manual") R.id.formatManualBtn else R.id.formatAutoBtn
        if (sv.dateFormatToggle.checkedButtonId != formatBtnId) {
            sv.dateFormatToggle.check(formatBtnId)
        }
        sv.manualFormatGroup.visibility = if (settings.dateTimeFormat == "manual") View.VISIBLE else View.GONE

        val clockBtnId = if (settings.timeStyle == "24") R.id.clock24Btn else R.id.clock12Btn
        if (sv.clockToggleGroup.checkedButtonId != clockBtnId) {
            sv.clockToggleGroup.check(clockBtnId)
        }

        val orderLabel = when (settings.dateStyle) {
            "mdy" -> "MM / DD / YYYY"
            "ymd" -> "YYYY / MM / DD"
            else -> "DD / MM / YYYY"
        }
        sv.settingsDateOrderDropdown.setText(orderLabel, false)

        val champs = seasons[selectedYear]?.championships?.keys?.toList().orEmpty()
        val landingOptions = buildList {
            add("This week" to "week")
            for (c in champs) add(c to c)
        }
        sv.settingsLandingDropdown.setAdapter(
            ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, landingOptions.map { it.first }),
        )
        val currentLandingLabel = landingOptions.firstOrNull { it.second == settings.landingPage }?.first ?: "This week"
        sv.settingsLandingDropdown.setText(currentLandingLabel, false)
        sv.settingsLandingDropdown.setOnItemClickListener { _, _, pos, _ ->
            settings = settings.copy(landingPage = landingOptions[pos].second)
            SettingsStore.save(this, settings)
        }

        sv.settingsTimezoneValue.text = if (settings.timezoneMode == "auto") {
            "Automatic (${settings.timezoneLabel})"
        } else {
            settings.timezoneLabel
        }

        val lastSyncMs = SettingsStore.getLastSyncMillis(this)
        sv.settingsLastSync.text = "Last synced: ${ScheduleUtils.formatLastSync(lastSyncMs, settings)}"
    }

    private fun showSportPickerDialog() {
        val champs = seasons[selectedYear]?.championships?.keys?.toList().orEmpty()
        if (champs.isEmpty()) return
        val checkedIndex = champs.indexOf(selectedSeries).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle("Choose championship")
            .setSingleChoiceItems(champs.toTypedArray(), checkedIndex) { dialog, which ->
                selectedSeries = champs[which]
                selectedMoreRacingFilters = null
                currentPage = Page.CALENDAR
                dialog.dismiss()
                renderAll()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showRoundDetails(round: RaceRound) {
        val dialog = BottomSheetDialog(this)
        val sb = DialogRoundDetailsBinding.inflate(layoutInflater)
        dialog.setContentView(sb.root)

        val eyebrowParts = buildList {
            if (!round.category.isNullOrBlank()) add(round.category) else add(round.series)
            add("Round ${round.roundNumber.toString().padStart(2, '0')}")
            add(ScheduleUtils.formatDateRange(round.startInstant, round.finishInstant, settings))
        }
        sb.sheetEyebrow.text = eyebrowParts.joinToString(" · ")
        sb.sheetTitle.text = round.name
        sb.sheetSubtitle.text = buildList {
            round.location?.let { add(it) }
            add("All times in ${settings.timezoneLabel}")
        }.joinToString(" · ")
        sb.sheetCloseButton.setOnClickListener { dialog.dismiss() }

        val inflater = LayoutInflater.from(this)
        val now = Instant.now()
        for (session in round.sessions) {
            val row = ItemSessionRowBinding.inflate(inflater, sb.sheetSessionsContainer, false)
            row.sessionNameText.text = session.displayName
            row.sessionDateText.text = ScheduleUtils.formatDate(session.instant, session.isDateOnly, settings)
            row.sessionTimeText.text = ScheduleUtils.formatTime(session.instant, session.isDateOnly, settings)

            val durText = ScheduleUtils.formatDuration(session.durationMinutes)
            if (durText != null) {
                row.sessionDurationText.visibility = View.VISIBLE
                row.sessionDurationText.text = durText
            } else {
                row.sessionDurationText.visibility = View.GONE
            }

            if (session.isMainRace) {
                row.sessionRowRoot.backgroundTintList =
                    ColorStateList.valueOf(ContextCompat.getColor(this, R.color.md_theme_secondaryContainer))
                row.sessionDot.backgroundTintList =
                    ColorStateList.valueOf(ContextCompat.getColor(this, R.color.brand_yellow))
            } else {
                row.sessionDot.backgroundTintList =
                    ColorStateList.valueOf(ContextCompat.getColor(this, R.color.md_theme_outline))
            }

            val isPast = ScheduleUtils.isSessionElapsed(session, now)
            if (session.instant != null && !isPast && !round.isCancelled) {
                row.addToCalendarButton.visibility = View.VISIBLE
                row.addToCalendarButton.setOnClickListener {
                    openCalendarInsert(round, session.displayName, session.instant, session.durationMinutes ?: 60)
                }
            } else {
                row.addToCalendarButton.visibility = View.INVISIBLE
            }
            sb.sheetSessionsContainer.addView(row.root)
        }
        dialog.show()
    }

    private fun openCalendarInsert(round: RaceRound, sessionName: String, start: Instant, durationMinutes: Int) {
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, "${round.name} — $sessionName")
            putExtra(CalendarContract.Events.DESCRIPTION, "${round.series} session (synced from Beetstop)")
            round.location?.let { putExtra(CalendarContract.Events.EVENT_LOCATION, it) }
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start.toEpochMilli())
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start.toEpochMilli() + durationMinutes * 60_000L)
        }
        runCatching { startActivity(intent) }.onFailure {
            Toast.makeText(this, "No calendar app found", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showTimezoneDialog() {
        val allZones = ZoneId.getAvailableZoneIds().sorted()
        val items = mutableListOf("Automatic (${ZoneId.systemDefault().id.replace('_', ' ')})")
        items.addAll(allZones)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        val searchBox = EditText(this).apply {
            hint = "Search timezone (e.g. Kolkata, London, UTC)"
            isSingleLine = true
        }
        val listView = ListView(this)
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, items.toMutableList())
        listView.adapter = adapter
        container.addView(searchBox)
        container.addView(listView)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("Select timezone")
            .setView(container)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s?.toString()?.trim()?.lowercase().orEmpty()
                val filtered = if (query.isEmpty()) items else items.filter { it.lowercase().contains(query) }
                adapter.clear()
                adapter.addAll(filtered)
                adapter.notifyDataSetChanged()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        listView.setOnItemClickListener { _, _, pos, _ ->
            val chosen = adapter.getItem(pos) ?: return@setOnItemClickListener
            settings = if (chosen.startsWith("Automatic")) {
                settings.copy(timezoneMode = "auto")
            } else {
                settings.copy(timezoneMode = "manual", manualTimezone = chosen)
            }
            SettingsStore.save(this, settings)
            // Re-parse cached seasons so date-only entries use the new timezone
            seasons = RaceRepository.loadCachedSeasons(this, settings.effectiveZoneId)
            WidgetUpdater.updateAll(this)
            dialog.dismiss()
            renderAll()
        }

        dialog.show()
    }

    private fun requestPinWidget(providerClass: Class<*>) {
        val manager = AppWidgetManager.getInstance(this)
        val provider = ComponentName(this, providerClass)
        if (manager.isRequestPinAppWidgetSupported) {
            manager.requestPinAppWidget(provider, null, null)
        } else {
            Toast.makeText(
                this,
                "Long-press your home screen and choose Widgets → Beetstop",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    private fun createStyledChip(text: String, checked: Boolean): Chip =
        Chip(this).apply {
            this.text = text
            isCheckable = true
            isChecked = checked
            isCheckedIconVisible = false
            chipCornerRadius = 20 * resources.displayMetrics.density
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
        }

    companion object {
        const val EXTRA_OPEN_PAGE = "open_page"
        const val EXTRA_OPEN_YEAR = "open_year"
        const val EXTRA_OPEN_SERIES = "open_series"
        const val EXTRA_OPEN_ROUND_ID = "open_round_id"
    }
}
